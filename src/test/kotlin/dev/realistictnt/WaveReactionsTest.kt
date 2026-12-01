package dev.realistictnt

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WaveReactionsTest {
	@Test
	fun reactsOnlyWhenTheFrontCrossesTheEntityOrBlock() {
		assertFalse(WaveReactions.crossed(4.0, 8.0, 4.0))
		assertTrue(WaveReactions.crossed(4.0, 8.0, 4.01))
		assertTrue(WaveReactions.crossed(4.0, 8.0, 8.0))
		assertFalse(WaveReactions.crossed(4.0, 8.0, 8.01))
	}

	@Test
	fun keepsReactionsInsideTheBoundedWaveRange() {
		assertEquals(18.0, WaveReactions.effectiveRange(18.0))
		assertEquals(32.0, WaveReactions.effectiveRange(80.0))
	}

	@Test
	fun processesOnlyANewPositiveFrontInterval() {
		assertEquals(4.0 to 6.0, WaveReactions.crossingInterval(4.0, 6.0))
		assertEquals(31.0 to 32.0, WaveReactions.crossingInterval(31.0, 48.0))
		assertNull(WaveReactions.crossingInterval(6.0, 6.0))
		assertNull(WaveReactions.crossingInterval(32.0, 48.0))
		assertNull(WaveReactions.crossingInterval(8.0, 4.0))
	}

	@Test
	fun stagedEntityCandidatesRespectBothRemainingBudgets() {
		assertEquals(8, WaveReactions.boundedCandidateLimit(64, 32))
		assertEquals(5, WaveReactions.boundedCandidateLimit(5, 32))
		assertEquals(3, WaveReactions.boundedCandidateLimit(64, 3))
		assertEquals(0, WaveReactions.boundedCandidateLimit(0, 32))
	}
}
