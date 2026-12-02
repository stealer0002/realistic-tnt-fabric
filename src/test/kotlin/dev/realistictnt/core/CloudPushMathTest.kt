package dev.realistictnt.core

import org.junit.jupiter.api.Test
import kotlin.math.sqrt
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CloudPushMathTest {
	/** Gap from a y=64 ground blast to vanilla clouds at y=192. */
	private val deckGap = 128.0

	private fun size(yieldTnt: Float) = BlastMath.visualSize(yieldTnt).toDouble()

	/** Widest horizontal radius on the deck with at least [minClear] density removed, late in the blast. */
	private fun clearedDeckRadius(s: Double, minClear: Double = 0.5): Double {
		val front = s * 6.0 * 1.25
		var best = 0.0
		var rho = 0.0
		while (rho < s * 8.0) {
			val dist = sqrt(rho * rho + deckGap * deckGap)
			if (CloudPushMath.clearAmount(s, front, 60.0, dist) >= minClear) best = rho
			rho += 1.0
		}
		return best
	}

	private fun maxDeckPush(s: Double): Double {
		val front = s * 6.0 * 1.25
		var best = 0.0
		var rho = 0.0
		while (rho < s * 8.0) {
			best = maxOf(best, CloudPushMath.push(s, front, sqrt(rho * rho + deckGap * deckGap)))
			rho += 1.0
		}
		return best
	}

	@Test
	fun smallBlastsLeaveCloudsOverheadUntouched() {
		for (y in listOf(1f, 10f, 50f)) {
			val s = size(y)
			assertEquals(0.0, clearedDeckRadius(s, 0.02), "yield=$y should not clear the deck 128 blocks up")
			assertEquals(0.0, maxDeckPush(s), 1e-9, "yield=$y should not push the deck 128 blocks up")
		}
	}

	@Test
	fun holeAndPushGrowMonotonicallyWithYield() {
		var prevHole = -1.0
		var prevPush = -1.0
		for (y in listOf(100f, 1_000f, 10_000f, 100_000f)) {
			val s = size(y)
			val hole = clearedDeckRadius(s)
			val push = maxDeckPush(s)
			assertTrue(hole >= prevHole, "hole must not shrink at yield=$y: $hole < $prevHole")
			assertTrue(push > prevPush, "push must grow at yield=$y: $push <= $prevPush")
			prevHole = hole
			prevPush = push
		}
		assertTrue(clearedDeckRadius(size(1_000f)) > 40.0, "/tnt 1000 should open a visible hole")
		assertTrue(clearedDeckRadius(size(100_000f)) > 500.0, "/tnt 100000 should open a huge hole")
	}

	@Test
	fun pushAndHoleAreProportionalToSizeWithoutCaps() {
		// Same geometry in units of s: doubling s doubles the hole and the push when the deck gap scales too.
		val s1 = 50.0
		val s2 = 100.0
		val front1 = s1 * 6.0
		val front2 = s2 * 6.0
		for (k in listOf(1.0, 2.0, 3.0, 4.5)) {
			assertEquals(2.0 * CloudPushMath.push(s1, front1, k * s1), CloudPushMath.push(s2, front2, k * s2), 1e-6)
		}
		assertEquals(2.0 * CloudPushMath.pushPeak(s1), CloudPushMath.pushPeak(s2), 1e-9)
		assertTrue(CloudPushMath.pushPeak(size(100_000f)) > 80.0, "no fixed cap on the push of the largest blasts")
	}
}
