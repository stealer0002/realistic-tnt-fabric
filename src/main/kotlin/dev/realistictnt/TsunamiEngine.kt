package dev.realistictnt

import dev.realistictnt.core.BlastConfig
import dev.realistictnt.core.BlastConstants
import dev.realistictnt.core.BlastMath
import dev.realistictnt.core.BlastState
import dev.realistictnt.core.TsunamiMath
import net.minecraft.core.BlockPos
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.tags.FluidTags
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.levelgen.Heightmap
import net.minecraft.world.phys.AABB
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

object TsunamiEngine {
	private data class ColumnTerrain(
		val baseY: Int,
		val waterDepth: Int,
		val barrierTopY: Int,
	)

	private data class WaveState(
		val id: Int,
		val dimension: String,
		val center: DoubleArray,
		val seaLevel: Int,
		val yieldTnt: Float,
		val seed: ULong,
		val peakHeight: Double,
		val maxHeight: Int,
		val speedPerTick: Double,
		val startRadius: Double,
		val travelDist: Double,
		val thickness: Double,
		val sectorEnergies: DoubleArray,
		var ticks: Int = 0,
		val terrainCache: HashMap<Long, ColumnTerrain> = HashMap(),
		val activeTopY: HashMap<Long, Int> = HashMap(),
		val washedTier: HashMap<Long, Int> = HashMap(),
	)

	private val waves: MutableList<WaveState> = mutableListOf()
	private var nextWaveId: Int = 1

	fun trySpawnFromBlast(level: ServerLevel, blast: BlastState) {
		val tuning = BlastConfig.get()
		if (!tuning.tsunami) return
		if (blast.yieldTnt < tuning.tsunamiMinYield) return
		if (waves.size >= BlastConstants.TSUNAMI_MAX_ACTIVE) return

		val sectors = BlastConstants.TSUNAMI_SECTORS
		val waterWeights = DoubleArray(sectors)
		val seaHistogram = HashMap<Int, Int>()
		val craterR = BlastMath.craterRadius(blast.yieldTnt)
		val minSampleR = max(4.0, craterR * 0.65)
		val maxSampleR = max(24.0, craterR * 1.45).coerceAtMost(72.0)
		val sampleSteps = 6
		val pos = BlockPos.MutableBlockPos()
		var deepHits = 0

		for (s in 0 until sectors) {
			val theta = ((s + 0.5) / sectors) * 2.0 * Math.PI - Math.PI
			val dirX = cos(theta)
			val dirZ = sin(theta)
			for (step in 0 until sampleSteps) {
				val frac = step.toDouble() / (sampleSteps - 1).coerceAtLeast(1)
				val r = minSampleR + (maxSampleR - minSampleR) * frac
				val sx = floor(blast.center[0] + dirX * r).toInt()
				val sz = floor(blast.center[2] + dirZ * r).toInt()
				val chunk = level.chunkSource.getChunkNow(sx shr 4, sz shr 4) ?: continue
				val topY = findWaterSurfaceY(level, chunk, sx, sz, pos) ?: continue

				var depth = 1
				for (d in 1..5) {
					pos.set(sx, topY - d, sz)
					if (!level.isInWorldBounds(pos)) break
					if (chunk.getBlockState(pos).fluidState.`is`(FluidTags.WATER)) {
						depth++
					} else {
						break
					}
				}
				if (depth >= 2) {
					deepHits++
					waterWeights[s] += if (depth >= 3) 1.0 else 0.6
					seaHistogram[topY] = (seaHistogram[topY] ?: 0) + 1
				}
			}
		}

		if (deepHits < 8 || seaHistogram.isEmpty()) return

		val seaLevel = seaHistogram.entries.maxWithOrNull(
			compareBy<Map.Entry<Int, Int>> { it.value }.thenBy { it.key },
		)?.key ?: return

		val sectorEnergies = TsunamiMath.seedSectorEnergies(waterWeights)
		if (sectorEnergies.none { it > 0.05 }) return

		val peakHeight = TsunamiMath.peakHeight(blast.yieldTnt, tuning.tsunamiMaxHeight)
		val speedPerTick = TsunamiMath.waveSpeed(blast.yieldTnt) / 20.0
		val travelDist = TsunamiMath.travelDistance(blast.yieldTnt)
		val thickness = TsunamiMath.waveThickness(peakHeight)
		val startRadius = max(4.0, craterR * 0.85)
		val dim = WorldOps.dimensionId(level)

		val wave = WaveState(
			id = nextWaveId++,
			dimension = dim,
			center = blast.center.copyOf(),
			seaLevel = seaLevel,
			yieldTnt = blast.yieldTnt,
			seed = blast.seed.toBits().toULong() xor 0x9E37_79B9_7F4A_7C15UL,
			peakHeight = peakHeight,
			maxHeight = tuning.tsunamiMaxHeight,
			speedPerTick = speedPerTick,
			startRadius = startRadius,
			travelDist = travelDist,
			thickness = thickness,
			sectorEnergies = sectorEnergies,
		)
		waves.add(wave)
		WorldOps.debug {
			"tsunami spawned dim=$dim id=${wave.id} yield=${wave.yieldTnt} seaLevel=$seaLevel hits=$deepHits peak=$peakHeight travel=$travelDist startR=$startRadius"
		}
	}

