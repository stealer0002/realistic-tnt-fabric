package dev.realistictnt.core

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class UnderwaterBlastMathTest {
	@Test
	fun onlyDeepColumnsQualify() {
		assertFalse(UnderwaterBlastMath.isDeepEnough(0))
		assertFalse(UnderwaterBlastMath.isDeepEnough(UnderwaterBlastMath.MIN_WATER_DEPTH - 1))
		assertTrue(UnderwaterBlastMath.isDeepEnough(UnderwaterBlastMath.MIN_WATER_DEPTH))
	}

	@Test
	fun bubbleRisesAtFixedRateAndStopsAtTheSurface() {
		assertEquals(11.5, UnderwaterBlastMath.riseY(8.5, 20.0, 2))
		assertEquals(20.0, UnderwaterBlastMath.riseY(19.0, 20.0, 4))
		assertEquals(8.5, UnderwaterBlastMath.riseY(8.5, 20.0, -2))
	}

	@Test
	fun bubbleEmissionsAreSparseAndDoNotStartOnDetonationTick() {
		assertFalse(UnderwaterBlastMath.emitsBubble(0))
		assertFalse(UnderwaterBlastMath.emitsBubble(1))
		assertTrue(UnderwaterBlastMath.emitsBubble(2))
		assertFalse(UnderwaterBlastMath.emitsBubble(3))
	}
}
