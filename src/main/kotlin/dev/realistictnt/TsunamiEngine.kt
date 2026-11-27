package dev.realistictnt

import dev.realistictnt.core.BlastConfig
import dev.realistictnt.core.BlastConstants
import dev.realistictnt.core.BlastMath
import dev.realistictnt.core.BlastState
import dev.realistictnt.core.TsunamiMath
import net.minecraft.core.BlockPos
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.tags.FluidTags
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.LiquidBlock
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.chunk.LevelChunk
import net.minecraft.world.level.levelgen.Heightmap
import net.minecraft.world.level.material.Fluids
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
		var yieldTnt: Float,
		val seed: ULong,
		var peakHeight: Double,
		val maxHeight: Int,
		val floodEnabled: Boolean,
		var speedPerTick: Double,
		var startRadius: Double,
		var travelDist: Double,
		var thickness: Double,
		val sectorEnergies: DoubleArray,
		/** Energies as seeded at spawn: a merge restart starts from these, not from the decayed ones. */
		val seededEnergies: DoubleArray = sectorEnergies.copyOf(),
		val sectorHeightCaps: DoubleArray,
		val sectorWaterStartR: DoubleArray,
		var ticks: Int = 0,
		val terrainCache: HashMap<Long, ColumnTerrain> = HashMap(),
		val activeTopY: HashMap<Long, Int> = HashMap(),
		val washedTier: HashMap<Long, Int> = HashMap(),
		val maxInundation: HashMap<Long, Double> = HashMap(),
		val sourceBlastId: Long = 0L,
		val blastSeed: Float = 0.0f,
		/** Claude M17: crest radius the water has really reached (advances only when its ring is written). */
		var crest: Double = 0.0,
		/** Index into the current ring's columns where the last tick ran out of write budget. */
		var resumeIndex: Int = 0,
		/** True while the crest waits for its ring to be finished. */
		var holding: Boolean = false,
		var crestDone: Boolean = false,
		var finishSent: Boolean = false,
		/** Columns the crest has left, draining slowly to their settled flood level. */
		val receding: HashMap<Long, Recede> = HashMap(),
		var writes: Int = 0,
		/** Debug census: land columns the water ever stood on, by floor height band (0-1, 2-4, 5+). */
		val everWet: HashSet<Long> = HashSet(),
		/** Highest wave height (blocks above sea) each land column has seen: sets its run-up sheet. */
		val peakWave: HashMap<Long, Double> = HashMap(),
		/** Debug: settle kinds by floor band. */
		val settleStats: IntArray = IntArray(12),
		val landCrestCount: IntArray = IntArray(BlastConstants.TSUNAMI_SECTORS),
		val totalCrestCount: IntArray = IntArray(BlastConstants.TSUNAMI_SECTORS),
		val barrierHit: BooleanArray = BooleanArray(BlastConstants.TSUNAMI_SECTORS),
	)

	private class Recede(
		var top: Int,
		val settleTop: Int,
		val settle: TsunamiMath.Settle,
		var nextTick: Int,
		val interval: Int,
		val land: Boolean,
	)

	private val WAVE_WATER: BlockState = Blocks.WATER.defaultBlockState().setValue(LiquidBlock.LEVEL, 8)

	/** Water blocks the moving crest may write per tick; past it the crest holds (see tickWave). */
	private const val WAVE_WRITES_PER_TICK: Int = 9000

	/** Water blocks the receding columns may remove per tick. */
	private const val RECEDE_WRITES_PER_TICK: Int = 3000

	/** Ticks a sea column keeps the passing wave's water before falling back to sea level. */
	private const val SEA_HOLD_TICKS: Int = 3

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
			speedPerTick = speedPerTick,
			startRadius = startRadius,
			travelDist = travelDist,
			thickness = thickness,
			sectorEnergies = sectorEnergies,
			sectorHeightCaps = sectorHeightCaps,
			sectorWaterStartR = sectorWaterStartR,
			sourceBlastId = blast.id,
			blastSeed = blast.seed,
			crest = startRadius,
		)
		waves.add(wave)
		broadcast(level, wave)
		WorldOps.debug {
			"tsunami spawned dim=$dim id=${wave.id} yield=${wave.yieldTnt} seaLevel=$seaLevel hits=$deepHits peak=$peakHeight travel=$travelDist startR=$startRadius flood=${wave.floodEnabled}"
		}
	}

	private fun broadcast(level: ServerLevel, wave: WaveState) {
		val (sectorScales, sectorStart) = TsunamiMath.packVisualSectors16(
			sectorEnergies = wave.sectorEnergies,
			sectorHeightCaps = wave.sectorHeightCaps,
			peakHeight = wave.peakHeight,
			sectorWaterStartR = wave.sectorWaterStartR,
		)
		val payload = TsunamiSpawnPayload(
			waveId = wave.id,
			dimension = wave.dimension,
			cx = wave.center[0],
			seaLevel = wave.seaLevel.toDouble(),
			cz = wave.center[2],
			peakHeight = wave.peakHeight.toFloat(),
			speedBlocksPerSec = (wave.speedPerTick * 20.0).toFloat(),
			startRadius = wave.startRadius.toFloat(),
			travelDist = wave.travelDist.toFloat(),
			thickness = wave.thickness.toFloat(),
			seed = wave.blastSeed,
			sectorScales = sectorScales,
			sectorStartR = sectorStart,
		)
		ModNetworking.sendToNearby(
			level,
			wave.center[0],
			wave.seaLevel.toDouble(),
			wave.center[2],
			max(320.0, wave.startRadius + wave.travelDist + 160.0),
			payload,
		)
	}

	/**
	 * Nearby charges that chain-detonate join the first blast (BlastMath.joins). The wave must follow
	 * the merged yield like the crater does: spawn it if the first contributor was too small, or grow it.
	 */
	fun onBlastMerged(level: ServerLevel, blast: BlastState) {
		val tuning = BlastConfig.get()
		if (!tuning.tsunami) return
		val dim = WorldOps.dimensionId(level)
		val wave = waves.firstOrNull { it.dimension == dim && it.sourceBlastId == blast.id }
		if (wave == null) {
			trySpawnFromBlast(level, blast)
			return
		}
		if (blast.yieldTnt <= wave.yieldTnt) return
		// Restarting from the larger crater: take down what the smaller wave raised so far, and give the
		// bigger wave back the full energy of every sector (the small one had worn some down over land).
		drainActive(level, wave, toSettle = false)
		wave.seededEnergies.copyInto(wave.sectorEnergies)
		wave.landCrestCount.fill(0)
		wave.totalCrestCount.fill(0)
		wave.barrierHit.fill(false)
		wave.yieldTnt = blast.yieldTnt
		wave.peakHeight = TsunamiMath.peakHeight(blast.yieldTnt, wave.maxHeight)
		wave.speedPerTick = TsunamiMath.waveSpeed(blast.yieldTnt) / 20.0
		wave.travelDist = TsunamiMath.travelDistance(blast.yieldTnt)
		wave.thickness = TsunamiMath.waveThickness(wave.peakHeight)
		wave.startRadius = max(5.0, BlastMath.craterRadius(blast.yieldTnt) * 1.05)
		// Receding columns are timed on wave.ticks, which restarts from 0.
		for (r in wave.receding.values) r.nextTick -= wave.ticks
		wave.ticks = 0
		wave.crest = wave.startRadius
		wave.resumeIndex = 0
		wave.holding = false
		wave.crestDone = false
		wave.finishSent = false
		broadcast(level, wave)
		WorldOps.debug { "tsunami grown by merge dim=$dim id=${wave.id} yield=${wave.yieldTnt} peak=${wave.peakHeight}" }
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
		if (censusLater.isNotEmpty()) {
			val cit = censusLater.iterator()
			while (cit.hasNext()) {
				val (w, due) = cit.next()
				if (w.dimension != dim) continue
				w.ticks++
				if (w.ticks >= due) {
					WorldOps.debug { "tsunami census+10s id=${w.id} ${floodCensus(level, w)}" }
					cit.remove()
				}
			}
		}
		val it = waves.iterator()
		while (it.hasNext()) {
			val wave = it.next()
			if (wave.dimension != dim) continue
			wave.ticks++
			if (wave.ticks < BlastConstants.TSUNAMI_DELAY_TICKS) {
				sendSync(level, wave)
				continue
			}
			val t0 = if (WorldOps.debugOn) System.nanoTime() else 0L
			val finished = tickWave(level, wave)
			sendSync(level, wave)
			if (WorldOps.debugOn) {
				val ms = (System.nanoTime() - t0) / 1_000_000.0
				WorldOps.debug {
					"perf wave=${wave.id} t=${wave.ticks} crest=%.1f hold=${wave.holding} active=${wave.activeTopY.size} receding=${wave.receding.size} writes=${wave.writes} ms=%.2f".format(wave.crest, ms)
				}
			}
			if (finished) {
				WorldOps.debug { "tsunami finished dim=$dim id=${wave.id} ${floodCensus(level, wave)}" }
				if (WorldOps.debugOn) censusLater.add(wave to wave.ticks + 200)
				it.remove()
			}
		}
	}

	/** Debug only: waves whose flooding is counted again 10 s after they finished. */
	private val censusLater: MutableList<Pair<WaveState, Int>> = mutableListOf()

	/**
	 * Claude M17: crest radius, live sector energies and end of wave, every tick, so the client's shader wall
	 * is drawn where the real water is (and dies where the real water died).
	 */
	private fun sendSync(level: ServerLevel, wave: WaveState) {
		if (wave.finishSent) return
		if (level.players().isEmpty()) return
		val (scales, _) = TsunamiMath.packVisualSectors16(
			sectorEnergies = wave.sectorEnergies,
			sectorHeightCaps = wave.sectorHeightCaps,
			peakHeight = wave.peakHeight,
			sectorWaterStartR = wave.sectorWaterStartR,
		)
		val payload = TsunamiSyncPayload(
			waveId = wave.id,
			dimension = wave.dimension,
			ticks = wave.ticks,
			crestRadius = wave.crest.toFloat(),
			sectorScales = scales,
			finished = wave.crestDone,
		)
		if (wave.crestDone) wave.finishSent = true
		ModNetworking.sendToNearby(
			level,
			wave.center[0],
			wave.seaLevel.toDouble(),
			wave.center[2],
			max(320.0, wave.startRadius + wave.travelDist + 160.0),
			payload,
		)
	}

	fun onLevelUnload(level: ServerLevel) {
		val dim = WorldOps.dimensionId(level)
		val it = waves.iterator()
		while (it.hasNext()) {
			val wave = it.next()
			if (wave.dimension == dim) {
				drainActive(level, wave, toSettle = true)
				settleAllNow(level, wave)
				it.remove()
			}
		}
		censusLater.removeAll { it.first.dimension == dim }
	}

	/**
	 * SERVER_STOPPING runs before the worlds are saved: drain every wave now, otherwise the raised water
	 * of a wave in progress is saved into the world as a permanent wall of still water. Columns that
	 * were receding jump straight to the flooding they would have settled to.
	 */
	fun onServerStopping(server: MinecraftServer) {
		for (level in server.allLevels) {
			onLevelUnload(level)
		}
		waves.clear()
		censusLater.clear()
	}

	/**
	 * A chunk leaving the loaded area mid-wave would keep its raised water forever (the drains can only
	 * reach loaded chunks), so take this chunk's raised and receding columns down to their settled level
	 * straight on the chunk before it is saved.
	 */
	fun onChunkUnload(level: ServerLevel, chunk: LevelChunk) {
		if (waves.isEmpty()) return
		val dim = WorldOps.dimensionId(level)
		val cx = chunk.pos.x()
		val cz = chunk.pos.z()
		val air = Blocks.AIR.defaultBlockState()
		val pos = BlockPos.MutableBlockPos()
		var changed = false
		fun clearAbove(x: Int, z: Int, top: Int, keepTo: Int) {
			for (y in top downTo keepTo + 1) {
				if (y < chunk.minY || y > chunk.maxY) continue
				pos.set(x, y, z)
				if (chunk.getBlockState(pos).fluidState.`is`(FluidTags.WATER)) {
					chunk.setBlockState(pos, air, WorldOps.SILENT_WAVE_FLAGS)
					changed = true
				}
			}
		}
		for (wave in waves) {
			if (wave.dimension != dim) continue
			if (wave.activeTopY.isEmpty() && wave.receding.isEmpty()) continue
			// Cheap reject: chunks outside the wave's reach have nothing of it.
			val reach = wave.startRadius + wave.travelDist + wave.thickness + 16.0
			val ccx = cx * 16 + 8.0 - wave.center[0]
			val ccz = cz * 16 + 8.0 - wave.center[2]
			if (ccx * ccx + ccz * ccz > reach * reach) continue
			val it = wave.activeTopY.entries.iterator()
			while (it.hasNext()) {
				val entry = it.next()
				val key = entry.key
				val x = unpackX(key)
				val z = unpackZ(key)
				if ((x shr 4) != cx || (z shr 4) != cz) continue
				clearAbove(x, z, entry.value, settledTopOf(wave, key))
				wave.maxInundation.remove(key)
				it.remove()
			}
			val rit = wave.receding.entries.iterator()
			while (rit.hasNext()) {
				val entry = rit.next()
				val key = entry.key
				val x = unpackX(key)
				val z = unpackZ(key)
				if ((x shr 4) != cx || (z shr 4) != cz) continue
				val r = entry.value
				clearAbove(x, z, r.top, r.settleTop)
				rit.remove()
			}
		}
		if (changed) {
			chunk.markUnsaved()
		}
	}

	/**
	 * One tick of a wave. The crest only moves on once every column of the current ring has been
	 * written; when the per-tick write budget runs out the crest holds and the next tick finishes the
	 * ring (Claude M17). So the real water is never behind where the wave is said to be, and the client draws
	 * the wall at exactly this crest. Returns true once the crest is done and every column has receded.
	 */
	private fun tickWave(level: ServerLevel, wave: WaveState): Boolean {
		wave.writes = 0
		if (!wave.crestDone) {
			if (!wave.holding && wave.ticks > BlastConstants.TSUNAMI_DELAY_TICKS) {
				wave.crest += wave.speedPerTick
			}
			val endRadius = wave.startRadius + wave.travelDist + wave.thickness * 0.75
			if (wave.crest > endRadius) {
				wave.crestDone = true
				releaseAll(level, wave)
			} else {
				advanceRing(level, wave, endRadius)
			}
		}
		processReceding(level, wave)
		return wave.crestDone && wave.activeTopY.isEmpty() && wave.receding.isEmpty()
	}

	private fun advanceRing(level: ServerLevel, wave: WaveState, endRadius: Double) {
		val crestRadius = wave.crest
		val frontRadius = crestRadius + wave.thickness * 0.35
		val backRadius = crestRadius - wave.thickness * 0.72
		val progress = ((crestRadius - wave.startRadius) / wave.travelDist).coerceIn(0.0, 1.0)

		val startingRing = wave.resumeIndex == 0
		if (startingRing) {
			releaseBehind(level, wave, backRadius - 1.5)
		}

		val innerR = max(wave.startRadius - 1.0, backRadius - 1.5)
		val outerR = min(endRadius, frontRadius + 1.5)
		if (outerR <= innerR) {
			wave.resumeIndex = 0
			wave.holding = false
			return
		}

		val pos = BlockPos.MutableBlockPos()
		val columns = BlastMath.ringColumns(wave.center, innerR, outerR)
		val sectors = wave.sectorEnergies.size
		val landCrestCount = wave.landCrestCount
		val totalCrestCount = wave.totalCrestCount
		val barrierHit = wave.barrierHit
		if (startingRing) {
			landCrestCount.fill(0)
			totalCrestCount.fill(0)
			barrierHit.fill(false)
		}
		var sprayCount = 0
		var spraySampleX = Double.NaN
		var spraySampleY = wave.seaLevel.toDouble()
		var spraySampleZ = Double.NaN

		var i = wave.resumeIndex.coerceIn(0, columns.size)
		var cutShort = false
		while (i < columns.size) {
			if (wave.writes >= WAVE_WRITES_PER_TICK) {
				cutShort = true
				break
			}
			val col = columns[i]
			i++
			val x = col.x
			val z = col.z
			val dx = (x + 0.5) - wave.center[0]
			val dz = (z + 0.5) - wave.center[2]
			val sector = TsunamiMath.sectorIndex(dx, dz, sectors)
			val energy = wave.sectorEnergies[sector]
			val key = packXZ(x, z)
			if (energy <= 0.05) {
				releaseColumn(wave, key)
				continue
			}

			val dist = hypot(dx, dz)
			if (dist < wave.sectorWaterStartR[sector] - 1.0) {
				releaseColumn(wave, key)
				continue
			}

			val theta = atan2(dz, dx)
			// Same wobble as the shader wall (shockwave.fsh), so the drawn crest lies on this one.
			val localCrest = crestRadius - TsunamiMath.crestWobble(theta, wave.blastSeed)
			val profile = TsunamiMath.waveProfile(dist - localCrest, wave.thickness)

			if (profile <= 0.0) {
				releaseColumn(wave, key)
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
				releaseColumn(wave, key)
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
					barrierHit[sector] = true
				}
				releaseColumn(wave, key)
				continue
			}

			var targetTop = max(effectiveTerrain.baseY, desiredTop)
			if (effectiveTerrain.waterDepth == 0) {
				val prevPeak = wave.peakWave[key] ?: 0.0
				if (waveH > prevPeak) wave.peakWave[key] = waveH
				if (dist < localCrest) {
					// Behind the crest a land column does not dry out with the falling profile: the water
					// stands at a run-up sheet, an ABSOLUTE level (sea + half the highest wave seen here), so
					// neighbouring columns share one smooth surface instead of each keeping its own depth
					// (which left a field of water pillars). It is handed to the receding path once the wave
					// has left it (review Claude M17: the trailing slope used to drain it instantly).
					val current = wave.activeTopY[key]
					val sheet = wave.seaLevel + max(1, floor(max(prevPeak, waveH) * 0.5).toInt())
					if (current != null && targetTop < current && sheet > effectiveTerrain.baseY) {
						targetTop = max(targetTop, min(current, sheet))
					}
				}
			}
			updateWaterColumn(level, wave, key, x, z, effectiveTerrain.baseY, targetTop, effectiveTerrain.waterDepth == 0, pos)

			if (effectiveTerrain.waterDepth == 0 && targetTop > effectiveTerrain.baseY) {
				if (WorldOps.debugOn) wave.everWet.add(key)
				val depthHere = (targetTop - effectiveTerrain.baseY).toDouble()
				val prev = wave.maxInundation[key] ?: 0.0
				if (depthHere > prev) wave.maxInundation[key] = depthHere
			}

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

		if (cutShort) {
			wave.resumeIndex = i
			wave.holding = true
		} else {
			wave.resumeIndex = 0
			wave.holding = false
			// The ring is complete: the crest really moved one step, so the run-up losses apply once.
			val landKeep = TsunamiMath.landDecayPerTick(wave.speedPerTick)
			val barrierKeep = TsunamiMath.barrierDecayPerTick(wave.speedPerTick)
			for (s in 0 until sectors) {
				var e = wave.sectorEnergies[s]
				if (totalCrestCount[s] > 0 && landCrestCount[s] * 2 >= totalCrestCount[s]) e *= landKeep
				if (barrierHit[s]) e *= barrierKeep
				wave.sectorEnergies[s] = if (e < 0.08) 0.0 else e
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
	}

	private fun inspectOrGetTerrain(
		level: ServerLevel,
		wave: WaveState,
		key: Long,
		x: Int,
		z: Int,
		pos: BlockPos.MutableBlockPos,
	): ColumnTerrain? {
		val chunk = level.chunkSource.getChunkNow(x shr 4, z shr 4) ?: return null
		wave.terrainCache[key]?.let { return it }
		// Claude M17: MOTION_BLOCKING_NO_LEAVES, not WORLD_SURFACE: the water stands on the ground (under the
		// canopy, over grass tufts and flowers it washes away), not on top of leaves.
		val topY = chunk.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x and 15, z and 15)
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
		val barrierY = if (initialTop > topCheckY) initialTop else topSolidY
		// Claude M17: the floor is the real top solid block. Recording max(topSolid, sea - 2) left an air pocket
		// under a washed-out beach that was never filled: a dry pit at sea level next to the ocean.
		val newBaseY = topSolidY
		val updated = ColumnTerrain(baseY = newBaseY, waterDepth = 0, barrierTopY = barrierY)
		wave.terrainCache[key] = updated
		return updated
	}

	/** Air, water, or a plant/snow layer the wave simply washes over. */
	private fun floodable(state: BlockState): Boolean =
		state.isAir || state.fluidState.`is`(FluidTags.WATER) ||
			(state.canBeReplaced() && state.fluidState.isEmpty && !state.hasBlockEntity())

	private fun setWave(level: ServerLevel, wave: WaveState, x: Int, y: Int, z: Int, state: BlockState) {
		if (WorldOps.setWaveBlock(level, x, y, z, state)) wave.writes++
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
		// A column the wave hits again while it was receding picks up from its receding water level.
		val receding = wave.receding.remove(key)
		val currentTop = wave.activeTopY[key] ?: receding?.top ?: baseY
		val clampedTarget = max(baseY, targetTop)
		if (clampedTarget == currentTop) {
			if (clampedTarget > baseY) wave.activeTopY[key] = clampedTarget
			return
		}

		if (clampedTarget > currentTop) {
			// Antigravity M16: over the sea the moving wave is placed as falling water (LEVEL 8), which renders
			// as smooth full blocks. On land it stays source water: that water is what floods and settles, and
			// falling water there drained away whenever a neighbour update ticked it (measured: two thirds of
			// the standing flood 2-4 blocks above sea was lost).
			val water = if (isLand) Blocks.WATER.defaultBlockState() else WAVE_WATER
			// Claude M17: land fills from its real floor up (a washed-out beach pit fills too, instead of
			// staying a dry hole below the water line).
			val startY = currentTop + 1
			for (y in startY..clampedTarget) {
				pos.set(x, y, z)
				val state = WorldOps.blockState(level, x, y, z) ?: continue
				if (floodable(state)) {
					setWave(level, wave, x, y, z, water)
				}
			}
		} else {
			val air = Blocks.AIR.defaultBlockState()
			for (y in currentTop downTo (clampedTarget + 1)) {
				if (y <= baseY) break
				val state = WorldOps.blockState(level, x, y, z) ?: continue
				if (state.fluidState.`is`(FluidTags.WATER)) {
					setWave(level, wave, x, y, z, air)
				}
			}
		}

		if (clampedTarget > baseY) {
			wave.activeTopY[key] = clampedTarget
		} else {
			wave.activeTopY.remove(key)
		}
	}

	/**
	 * The crest has left this column: instead of deleting its water at once (the old drainBehind, which
	 * is why nothing ever stayed flooded), the column holds its water for a moment and then recedes one
	 * block at a time down to what it settles to (TsunamiMath.Settle): basins and lowlands keep standing
	 * water, higher ground drains back as flowing water. Sea columns fall back to sea level quickly.
	 */
	private fun releaseColumn(wave: WaveState, key: Long) {
		val top = wave.activeTopY.remove(key) ?: return
		val terrain = wave.terrainCache[key]
		val baseY = terrain?.baseY ?: wave.seaLevel
		val land = terrain != null && terrain.waterDepth == 0
		if (!land) {
			wave.receding[key] = Recede(
				top = top,
				settleTop = baseY,
				settle = TsunamiMath.Settle.DRY,
				nextTick = wave.ticks + SEA_HOLD_TICKS,
				interval = 1,
				land = false,
			)
			return
		}
		val inundation = wave.maxInundation.remove(key) ?: 0.0
		// Timing from the wave height (smooth in space), not from this column's own depth: neighbours
		// recede together and the flood surface stays level.
		val peak = wave.peakWave.remove(key) ?: inundation
		val settle = TsunamiMath.settleOf(baseY, wave.seaLevel, inundation, wave.floodEnabled)
		if (WorldOps.debugOn) {
			val band = when (baseY - wave.seaLevel) { in Int.MIN_VALUE..1 -> 0; in 2..4 -> 1; else -> 2 }
			wave.settleStats[band * 4 + settle.ordinal]++
		}
		wave.receding[key] = Recede(
			top = top,
			settleTop = TsunamiMath.settleTop(settle, baseY, wave.seaLevel),
			settle = settle,
			nextTick = wave.ticks + TsunamiMath.recedeHoldTicks(peak),
			interval = TsunamiMath.recedeIntervalTicks(peak),
			land = true,
		)
	}

	private fun releaseBehind(level: ServerLevel, wave: WaveState, cutoffR: Double) {
		if (wave.activeTopY.isEmpty() || cutoffR <= 0.0) return
		val cutoffSq = cutoffR * cutoffR
		val behind = ArrayList<Long>()
		for (key in wave.activeTopY.keys) {
			val dx = (unpackX(key) + 0.5) - wave.center[0]
			val dz = (unpackZ(key) + 0.5) - wave.center[2]
			if (dx * dx + dz * dz < cutoffSq) behind.add(key)
		}
		for (k in behind) releaseColumn(wave, k)
	}

	private fun releaseAll(level: ServerLevel, wave: WaveState) {
		if (wave.activeTopY.isEmpty()) return
		for (k in ArrayList(wave.activeTopY.keys)) releaseColumn(wave, k)
	}

	/** Lowers every receding column whose time has come, within the per-tick write budget. */
	private fun processReceding(level: ServerLevel, wave: WaveState) {
		if (wave.receding.isEmpty()) return
		val budgetEnd = wave.writes + RECEDE_WRITES_PER_TICK
		val air = Blocks.AIR.defaultBlockState()
		val it = wave.receding.entries.iterator()
		while (it.hasNext()) {
			if (wave.writes >= budgetEnd) break
			val entry = it.next()
			val r = entry.value
			if (r.nextTick > wave.ticks) continue
			val key = entry.key
			val x = unpackX(key)
			val z = unpackZ(key)
			val step = if (r.land) 1 else 2
			val newTop = max(r.settleTop, r.top - step)
			for (y in r.top downTo newTop + 1) {
				val state = WorldOps.blockState(level, x, y, z) ?: continue
				if (state.fluidState.`is`(FluidTags.WATER)) {
					setWave(level, wave, x, y, z, air)
				}
			}
			r.top = newTop
			r.nextTick = wave.ticks + r.interval
			if (r.top <= r.settleTop) {
				settleColumn(level, wave, key, x, z, r)
				it.remove()
			}
		}
	}

	/**
	 * Hands what is left of a receded land column to vanilla water: standing flood water gets a fluid
	 * tick (the wave's blocks were placed silently and never flow), runoff becomes a flowing block that
	 * runs back downhill and dries up on its own.
	 */
	private fun settleColumn(level: ServerLevel, wave: WaveState, key: Long, x: Int, z: Int, r: Recede) {
		if (!r.land) return
		val baseY = wave.terrainCache[key]?.baseY ?: return
		val pos = BlockPos.MutableBlockPos()
		when (r.settle) {
			TsunamiMath.Settle.BASIN, TsunamiMath.Settle.FLOODED -> {
				val water = Blocks.WATER.defaultBlockState()
				for (y in (baseY + 1)..r.settleTop) {
					val state = WorldOps.blockState(level, x, y, z) ?: continue
					// Also turns the wave's falling-water blocks into sources: this water stays.
					if (!state.fluidState.isSource && floodable(state)) {
						setWave(level, wave, x, y, z, water)
					}
				}
				pos.set(x, r.settleTop, z)
				val top = WorldOps.blockState(level, x, r.settleTop, z)
				if (top != null && top.fluidState.`is`(FluidTags.WATER)) {
					level.scheduleTick(pos.immutable(), Fluids.WATER, Fluids.WATER.getTickDelay(level))
				}
			}
			TsunamiMath.Settle.RUNOFF -> {
				val y = baseY + 1
				val state = WorldOps.blockState(level, x, y, z) ?: return
				if (state.isAir) {
					val runoff = Blocks.WATER.defaultBlockState().setValue(LiquidBlock.LEVEL, 3)
					if (WorldOps.setBlockLoadSafe(level, x, y, z, runoff)) wave.writes++
				}
			}
			TsunamiMath.Settle.DRY -> {}
		}
	}

	/**
	 * Takes the raised water down at once. A merge restart ([toSettle] false) drains to the floor; level
	 * unload / server stop keep what the column would have settled to (a scoured beach stays a lagoon).
	 */
	private fun drainActive(level: ServerLevel, wave: WaveState, toSettle: Boolean) {
		if (wave.activeTopY.isEmpty()) return
		val air = Blocks.AIR.defaultBlockState()
		for ((key, topY) in wave.activeTopY) {
			val x = unpackX(key)
			val z = unpackZ(key)
			val keepTo = if (toSettle) settledTopOf(wave, key) else wave.terrainCache[key]?.baseY ?: wave.seaLevel
			for (y in topY downTo keepTo + 1) {
				val state = WorldOps.blockState(level, x, y, z) ?: continue
				if (state.fluidState.`is`(FluidTags.WATER)) WorldOps.setWaveBlock(level, x, y, z, air)
			}
		}
		wave.activeTopY.clear()
	}

	/** Water top a column would settle to if released now (sea columns: their own surface). */
	private fun settledTopOf(wave: WaveState, key: Long): Int {
		val terrain = wave.terrainCache[key] ?: return wave.seaLevel
		if (terrain.waterDepth != 0) return terrain.baseY
		val settle = TsunamiMath.settleOf(terrain.baseY, wave.seaLevel, wave.maxInundation[key] ?: 0.0, wave.floodEnabled)
		return TsunamiMath.settleTop(settle, terrain.baseY, wave.seaLevel)
	}

	/** Level unload / server stop: receding columns jump straight to their settled water. */
	private fun settleAllNow(level: ServerLevel, wave: WaveState) {
		if (wave.receding.isEmpty()) return
		val air = Blocks.AIR.defaultBlockState()
		for ((key, r) in wave.receding) {
			val x = unpackX(key)
			val z = unpackZ(key)
			for (y in r.top downTo r.settleTop + 1) {
				val state = WorldOps.blockState(level, x, y, z) ?: continue
				if (state.fluidState.`is`(FluidTags.WATER)) WorldOps.setWaveBlock(level, x, y, z, air)
			}
			r.top = r.settleTop
			settleColumn(level, wave, key, x, z, r)
		}
		wave.receding.clear()
	}

	/** Debug only: how much water the wave left standing on the land columns it touched. */
	private fun floodCensus(level: ServerLevel, wave: WaveState): String {
		var landCols = 0
		var wetCols = 0
		var waterBlocks = 0
		var sources = 0
		var farthest = 0.0
		// by floor height above sea: [0..1], [2..4], [5..]: land columns, wet columns, source blocks
		val bandLand = IntArray(3)
		val bandWet = IntArray(3)
		val bandSrc = IntArray(3)
		val bandEver = IntArray(3)
		for ((key, terrain) in wave.terrainCache) {
			if (terrain.waterDepth != 0) continue
			landCols++
			val x = unpackX(key)
			val z = unpackZ(key)
			var wet = 0
			val band = when (terrain.baseY - wave.seaLevel) { in Int.MIN_VALUE..1 -> 0; in 2..4 -> 1; else -> 2 }
			bandLand[band]++
			if (key in wave.everWet) bandEver[band]++
			val srcBefore = sources
			for (y in (terrain.baseY + 1)..(wave.seaLevel + wave.maxHeight)) {
				val st = WorldOps.blockState(level, x, y, z) ?: break
				if (st.fluidState.`is`(FluidTags.WATER)) {
					wet++
					if (st.fluidState.isSource) sources++
				}
			}
			bandSrc[band] += sources - srcBefore
			if (wet > 0) {
				bandWet[band]++
				wetCols++
				waterBlocks += wet
				val d = hypot(x + 0.5 - wave.center[0], z + 0.5 - wave.center[2])
				if (d > farthest) farthest = d
			}
		}
		val bands = (0 until 3).joinToString(" ") { b ->
			listOf("h0-1", "h2-4", "h5+")[b] + "=" + bandWet[b] + "/" + bandLand[b] + "wet," + bandSrc[b] + "src,everWet=" + bandEver[b]
		}
		val settles = (0 until 3).joinToString(" ") { b ->
			listOf("h0-1", "h2-4", "h5+")[b] + ":" + TsunamiMath.Settle.entries.joinToString(",") { s ->
				s.name.take(3) + "=" + wave.settleStats[b * 4 + s.ordinal]
			}
		}
		return "landCols=$landCols wetCols=$wetCols waterBlocks=$waterBlocks sources=$sources farthestWet=%.1f %s settle[%s]".format(farthest, bands, settles)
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
