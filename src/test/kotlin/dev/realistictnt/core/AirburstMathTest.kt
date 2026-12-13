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
		// ChunkAccess.getHeight returns the Y of the top occupied block (getFirstAvailable - 1).
		assertEquals(62, BlastMath.airburstSurfaceFloor(minBuildY = -64, topY = 63))
		assertEquals(-62, BlastMath.airburstSurfaceFloor(minBuildY = -64, topY = -61))
		assertEquals(-64, BlastMath.airburstSurfaceFloor(minBuildY = -64, topY = -66))
		assertTrue(BlastMath.keepsAirburstSurfaceBlock(blockY = 63, topY = 63))
		assertTrue(BlastMath.keepsAirburstSurfaceBlock(blockY = 62, topY = 63))
		assertFalse(BlastMath.keepsAirburstSurfaceBlock(blockY = 61, topY = 63))

		assertTrue(BlastMath.keepsAirburstSurfaceBlock(blockY = -61, topY = -61))
		assertTrue(BlastMath.keepsAirburstSurfaceBlock(blockY = -62, topY = -61))
		assertFalse(BlastMath.keepsAirburstSurfaceBlock(blockY = -63, topY = -61))

		assertTrue(BlastMath.keepsAirburstSurfaceBlock(blockY = 119, topY = 119))
		assertTrue(BlastMath.keepsAirburstSurfaceBlock(blockY = 118, topY = 119))
		assertFalse(BlastMath.keepsAirburstSurfaceBlock(blockY = 117, topY = 119))
		assertFalse(BlastMath.keepsAirburstSurfaceBlock(blockY = 0, topY = null))
	}
}
