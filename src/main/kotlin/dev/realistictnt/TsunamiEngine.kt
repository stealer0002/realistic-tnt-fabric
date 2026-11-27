package dev.realistictnt

import dev.realistictnt.core.BlastConfig
import dev.realistictnt.core.BlastConstants
import dev.realistictnt.core.BlastMath
import dev.realistictnt.core.BlastState
import dev.realistictnt.core.CoverKind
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
import net.minecraft.world.level.block.LiquidBlock
import net.minecraft.world.level.chunk.LevelChunk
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
		val floodEnabled: Boolean,
		val shaderEnabled: Boolean,
		val speedPerTick: Double,
		val startRadius: Double,
		val travelDist: Double,
		val thickness: Double,
		val sectorEnergies: DoubleArray,
		val sectorHeightCaps: DoubleArray,
		val sectorWaterStartR: DoubleArray,
		var ticks: Int = 0,
		val terrainCache: HashMap<Long, ColumnTerrain> = HashMap(),
		val activeTopY: HashMap<Long, Int> = HashMap(),
		val washedTier: HashMap<Long, Int> = HashMap(),
		val maxInundation: HashMap<Long, Double> = HashMap(),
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
		val depthSum = DoubleArray(sectors)
		val depthHits = IntArray(sectors)
		val sectorWaterStartR = DoubleArray(sectors) { Double.POSITIVE_INFINITY }
		val seaHistogram = HashMap<Int, Int>()
		val craterR = BlastMath.craterRadius(blast.yieldTnt)
		val minSampleR = max(3.0, craterR * 0.6)
		val maxSampleR = max(20.0, craterR * 1.35).coerceAtMost(56.0)
		val sampleSteps = 7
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
				for (d in 1..7) {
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
					waterWeights[s] += when {
						depth >= 4 -> 1.0
						depth == 3 -> 0.75
						else -> 0.55
					}
					depthSum[s] += depth.toDouble()
					depthHits[s]++
					if (r < sectorWaterStartR[s]) sectorWaterStartR[s] = r
					seaHistogram[topY] = (seaHistogram[topY] ?: 0) + 1
				}
			}
		}

		if (deepHits < 8 || seaHistogram.isEmpty()) return

		val seaLevel = seaHistogram.entries.maxWithOrNull(
			compareBy<Map.Entry<Int, Int>> { it.value }.thenBy { it.key },
		)?.key ?: return

		val sectorEnergies = TsunamiMath.seedSectorEnergies(waterWeights, maxSectorWeight = sampleSteps.toDouble())
		if (sectorEnergies.none { it > 0.05 }) return

		val startRadius = max(5.0, craterR * 1.05)
		val sectorHeightCaps = computeSectorHeightCaps(depthSum, depthHits, tuning.tsunamiMaxHeight)
		resolveInheritedWaterStartR(sectorEnergies, sectorWaterStartR, startRadius)

		val peakHeight = TsunamiMath.peakHeight(blast.yieldTnt, tuning.tsunamiMaxHeight)
		val speedPerTick = TsunamiMath.waveSpeed(blast.yieldTnt) / 20.0
		val travelDist = TsunamiMath.travelDistance(blast.yieldTnt)
		val thickness = TsunamiMath.waveThickness(peakHeight)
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
			floodEnabled = tuning.tsunamiFlood,
			shaderEnabled = tuning.tsunamiShader,
			speedPerTick = speedPerTick,
			startRadius = startRadius,
			travelDist = travelDist,
			thickness = thickness,
			sectorEnergies = sectorEnergies,
			sectorHeightCaps = sectorHeightCaps,
			sectorWaterStartR = sectorWaterStartR,
		)
		waves.add(wave)
		val (sectorScales, sectorStart) = TsunamiMath.packVisualSectors16(
			sectorEnergies = sectorEnergies,
			sectorHeightCaps = sectorHeightCaps,
			peakHeight = peakHeight,
			sectorWaterStartR = sectorWaterStartR,
		)
		val payload = TsunamiSpawnPayload(
			waveId = wave.id,
			dimension = dim,
			cx = wave.center[0],
			seaLevel = seaLevel.toDouble(),
			cz = wave.center[2],
			peakHeight = peakHeight.toFloat(),
			speedBlocksPerSec = (speedPerTick * 20.0).toFloat(),
			startRadius = startRadius.toFloat(),
			travelDist = travelDist.toFloat(),
			thickness = thickness.toFloat(),
			seed = blast.seed,
			sectorScales = sectorScales,
			sectorStartR = sectorStart,
		)
		ModNetworking.sendToNearby(
			level,
			wave.center[0],
			seaLevel.toDouble(),
			wave.center[2],
			max(320.0, startRadius + travelDist + 160.0),
			payload,
		)
		WorldOps.debug {
			"tsunami spawned dim=$dim id=${wave.id} yield=${wave.yieldTnt} seaLevel=$seaLevel hits=$deepHits peak=$peakHeight travel=$travelDist startR=$startRadius flood=${wave.floodEnabled}"
		}
	}

	private fun computeSectorHeightCaps(
		depthSum: DoubleArray,
		depthHits: IntArray,
		maxHeight: Int,
	): DoubleArray {
		val n = depthSum.size
		val kernel = doubleArrayOf(0.10, 0.20, 0.40, 0.20, 0.10)
		val caps = DoubleArray(n)
		for (s in 0 until n) {
			var weightedDepth = 0.0
			var totalWeight = 0.0
			for (k in -2..2) {
				val idx = ((s + k) % n + n) % n
				val hits = depthHits[idx]
				if (hits > 0) {
					val w = kernel[k + 2]
					weightedDepth += (depthSum[idx] / hits) * w
					totalWeight += w
				}
			}
			val avgDepth = if (totalWeight > 0.0) weightedDepth / totalWeight else 2.0
			caps[s] = TsunamiMath.depthHeightCap(avgDepth, maxHeight)
		}
		return caps
	}

	private fun resolveInheritedWaterStartR(
		sectorEnergies: DoubleArray,
		sectorWaterStartR: DoubleArray,
		fallbackStartR: Double,
	) {
		val n = sectorEnergies.size
		val resolved = sectorWaterStartR.copyOf()
		for (s in 0 until n) {
			if (sectorEnergies[s] <= 0.05 || resolved[s].isFinite()) continue
			var best = Double.POSITIVE_INFINITY
			for (k in -2..2) {
				val idx = ((s + k) % n + n) % n
				if (sectorWaterStartR[idx] < best) best = sectorWaterStartR[idx]
			}
			resolved[s] = if (best.isFinite()) best else fallbackStartR
		}
		for (s in 0 until n) {
			sectorWaterStartR[s] = if (resolved[s].isFinite()) resolved[s] else fallbackStartR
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
				drainAll(level, wave, allowFlood = wave.floodEnabled)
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
				drainAll(level, wave, allowFlood = false)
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

		drainBehind(level, wave, backRadius - 1.5, allowFlood = wave.floodEnabled)

		val innerR = max(wave.startRadius - 1.0, backRadius - 1.5)
		val outerR = min(endRadius, frontRadius + 1.5)
		if (outerR <= innerR) return false

		val pos = BlockPos.MutableBlockPos()
		val columns = BlastMath.ringColumns(wave.center, innerR, outerR)
		val sectors = wave.sectorEnergies.size
		val landCrestCount = IntArray(sectors)
		val totalCrestCount = IntArray(sectors)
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
			val sector = TsunamiMath.sectorIndex(dx, dz, sectors)
			val energy = wave.sectorEnergies[sector]
			if (energy <= 0.05) continue

			val dist = hypot(dx, dz)
			val key = packXZ(x, z)
			if (dist < wave.sectorWaterStartR[sector] - 1.0) {
				drainColumnIfActive(level, wave, key, x, z, allowFlood = false)
				continue
			}

			val theta = atan2(dz, dx)
			val noise = BlastMath.angularNoise(theta, wave.seed)
			val localCrest = crestRadius + (noise - 0.5) * 2.5
			val profile = TsunamiMath.waveProfile(dist - localCrest, wave.thickness)

			if (profile <= 0.0) {
				drainColumnIfActive(level, wave, key, x, z, allowFlood = wave.floodEnabled)
				continue
			}

			val terrain = inspectOrGetTerrain(level, wave, key, x, z, pos) ?: continue
			if (profile >= 0.45) {
				totalCrestCount[sector]++
				if (terrain.waterDepth == 0) landCrestCount[sector]++
			}

			val shoaling = TsunamiMath.shoalingFactor(terrain.waterDepth)
			val waveH = TsunamiMath.localWaveHeight(
				peakHeight = wave.peakHeight,
				profileFactor = profile,
				sectorEnergy = energy,
				distanceProgress = progress,
				shoaling = shoaling,
				maxHeight = wave.maxHeight,
				heightCap = wave.sectorHeightCaps[sector],
			)
			if (waveH < 0.75) {
				drainColumnIfActive(level, wave, key, x, z, allowFlood = wave.floodEnabled)
				continue
			}

			val desiredTop = wave.seaLevel + floor(waveH).toInt()
			val physicalWaveH = if (wave.shaderEnabled) waveH * 0.55 else waveH
			val physicalDesiredTop = wave.seaLevel + floor(physicalWaveH).toInt()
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
				drainColumnIfActive(level, wave, key, x, z, allowFlood = wave.floodEnabled)
				continue
			}

			val physicalTargetTop = max(effectiveTerrain.baseY, physicalDesiredTop)
			updateWaterColumn(level, wave, key, x, z, effectiveTerrain.baseY, physicalTargetTop, effectiveTerrain.waterDepth == 0, pos)

			val inundationTop = max(effectiveTerrain.baseY, desiredTop)
			if (effectiveTerrain.waterDepth == 0 && inundationTop > effectiveTerrain.baseY) {
				val depthHere = (inundationTop - effectiveTerrain.baseY).toDouble()
				val prev = wave.maxInundation[key] ?: 0.0
				if (depthHere > prev) wave.maxInundation[key] = depthHere
			}

			val sprayTop = max(physicalTargetTop, inundationTop)
			if (inundationTop > effectiveTerrain.baseY && profile >= 0.70 && waveH >= 2.0) {
				if (spraySampleX.isNaN()) {
					spraySampleX = x + 0.5
					spraySampleY = sprayTop.toDouble()
					spraySampleZ = z + 0.5
				}
				if (sprayCount < 6 && ((x * 73856093 xor z * 19349663 xor wave.ticks) and 31) == 0) {
					BlastEffects.onTsunamiSpray(level, x + 0.5, sprayTop.toDouble(), z + 0.5, waveH)
					sprayCount++
				}
			}
		}

		for (s in 0 until sectors) {
			if (totalCrestCount[s] > 0 && landCrestCount[s] * 2 >= totalCrestCount[s]) {
				wave.sectorEnergies[s] = (wave.sectorEnergies[s] * 0.945).let { if (it < 0.08) 0.0 else it }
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
		chunk: LevelChunk,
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
		isLand: Boolean,
		pos: BlockPos.MutableBlockPos,
	) {
		val currentTop = wave.activeTopY[key] ?: baseY
		val clampedTarget = max(baseY, targetTop)
		if (clampedTarget == currentTop) return

		if (clampedTarget > currentTop) {
			val waveWater = Blocks.WATER.defaultBlockState().setValue(LiquidBlock.LEVEL, 8)
			val minFillY = if (isLand) max(baseY + 1, wave.seaLevel - 3) else baseY + 1
			val startY = max(currentTop + 1, minFillY)
			for (y in startY..clampedTarget) {
				pos.set(x, y, z)
				val state = WorldOps.blockState(level, x, y, z) ?: continue
				if (state.isAir || state.fluidState.`is`(FluidTags.WATER)) {
					WorldOps.setWaveBlock(level, x, y, z, waveWater)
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
		allowFlood: Boolean,
	) {
		val currentTop = wave.activeTopY.remove(key) ?: return
		drainColumn(level, wave, key, x, z, currentTop, allowFlood)
	}

	private fun drainBehind(level: ServerLevel, wave: WaveState, cutoffR: Double, allowFlood: Boolean) {
		if (wave.activeTopY.isEmpty()) return
		val cutoffSq = if (cutoffR <= 0.0) 0.0 else cutoffR * cutoffR
		val toRemove = ArrayList<Long>()
		for ((key, topY) in wave.activeTopY) {
			val x = unpackX(key)
			val z = unpackZ(key)
			val dx = (x + 0.5) - wave.center[0]
			val dz = (z + 0.5) - wave.center[2]
			if (dx * dx + dz * dz < cutoffSq) {
				drainColumn(level, wave, key, x, z, topY, allowFlood)
				toRemove.add(key)
			}
		}
		for (k in toRemove) wave.activeTopY.remove(k)
	}

	private fun drainAll(level: ServerLevel, wave: WaveState, allowFlood: Boolean) {
		if (wave.activeTopY.isEmpty()) return
		for ((key, topY) in wave.activeTopY) {
			drainColumn(level, wave, key, unpackX(key), unpackZ(key), topY, allowFlood)
		}
		wave.activeTopY.clear()
	}

	private fun drainColumn(
		level: ServerLevel,
		wave: WaveState,
		key: Long,
		x: Int,
		z: Int,
		currentTop: Int,
		allowFlood: Boolean,
	) {
		val terrain = wave.terrainCache[key]
		val baseY = terrain?.baseY ?: wave.seaLevel
		val inundation = wave.maxInundation.remove(key) ?: 0.0
		var floodTop = baseY
		var fillBelowSea = false
		var erodeFlushPuddle = false

		if (allowFlood && terrain != null && terrain.waterDepth == 0 && inundation >= 1.2) {
			val floorState = WorldOps.blockState(level, x, baseY, z)
			val hasSolidFloor = floorState != null && !floorState.isAir && !floorState.fluidState.`is`(FluidTags.WATER)
			if (hasSolidFloor) {
				if (baseY < wave.seaLevel) {
					floodTop = wave.seaLevel
					fillBelowSea = true
				} else if (
					baseY in wave.seaLevel..(wave.seaLevel + 2) &&
					TsunamiMath.shouldLeaveFloodPool(x, z, baseY, wave.seaLevel, inundation, wave.seed) &&
					hasAllEightNonAirNeighbors(level, x, baseY, z)
				) {
					val floorCover = BlastMath.coverOf(WorldOps.blockName(floorState))
					val below = WorldOps.blockState(level, x, baseY - 1, z)
					val hasSolidBelow = below != null && !below.isAir && below.fluidState.isEmpty
					if (floorCover.kind == CoverKind.BREAKS && floorCover.breakTier == BlastConstants.SOIL && hasSolidBelow) {
						floodTop = baseY
						erodeFlushPuddle = true
					}
				}
			}
		}

		// Drain transient wave water FIRST so neighbor updates never cascade into source blocks
		val air = Blocks.AIR.defaultBlockState()
		for (y in currentTop downTo (floodTop + 1)) {
			val state = WorldOps.blockState(level, x, y, z) ?: continue
			if (state.fluidState.`is`(FluidTags.WATER)) {
				WorldOps.setWaveBlock(level, x, y, z, air)
			}
		}

		if (fillBelowSea) {
			val water = Blocks.WATER.defaultBlockState()
			val fillFrom = max(baseY + 1, wave.seaLevel - 4)
			for (y in fillFrom..wave.seaLevel) {
				val cur = WorldOps.blockState(level, x, y, z) ?: continue
				if (cur.isAir || cur.fluidState.`is`(FluidTags.WATER)) {
					WorldOps.setBlockStandard(level, x, y, z, water)
				}
			}
		} else if (erodeFlushPuddle) {
			WorldOps.setBlockStandard(level, x, baseY, z, Blocks.WATER.defaultBlockState())
		}
	}

	private fun hasAllEightNonAirNeighbors(level: ServerLevel, x: Int, y: Int, z: Int): Boolean {
		for (ox in -1..1) {
			for (oz in -1..1) {
				if (ox == 0 && oz == 0) continue
				val st = WorldOps.blockState(level, x + ox, y, z + oz) ?: return false
				if (st.isAir) return false
			}
		}
		return true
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
