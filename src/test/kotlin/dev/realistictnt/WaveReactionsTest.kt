package dev.realistictnt

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WaveReactionsTest {
	@Test
	fun reactsOnlyWhenTheFrontCrossesTheEntityOrBlock() {
		assertFalse(WaveReactions.crossed(4.0, 8.0, 4.0))
		assertTrue(WaveReactions.crossed(4.0, 8.0, 4.01))
		assertTrue(WaveReactions.crossed(4.0, 8.0, 8.0))
		assertFalse(WaveReactions.crossed(4.0, 8.0, 8.01))
	}
}