	fun onLevelTick(level: ServerLevel) {
		val dim = WorldOps.dimensionId(level)
		val it = waves.iterator()
		while (it.hasNext()) {
			val wave = it.next()
			if (wave.dimension != dim) continue
			wave.ticks++
			if (wave.ticks < BlastConstants.TSUNAMI_DELAY_TICKS) continue
			if (tickWave(level, wave)) {
				drainAll(level, wave)
				WorldOps.debug { "tsunami finished dim=$dim id=${wave.id}" }
				it.remove()
			}
		}
	}

	fun onLevelUnload(level: ServerLevel) {
		val dim = WorldOps.dimensionId(level)
		val it = waves.iterator()
		while (it.hasNext()) {
			val wave = it.next()
			if (wave.dimension == dim) {
				drainAll(level, wave)
				it.remove()
			}
		}
	}

	fun onServerStopping() {
		waves.clear()
	}

	private fun tickWave(level: ServerLevel, wave: WaveState): Boolean {
		val activeTicks = wave.ticks - BlastConstants.TSUNAMI_DELAY_TICKS
		val crestRadius = wave.startRadius + activeTicks * wave.speedPerTick
		val endRadius = wave.startRadius + wave.travelDist + wave.thickness * 0.75
		if (crestRadius > endRadius) return true

		val frontRadius = crestRadius + wave.thickness * 0.35
		val backRadius = crestRadius - wave.thickness * 0.72
		val progress = ((crestRadius - wave.startRadius) / wave.travelDist).coerceIn(0.0, 1.0)

		drainBehind(level, wave, backRadius - 1.5)

		val innerR = max(wave.startRadius - 1.0, backRadius - 1.5)
		val outerR = min(endRadius, frontRadius + 1.5)
		if (outerR <= innerR) return false

		val pos = BlockPos.MutableBlockPos()
		val columns = BlastMath.ringColumns(wave.center, innerR, outerR)
		var sprayCount = 0
		var spraySampleX = Double.NaN
		var spraySampleY = wave.seaLevel.toDouble()
		var spraySampleZ = Double.NaN

		for (i in columns.indices) {
			val col = columns[i]
			val x = col.x
			val z = col.z
			val dx = (x + 0.5) - wave.center[0]
			val dz = (z + 0.5) - wave.center[2]
			val sector = TsunamiMath.sectorIndex(dx, dz, wave.sectorEnergies.size)
			val energy = wave.sectorEnergies[sector]
			if (energy <= 0.05) continue

			val theta = atan2(dz, dx)
			val noise = BlastMath.angularNoise(theta, wave.seed)
			val localCrest = crestRadius + (noise - 0.5) * 2.5
			val dist = hypot(dx, dz)
			val profile = TsunamiMath.waveProfile(dist - localCrest, wave.thickness)

			val key = packXZ(x, z)
			if (profile <= 0.0) {
				drainColumnIfActive(level, wave, key, x, z, pos)
				continue
			}

			val terrain = inspectOrGetTerrain(level, wave, key, x, z, pos) ?: continue
			val shoaling = TsunamiMath.shoalingFactor(terrain.waterDepth)
			val waveH = TsunamiMath.localWaveHeight(
				peakHeight = wave.peakHeight,
				profileFactor = profile,
				sectorEnergy = energy,
				distanceProgress = progress,
				shoaling = shoaling,
				maxHeight = wave.maxHeight,
			)
			if (waveH < 0.75) {
				drainColumnIfActive(level, wave, key, x, z, pos)
				continue
			}

			val desiredTop = wave.seaLevel + floor(waveH).toInt()
			val currentTier = washTier(waveH)
			val effectiveTerrain = if (terrain.waterDepth == 0 && currentTier > (wave.washedTier[key] ?: 0)) {
				washCoastalColumn(level, wave, key, x, z, desiredTop, waveH, currentTier, terrain, pos)
			} else {
				terrain
			}

			if (effectiveTerrain.barrierTopY > desiredTop + 1 && effectiveTerrain.barrierTopY > effectiveTerrain.baseY) {
				if (effectiveTerrain.barrierTopY > wave.seaLevel + wave.peakHeight + 2.0) {
					wave.sectorEnergies[sector] = (energy * 0.94).let { if (it < 0.08) 0.0 else it }
				}
				drainColumnIfActive(level, wave, key, x, z, pos)
				continue
			}

			val targetTop = max(effectiveTerrain.baseY, desiredTop)
			updateWaterColumn(level, wave, key, x, z, effectiveTerrain.baseY, targetTop, pos)

			if (targetTop > effectiveTerrain.baseY && profile >= 0.70 && waveH >= 2.0) {
				if (spraySampleX.isNaN()) {
					spraySampleX = x + 0.5
					spraySampleY = targetTop.toDouble()
					spraySampleZ = z + 0.5
				}
				if (sprayCount < 6 && ((x * 73856093 xor z * 19349663 xor wave.ticks) and 31) == 0) {
					BlastEffects.onTsunamiSpray(level, x + 0.5, targetTop.toDouble(), z + 0.5, waveH)
					sprayCount++
				}
			}
		}

		if (wave.ticks % 2 == 0) {
			sweepEntities(level, wave, backRadius, frontRadius)
		}

		if (wave.ticks % 6 == 0 && !spraySampleX.isNaN()) {
			val volume = (1.6 + wave.peakHeight / 9.0).toFloat().coerceIn(1.2f, 4.0f)
			level.playSound(
				null,
				spraySampleX,
				spraySampleY,
				spraySampleZ,
				SoundEvents.GENERIC_SPLASH,
				SoundSource.BLOCKS,
				volume,
				0.55f,
			)
		}

		return false
	}

