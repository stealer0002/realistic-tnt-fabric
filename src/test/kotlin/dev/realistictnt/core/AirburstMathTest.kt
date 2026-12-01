package dev.realistictnt.core

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AirburstMathTest {
	@Test
	fun airburstPointIsThreeBlocksAboveTheHit() {
		assertEquals(67.0, BlastMath.airburstPointY(64.0))
	}

	@Test
	fun blockedOrFluidResultPositionsAreRejected() {
		assertTrue(BlastMath.isClearAirburstPoint(isAir = true, fluidEmpty = true))
		assertFalse(BlastMath.isClearAirburstPoint(isAir = false, fluidEmpty = true))
		assertFalse(BlastMath.isClearAirburstPoint(isAir = true, fluidEmpty = false))
	}

	@Test
	fun onlyTheSameBlastModeCanMerge() {
		assertTrue(BlastMath.sameAirburstMode(existing = false, incoming = false))
		assertTrue(BlastMath.sameAirburstMode(existing = true, incoming = true))
		assertFalse(BlastMath.sameAirburstMode(existing = false, incoming = true))
		assertFalse(BlastMath.sameAirburstMode(existing = true, incoming = false))
	}

	@Test
	fun airburstKeepsTheTopTwoTerrainLayersAtAnyColumnHeight() {
		assertEquals(62, BlastMath.airburstSurfaceFloor(minBuildY = -64, surfaceHeight = 64))
		assertEquals(-62, BlastMath.airburstSurfaceFloor(minBuildY = -64, surfaceHeight = -60))
		assertEquals(-64, BlastMath.airburstSurfaceFloor(minBuildY = -64, surfaceHeight = -66))
		assertTrue(BlastMath.keepsAirburstSurfaceBlock(blockY = 63, surfaceHeight = 64))
		assertTrue(BlastMath.keepsAirburstSurfaceBlock(blockY = 62, surfaceHeight = 64))
		assertFalse(BlastMath.keepsAirburstSurfaceBlock(blockY = 61, surfaceHeight = 64))

		assertTrue(BlastMath.keepsAirburstSurfaceBlock(blockY = 119, surfaceHeight = 120))
		assertTrue(BlastMath.keepsAirburstSurfaceBlock(blockY = 118, surfaceHeight = 120))
		assertFalse(BlastMath.keepsAirburstSurfaceBlock(blockY = 117, surfaceHeight = 120))
		assertFalse(BlastMath.keepsAirburstSurfaceBlock(blockY = 0, surfaceHeight = null))
	}
}
