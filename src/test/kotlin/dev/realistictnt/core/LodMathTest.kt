package dev.realistictnt.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

class LodMathTest {
	@Test
	fun stepFollowsTheZoomAndStaysInRange() {
		assertEquals(8, LodMath.stepFor(1))
		assertEquals(32, LodMath.stepFor(32))
		assertEquals(128, LodMath.stepFor(512))
	}

	@Test
	fun negativeCoordinatesLandInTheRightTile() {
		assertEquals(-1, LodMath.tileOf(-1.0, 8))
		assertEquals(0, LodMath.tileOf(0.0, 8))
		assertEquals(1, LodMath.tileOf(256.0, 8))
	}

	@Test
	fun keysDoNotCollideAcrossStepsOrSigns() {
		val keys = setOf(
			LodMath.key(8, 1, 1), LodMath.key(16, 1, 1), LodMath.key(8, -1, 1), LodMath.key(8, 1, -1),
			LodMath.key(8, 117_187, -117_187), LodMath.key(8, -117_187, 117_187),
		)
		assertEquals(6, keys.size)
		assertNotEquals(LodMath.key(8, 0, 1), LodMath.key(8, 1, 0))
	}
}
