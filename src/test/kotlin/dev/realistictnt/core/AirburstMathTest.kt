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
	fun superflatCraterReachesDirtButAirburstLeavesTheBottomDirtLayer() {
		val floor = BlastMath.craterFloor(-64)
		val radius = BlastMath.craterRadius(10_000f)
		val span = requireNotNull(BlastMath.craterSpan(0.0, radius, -57.0, 0.5, floor))
		assertEquals(-63, span.first)
		assertTrue(span.second >= -61)
		val surfaceFloor = BlastMath.airburstSurfaceFloor(-64, topY = -61)
		assertEquals(-62, maxOf(span.first, surfaceFloor))
		assertTrue(BlastMath.keepsAirburstSurfaceBlock(-62, topY = -61))
		assertFalse(BlastMath.keepsAirburstSurfaceBlock(-63, topY = -61))
	}

	@Test
	fun airburstKeepsTheTopTwoTerrainLayersAtAnyColumnHeight() {
		assertEquals(62, BlastMath.airburstSurfaceFloor(minBuildY = -64, topY = 63))
		assertEquals(-62, BlastMath.airburstSurfaceFloor(minBuildY = -64, topY = -61))
		assertEquals(-64, BlastMath.airburstSurfaceFloor(minBuildY = -64, topY = -65))
		assertTrue(BlastMath.keepsAirburstSurfaceBlock(blockY = 63, topY = 63))
		assertTrue(BlastMath.keepsAirburstSurfaceBlock(blockY = 62, topY = 63))
		assertFalse(BlastMath.keepsAirburstSurfaceBlock(blockY = 61, topY = 63))

		assertTrue(BlastMath.keepsAirburstSurfaceBlock(blockY = 119, topY = 119))
		assertTrue(BlastMath.keepsAirburstSurfaceBlock(blockY = 118, topY = 119))
		assertFalse(BlastMath.keepsAirburstSurfaceBlock(blockY = 117, topY = 119))
		assertFalse(BlastMath.keepsAirburstSurfaceBlock(blockY = 0, topY = null))
	}
}