	private fun inspectOrGetTerrain(
		level: ServerLevel,
		wave: WaveState,
		key: Long,
		x: Int,
		z: Int,
		pos: BlockPos.MutableBlockPos,
	): ColumnTerrain? {
		wave.terrainCache[key]?.let { return it }
		val chunk = level.chunkSource.getChunkNow(x shr 4, z shr 4) ?: return null
		val topY = chunk.getHeight(Heightmap.Types.WORLD_SURFACE, x and 15, z and 15)
		pos.set(x, topY, z)
		if (!level.isInWorldBounds(pos)) return null
		val topState = chunk.getBlockState(pos)

		val terrain = if (topState.fluidState.`is`(FluidTags.WATER)) {
			var depth = 1
			for (d in 1..6) {
				pos.set(x, topY - d, z)
				if (!level.isInWorldBounds(pos)) break
				if (chunk.getBlockState(pos).fluidState.`is`(FluidTags.WATER)) {
					depth++
				} else {
					break
				}
			}
			ColumnTerrain(baseY = topY, waterDepth = depth, barrierTopY = topY)
		} else {
			ColumnTerrain(baseY = topY, waterDepth = 0, barrierTopY = topY)
		}
		wave.terrainCache[key] = terrain
		return terrain
	}

	private fun findWaterSurfaceY(
		level: ServerLevel,
		chunk: net.minecraft.world.level.chunk.LevelChunk,
		x: Int,
		z: Int,
		pos: BlockPos.MutableBlockPos,
	): Int? {
		val lx = x and 15
		val lz = z and 15
		val worldY = chunk.getHeight(Heightmap.Types.WORLD_SURFACE, lx, lz)
		pos.set(x, worldY, z)
		if (level.isInWorldBounds(pos) && chunk.getBlockState(pos).fluidState.`is`(FluidTags.WATER)) {
			return worldY
		}
		val noLeavesY = chunk.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, lx, lz)
		if (noLeavesY != worldY) {
			pos.set(x, noLeavesY, z)
			if (level.isInWorldBounds(pos) && chunk.getBlockState(pos).fluidState.`is`(FluidTags.WATER)) {
				return noLeavesY
			}
		}
		return null
	}

	private fun washTier(waveH: Double): Int = when {
		waveH >= 12.0 -> 3
		waveH >= 6.5 -> 2
		waveH >= 1.5 -> 1
		else -> 0
	}

	private fun washCoastalColumn(
		level: ServerLevel,
		wave: WaveState,
		key: Long,
		x: Int,
		z: Int,
		desiredTop: Int,
		waveH: Double,
		tier: Int,
		initial: ColumnTerrain,
		pos: BlockPos.MutableBlockPos,
	): ColumnTerrain {
		wave.washedTier[key] = tier
		val chunk = level.chunkSource.getChunkNow(x shr 4, z shr 4) ?: return initial
		val air = Blocks.AIR.defaultBlockState()
		val initialTop = max(initial.baseY, initial.barrierTopY)
		val bottomY = max(level.minY + 1, min(wave.seaLevel - 1, initial.baseY - 3))
		val topCheckY = min(initialTop, max(wave.seaLevel + 1, desiredTop))
		var topSolidY = bottomY - 1

		for (y in bottomY..topCheckY) {
			pos.set(x, y, z)
			if (!level.isInWorldBounds(pos)) continue
			val state = chunk.getBlockState(pos)
			if (state.isAir || state.fluidState.`is`(FluidTags.WATER)) continue
			val cover = BlastMath.coverOf(WorldOps.blockName(state))
			val heightAboveSea = (y - wave.seaLevel).coerceAtLeast(0)
			val effectiveH = waveH - heightAboveSea * 0.55
			if (TsunamiMath.canWashAway(cover, effectiveH)) {
				WorldOps.setWaveBlock(level, x, y, z, air)
			} else {
				topSolidY = y
			}
		}

		// Preserve any unwashed overhang/solid blocks above topCheckY
		val barrierY = if (initialTop > topCheckY) initialTop else max(topSolidY, wave.seaLevel - 2)
		val newBaseY = max(topSolidY, wave.seaLevel - 2)
		val updated = ColumnTerrain(baseY = newBaseY, waterDepth = 0, barrierTopY = barrierY)
		wave.terrainCache[key] = updated
		return updated
	}

	private fun updateWaterColumn(
		level: ServerLevel,
		wave: WaveState,
		key: Long,
		x: Int,
		z: Int,
		baseY: Int,
		targetTop: Int,
		pos: BlockPos.MutableBlockPos,
	) {
		val currentTop = wave.activeTopY[key] ?: baseY
		val clampedTarget = max(baseY, targetTop)
		if (clampedTarget == currentTop) return

		if (clampedTarget > currentTop) {
			val water = Blocks.WATER.defaultBlockState()
			for (y in (currentTop + 1)..clampedTarget) {
				pos.set(x, y, z)
				val state = WorldOps.blockState(level, x, y, z) ?: continue
				if (state.isAir || state.fluidState.`is`(FluidTags.WATER)) {
					WorldOps.setWaveBlock(level, x, y, z, water)
				}
			}
		} else {
			val air = Blocks.AIR.defaultBlockState()
			for (y in currentTop downTo (clampedTarget + 1)) {
				if (y <= baseY) break
				val state = WorldOps.blockState(level, x, y, z) ?: continue
				if (state.fluidState.`is`(FluidTags.WATER)) {
					WorldOps.setWaveBlock(level, x, y, z, air)
				}
			}
		}

		if (clampedTarget > baseY) {
			wave.activeTopY[key] = clampedTarget
		} else {
			wave.activeTopY.remove(key)
		}
	}

	private fun drainColumnIfActive(
		level: ServerLevel,
		wave: WaveState,
		key: Long,
		x: Int,
		z: Int,
		pos: BlockPos.MutableBlockPos,
	) {
		val currentTop = wave.activeTopY.remove(key) ?: return
		val baseY = wave.terrainCache[key]?.baseY ?: wave.seaLevel
		val air = Blocks.AIR.defaultBlockState()
		for (y in currentTop downTo (baseY + 1)) {
			pos.set(x, y, z)
			val state = WorldOps.blockState(level, x, y, z) ?: continue
			if (state.fluidState.`is`(FluidTags.WATER)) {
				WorldOps.setWaveBlock(level, x, y, z, air)
			}
		}
	}

	private fun drainBehind(level: ServerLevel, wave: WaveState, cutoffR: Double) {
		if (wave.activeTopY.isEmpty()) return
		val cutoffSq = if (cutoffR <= 0.0) 0.0 else cutoffR * cutoffR
		val air = Blocks.AIR.defaultBlockState()
		val toRemove = ArrayList<Long>()
		for ((key, topY) in wave.activeTopY) {
			val x = unpackX(key)
			val z = unpackZ(key)
			val dx = (x + 0.5) - wave.center[0]
			val dz = (z + 0.5) - wave.center[2]
			if (dx * dx + dz * dz < cutoffSq) {
				val baseY = wave.terrainCache[key]?.baseY ?: wave.seaLevel
				for (y in topY downTo (baseY + 1)) {
					val state = WorldOps.blockState(level, x, y, z) ?: continue
					if (state.fluidState.`is`(FluidTags.WATER)) {
						WorldOps.setWaveBlock(level, x, y, z, air)
					}
				}
				toRemove.add(key)
			}
		}
		for (k in toRemove) wave.activeTopY.remove(k)
	}

	private fun drainAll(level: ServerLevel, wave: WaveState) {
		if (wave.activeTopY.isEmpty()) return
		val air = Blocks.AIR.defaultBlockState()
		for ((key, topY) in wave.activeTopY) {
			val x = unpackX(key)
			val z = unpackZ(key)
			val baseY = wave.terrainCache[key]?.baseY ?: wave.seaLevel
			for (y in topY downTo (baseY + 1)) {
				val state = WorldOps.blockState(level, x, y, z) ?: continue
				if (state.fluidState.`is`(FluidTags.WATER)) {
					WorldOps.setWaveBlock(level, x, y, z, air)
				}
			}
		}
		wave.activeTopY.clear()
	}

	private fun sweepEntities(
		level: ServerLevel,
		wave: WaveState,
		backRadius: Double,
		frontRadius: Double,
	) {
		val rBound = frontRadius + 2.0
		val box = AABB(
			wave.center[0] - rBound,
			(wave.seaLevel - 4).toDouble(),
			wave.center[2] - rBound,
			wave.center[0] + rBound,
			(wave.seaLevel + wave.maxHeight + 4).toDouble(),
			wave.center[2] + rBound,
		)
		val entities = level.getEntities(null as Entity?, box)
		val minR = max(0.5, backRadius)
		for (entity in entities) {
			if (!entity.isAlive || entity.isSpectator) continue
			val dx = entity.x - wave.center[0]
			val dz = entity.z - wave.center[2]
			val dist = hypot(dx, dz)
			if (dist < minR || dist > frontRadius + 1.0) continue

			val sector = TsunamiMath.sectorIndex(dx, dz, wave.sectorEnergies.size)
			val energy = wave.sectorEnergies[sector]
			if (energy <= 0.05) continue

			val key = packXZ(floor(entity.x).toInt(), floor(entity.z).toInt())
			val activeTop = wave.activeTopY[key] ?: continue
			if (entity.y > activeTop + 2.0 || entity.y < wave.seaLevel - 4.0) continue

			val waveH = (activeTop - wave.seaLevel).toDouble().coerceAtLeast(1.0)
			val dirX = dx / dist
			val dirZ = dz / dist
			val pushSpeed = (0.35 + waveH * 0.075).coerceAtMost(1.35)
			val lift = (0.18 + waveH * 0.035).coerceAtMost(0.65)
			entity.push(dirX * pushSpeed, lift, dirZ * pushSpeed)
			if (entity is ServerPlayer) {
				entity.connection.send(ClientboundSetEntityMotionPacket(entity))
			}

			if (entity is LivingEntity && waveH >= 4.0 && wave.ticks % 6 == 0) {
				val dmg = ((waveH - 3.0) * 0.75).toFloat().coerceIn(1.0f, 8.0f)
				entity.hurtServer(level, level.damageSources().drown(), dmg)
			}
		}
	}

	private fun packXZ(x: Int, z: Int): Long = (x.toLong() shl 32) or (z.toLong() and 0xFFFF_FFFFL)

	private fun unpackX(key: Long): Int = (key shr 32).toInt()

	private fun unpackZ(key: Long): Int = key.toInt()
}
