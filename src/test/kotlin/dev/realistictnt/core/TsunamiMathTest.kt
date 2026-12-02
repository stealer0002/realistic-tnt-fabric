package dev.realistictnt.core

import org.junit.jupiter.api.Test
import kotlin.math.PI
import kotlin.math.floor
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TsunamiMathTest {
	@Test
	fun peakHeightScalesWithYieldAndRespectsMaxHeight() {
		assertEquals(0.0, TsunamiMath.peakHeight(0.0f))
		val h10 = TsunamiMath.peakHeight(10.0f)
		val h100 = TsunamiMath.peakHeight(100.0f)
		val h1000 = TsunamiMath.peakHeight(1000.0f, maxHeight = 18)
		assertTrue(h10 >= 2.0 && h10 < h100)
		assertTrue(h100 > 8.0 && h100 < 18.0)
		assertEquals(18.0, h1000)
		assertEquals(10.0, TsunamiMath.peakHeight(1000.0f, maxHeight = 10))
	}

	@Test
	fun speedAndTravelScaleMonotonically() {
		assertTrue(TsunamiMath.waveSpeed(100.0f) > TsunamiMath.waveSpeed(10.0f))
		assertTrue(TsunamiMath.waveSpeed(1000.0f) <= 42.0)
		assertTrue(TsunamiMath.travelDistance(100.0f) > TsunamiMath.travelDistance(10.0f))
		assertTrue(TsunamiMath.travelDistance(10000.0f) <= BlastConstants.TSUNAMI_MAX_TRAVEL)
	}

	@Test
	fun runUpLossesDependOnDistanceNotOnSpeed() {
		// Same energy left after the crest has run 21 blocks inland, whatever its speed.
		val slow = TsunamiMath.landDecayPerTick(0.7).let { k -> Math.pow(k, 21.0 / 0.7) }
		val fast = TsunamiMath.landDecayPerTick(2.1).let { k -> Math.pow(k, 21.0 / 2.1) }
		assertEquals(slow, fast, 1e-9)
		// The old per-tick factor at the old typical step (2.1 blocks/tick).
		assertEquals(0.945, TsunamiMath.landDecayPerTick(2.1), 0.002)
		assertEquals(0.94, TsunamiMath.barrierDecayPerTick(2.1), 0.002)
	}

	@Test
	fun floodedLandSettlesByElevation() {
		val sea = 62
		assertEquals(TsunamiMath.Settle.BASIN, TsunamiMath.settleOf(59, sea, 4.0, true))
		assertEquals(TsunamiMath.Settle.FLOODED, TsunamiMath.settleOf(62, sea, 3.0, true))
		assertEquals(TsunamiMath.Settle.FLOODED, TsunamiMath.settleOf(63, sea, 3.0, true))
		assertEquals(TsunamiMath.Settle.FLOODED, TsunamiMath.settleOf(64, sea, 3.0, true))
		assertEquals(TsunamiMath.Settle.RUNOFF, TsunamiMath.settleOf(64, sea, 1.5, true))
		assertEquals(TsunamiMath.Settle.RUNOFF, TsunamiMath.settleOf(66, sea, 3.0, true))
		assertEquals(TsunamiMath.Settle.DRY, TsunamiMath.settleOf(62, sea, 0.5, true))
		assertEquals(TsunamiMath.Settle.DRY, TsunamiMath.settleOf(59, sea, 4.0, false))
		assertEquals(sea, TsunamiMath.settleTop(TsunamiMath.Settle.BASIN, 59, sea))
		assertEquals(64, TsunamiMath.settleTop(TsunamiMath.Settle.FLOODED, 63, sea))
		assertEquals(66, TsunamiMath.settleTop(TsunamiMath.Settle.RUNOFF, 66, sea))
		// Deeper water holds longer and drains slower.
		assertTrue(TsunamiMath.recedeHoldTicks(10.0) > TsunamiMath.recedeHoldTicks(1.0))
		assertTrue(TsunamiMath.recedeIntervalTicks(12.0) > TsunamiMath.recedeIntervalTicks(1.0))
	}

	@Test
	fun crestWobbleIsSmallAndSeeded() {
		for (deg in 0 until 360 step 7) {
			val w = TsunamiMath.crestWobble(Math.toRadians(deg.toDouble()), 0.37f)
			assertTrue(kotlin.math.abs(w) <= 1.45 + 1e-9)
		}
		assertTrue(TsunamiMath.crestWobble(1.0, 0.1f) != TsunamiMath.crestWobble(1.0, 0.6f))
	}

	@Test
	fun waveProfileIsAsymmetricSteepFrontAndZeroOutside() {
		val thickness = 10.0
		assertEquals(1.0, TsunamiMath.waveProfile(0.0, thickness), 1e-6)
		val front = TsunamiMath.waveProfile(2.0, thickness)
		val back = TsunamiMath.waveProfile(-2.0, thickness)
		assertTrue(front in 0.0..1.0)
		assertTrue(back in 0.0..1.0)
		assertTrue(back > front)
		assertEquals(0.0, TsunamiMath.waveProfile(4.0, thickness))
		assertEquals(0.0, TsunamiMath.waveProfile(-8.0, thickness))
	}

	@Test
	fun sectorIndexCoversAllSectors() {
		val sectors = 72
		val seen = mutableSetOf<Int>()
		for (deg in 0 until 360 step 5) {
			val rad = Math.toRadians(deg + 2.5)
			val idx = TsunamiMath.sectorIndex(kotlin.math.cos(rad), kotlin.math.sin(rad), sectors)
			assertTrue(idx in 0 until sectors)
			seen.add(idx)
		}
		assertEquals(sectors, seen.size)
	}

	@Test
	fun seedSectorEnergiesScalesProportionallyWithMaxWeightAndSuppressesRiverNarrowFetch() {
		val oceanWeights = DoubleArray(72)
		for (i in 10..20) oceanWeights[i] = 6.0
		val oceanEnergies = TsunamiMath.seedSectorEnergies(oceanWeights, maxSectorWeight = 6.0)
		assertTrue(oceanEnergies[15] > 0.95)
		assertTrue(oceanEnergies[21] > 0.0)
		assertEquals(0.0, oceanEnergies[50])

		val riverWeights = DoubleArray(72)
		riverWeights[15] = 1.5
		riverWeights[16] = 1.5
		val riverEnergies = TsunamiMath.seedSectorEnergies(riverWeights, maxSectorWeight = 6.0)
		assertTrue(riverEnergies[15] > 0.0 && riverEnergies[15] < 0.25)
	}

	@Test
	fun depthHeightCapSuppressesShallowRiversAndAllowsFullOceanHeight() {
		assertEquals(1.5, TsunamiMath.depthHeightCap(1.0), 1e-6)
		val riverCap = TsunamiMath.depthHeightCap(3.0, maxHeight = 18)
		val oceanCap = TsunamiMath.depthHeightCap(6.0, maxHeight = 18)
		assertTrue(riverCap in 3.5..4.5)
		assertEquals(18.0, oceanCap, 1e-6)
	}

	@Test
	fun localWaveHeightAndWashAwayFollowMaterialRulesAndHeightCap() {
		val shallow = TsunamiMath.shoalingFactor(2)
		val deep = TsunamiMath.shoalingFactor(6)
		assertTrue(shallow > deep)
		assertTrue(shallow <= 1.15)

		val lowWave = TsunamiMath.localWaveHeight(10.0, 0.3, 1.0, 0.3, 1.0)
		val midWave = TsunamiMath.localWaveHeight(10.0, 0.8, 1.0, 0.4, shallow)
		val highWave = TsunamiMath.localWaveHeight(16.0, 0.9, 1.0, 0.4, TsunamiMath.shoalingFactor(0))
		val cappedRiver = TsunamiMath.localWaveHeight(16.0, 1.0, 1.0, 0.4, 1.12, maxHeight = 18, heightCap = 4.1)

		assertTrue(cappedRiver <= 4.1)
		assertTrue(TsunamiMath.canWashAway(Cover.breaks(BlastConstants.FRAGILE), lowWave))
		assertFalse(TsunamiMath.canWashAway(Cover.breaks(BlastConstants.WOOD), lowWave))
		assertTrue(TsunamiMath.canWashAway(Cover.breaks(BlastConstants.WOOD), midWave))
		assertFalse(TsunamiMath.canWashAway(Cover.breaks(BlastConstants.SOIL), midWave))
		assertTrue(TsunamiMath.canWashAway(Cover.breaks(BlastConstants.SOIL), highWave))
		assertFalse(TsunamiMath.canWashAway(Cover.breaks(BlastConstants.MASONRY), 18.0))
		assertFalse(TsunamiMath.canWashAway(Cover.HARD, 18.0))
		assertFalse(TsunamiMath.canWashAway(Cover.AIR, 18.0))
		assertFalse(TsunamiMath.canWashAway(Cover.FLUID, 18.0))
	}

	@Test
	fun shouldLeaveFloodPoolFormsClusteredPoolsAtCoastalElevationsOnly() {
		assertFalse(TsunamiMath.shouldLeaveFloodPool(100, 100, 63, 63, 1.5, 12345uL))
		assertFalse(TsunamiMath.shouldLeaveFloodPool(100, 100, 70, 63, 8.0, 12345uL))
		assertFalse(TsunamiMath.shouldLeaveFloodPool(100, 100, 61, 63, 8.0, 12345uL))

		var pooled = 0
		var dry = 0
		for (x in 0 until 24) {
			for (z in 0 until 24) {
				if (TsunamiMath.shouldLeaveFloodPool(x, z, 64, 63, 6.0, 12345uL)) pooled++ else dry++
			}
		}
		assertTrue(pooled > 0 && dry > 0)
	}

	@Test
	fun packVisualSectors16DownsamplesOceanVsRiverAndPreservesStartR() {
		val n = 72
		val energies = DoubleArray(n)
		val caps = DoubleArray(n) { 18.0 }
		val startR = DoubleArray(n) { 5.0 }
		// Ocean arc in sectors 0..8, shallow river arc in sectors 36..40
		for (s in 0..8) {
			energies[s] = 1.0
			caps[s] = 18.0
			startR[s] = 6.0
		}
		for (s in 36..40) {
			energies[s] = 0.4
			caps[s] = 4.0
			startR[s] = 19.0
		}
		val (scales, minStart) = TsunamiMath.packVisualSectors16(energies, caps, peakHeight = 12.0, sectorWaterStartR = startR)
		assertEquals(16, scales.size)
		assertEquals(16, minStart.size)
		assertTrue(scales[0] > 0.95f)
		assertTrue(scales[8] > 0.05f && scales[8] < 0.25f)
		assertEquals(6.0f, minStart[0], 1e-4f)
		assertEquals(19.0f, minStart[8], 1e-4f)
	}

	@Test
	fun sampleVisual16InterpolatesAndWrapsCleanly() {
		val bins = FloatArray(16) { it.toFloat() }
		for (i in 0 until 16) {
			val thetaCenter = ((i + 0.5) / 16.0) * 2.0 * PI - PI
			assertEquals(i.toDouble(), TsunamiMath.sampleVisual16(bins, thetaCenter), 1e-6)
			assertEquals(
				TsunamiMath.sampleVisual16(bins, thetaCenter),
				TsunamiMath.sampleVisual16(bins, thetaCenter + 2.0 * PI),
				1e-6,
			)
			assertEquals(
				TsunamiMath.sampleVisual16(bins, thetaCenter),
				TsunamiMath.sampleVisual16(bins, thetaCenter - 2.0 * PI),
				1e-6,
			)
		}
		// Boundary at theta = -PI sits halfway between bin 15 (15.0) and bin 0 (0.0).
		assertEquals(7.5, TsunamiMath.sampleVisual16(bins, -PI), 1e-6)
		assertEquals(7.5, TsunamiMath.sampleVisual16(bins, PI), 1e-6)
		// Halfway between bin 2 (2.0) and bin 3 (3.0).
		val thetaBetween2And3 = (3.0 / 16.0) * 2.0 * PI - PI
		assertEquals(2.5, TsunamiMath.sampleVisual16(bins, thetaBetween2And3), 1e-6)
	}

	@Test
	fun coreSeaWaterRemainsStrictlyInsideShaderWaveAcrossYieldsAndOffsets() {
		val yields = listOf(10f, 25f, 50f, 100f, 300f, 1000f, 3000f, 10000f)
		val dOffs = listOf(-1.1, -0.5, 0.0, 0.5, 1.1)
		val scales = listOf(0.5, 1.0)
		for (yieldTnt in yields) {
			for (maxH in 6..18) {
				val peakH = TsunamiMath.peakHeight(yieldTnt, maxH)
				val thick = TsunamiMath.waveThickness(peakH)
				val frontW = thick * 0.36 + 1.0
				val backW = thick * 0.72 + 1.0
				for (secScale in scales) {
					val progress = 0.5
					val localPeak = peakH * secScale
					var off = -backW
					while (off <= frontW + 1e-9) {
						val coreProf = TsunamiMath.coreWaterProfile(off, thick)
						val coreH = TsunamiMath.coreSeaWaterHeight(localPeak, coreProf, maxH)
						if (coreH >= 1.0) {
							val voxelTop = floor(coreH) + 0.11
							for (dOff in dOffs) {
								val shaderMin = TsunamiMath.shaderWaveHeight(
									peakHeight = peakH,
									secScale = secScale,
									startMask = 1.0,
									progress = progress,
									offsetFromCrest = off + dOff,
									thickness = thick,
								) - 0.14
								assertTrue(
									voxelTop < shaderMin,
									"Voxel water top $voxelTop >= shader min $shaderMin at yield=$yieldTnt maxH=$maxH secScale=$secScale off=$off dOff=$dOff",
								)
							}
						}
						off += 0.2
					}
				}
			}
		}
	}

	@Test
	fun packVisualSectors16DoesNotPullOceanStartRTowardZeroAtShoreline() {
		val n = 72
		val energies = DoubleArray(n)
		val caps = DoubleArray(n) { 18.0 }
		val startR = DoubleArray(n) { Double.POSITIVE_INFINITY }

		// Bin 0 (sectors 0..4): ocean sectors 0..2 at startR=14.0, shoreline dry sectors 3..4 at startR=0.0, e=0.0.
		for (s in 0..2) {
			energies[s] = 1.0
			startR[s] = 14.0
		}
		startR[3] = 0.0
		startR[4] = 0.0
		// Bin 1 (sectors 5..8): all ocean at startR=16.0.
		for (s in 5..8) {
			energies[s] = 1.0
			startR[s] = 16.0
		}
		// Remaining bins 2..15 have e=0.0 and non-finite startR.

		val (_, packedStart) = TsunamiMath.packVisualSectors16(energies, caps, peakHeight = 14.0, sectorWaterStartR = startR)
		assertEquals(14.0f, packedStart[0], 1e-4f)
		assertEquals(16.0f, packedStart[1], 1e-4f)
		// Inactive dry bins inherit nearest active bin rather than dropping to 0.0.
		for (b in 2 until 16) {
			assertTrue(packedStart[b] >= 14.0f, "Expected bin $b to inherit active startR, got ${packedStart[b]}")
		}
		// Sampling near the shoreline boundary between bin 0 and bin 15 must not be dragged toward 0.
		val thetaShore = (0.25 / 16.0) * 2.0 * PI - PI
		assertTrue(TsunamiMath.sampleVisual16(packedStart, thetaShore) >= 14.0 - 1e-4)

		// When all 16 bins have non-finite startR, fallback is 0.0f.
		val (_, emptyStart) = TsunamiMath.packVisualSectors16(
			DoubleArray(n),
			caps,
			peakHeight = 14.0,
			sectorWaterStartR = DoubleArray(n) { Double.POSITIVE_INFINITY },
		)
		for (b in 0 until 16) {
			assertEquals(0.0f, emptyStart[b], 1e-6f)
		}
	}
}
