package dev.realistictnt.core

import org.junit.jupiter.api.Test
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
	fun seedSectorEnergiesDiffusesAndSuppressesInlandBack() {
		val weights = DoubleArray(72)
		for (i in 10..20) weights[i] = 5.0
		val energies = TsunamiMath.seedSectorEnergies(weights)
		assertTrue(energies[15] > 0.9)
		assertTrue(energies[21] > 0.0)
		assertEquals(0.0, energies[50])
	}

	@Test
	fun localWaveHeightAndWashAwayFollowMaterialRules() {
		val shallow = TsunamiMath.shoalingFactor(2)
		val deep = TsunamiMath.shoalingFactor(8)
		assertTrue(shallow > deep)

		val lowWave = TsunamiMath.localWaveHeight(10.0, 0.3, 1.0, 0.3, 1.0)
		val midWave = TsunamiMath.localWaveHeight(10.0, 0.8, 1.0, 0.4, shallow)
		val highWave = TsunamiMath.localWaveHeight(16.0, 0.9, 1.0, 0.4, 1.25)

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
}
