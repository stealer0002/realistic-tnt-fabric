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
		val front = CloudPushMath.reach(s) * 1.05
		var best = 0.0
		var rho = 0.0
		while (rho < CloudPushMath.reach(s) * 1.1) {
			val dist = sqrt(rho * rho + deckGap * deckGap)
			if (CloudPushMath.clearAmount(s, front, 60.0, dist) >= minClear) best = rho
			rho += 1.0
		}
		return best
	}

	private fun maxDeckPush(s: Double): Double {
		val front = CloudPushMath.reach(s) * 1.05
		var best = 0.0
		var rho = 0.0
		while (rho < CloudPushMath.reach(s) * 1.1) {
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
	fun holeScalesWithSizeAndSweepReachesFurtherForBigBlasts() {
		val s1 = 50.0
		val s2 = 100.0
		assertEquals(2.0 * CloudPushMath.holeRadius(s1, 1e9, 1e6), CloudPushMath.holeRadius(s2, 1e9, 1e6), 1e-6)
		assertEquals(2.0 * CloudPushMath.pushPeak(s1), CloudPushMath.pushPeak(s2), 1e-9)
		assertEquals(6.0 * 20.0, CloudPushMath.reach(20.0), 1e-9, "small blasts keep the base reach")
		assertTrue(CloudPushMath.reach(s2) / s2 > CloudPushMath.reach(s1) / s1, "sweep reach grows faster than size")
		val s10k = size(10_000f)
		val far = sqrt(800.0 * 800.0 + deckGap * deckGap)
		assertTrue(CloudPushMath.push(s10k, CloudPushMath.reach(s10k), far) > 10.0, "10k must still carry clouds 800 blocks out")
		assertTrue(CloudPushMath.pushPeak(size(100_000f)) > 200.0, "no fixed cap on the push of the largest blasts")

		val sIvy = size(OrdnanceSpec.MOAB_BASE_YIELD)
		assertEquals(400.0, sIvy, 1e-3)
		assertTrue(CloudPushMath.reach(sIvy).isFinite() && clearedDeckRadius(sIvy) > 1000.0)
	}

	@Test
	fun shockPassingANeighbourShovesItsCloudByTheFullPush() {
		// QA: two blasts side by side (MOAB next to Trocano). The bigger one's shock must carry the other's
		// cloud outward, and summed over the passage the shove equals the static push at the final front.
		val s = size(1.0e5f)
		val dist = s * 2.0
		val speed = BlastMath.shockSpeed(s.toFloat()).toDouble()
		val dt = 0.05
		var front = 0.0
		var total = 0.0
		while (front < CloudPushMath.reach(s) * 1.5) {
			front += speed * dt
			val step = CloudPushMath.pushStep(s, front, speed, dt, dist)
			assertTrue(step >= 0.0)
			total += step
		}
		assertTrue(total > 1.0, "neighbour barely moved: $total")
		assertEquals(CloudPushMath.push(s, front, dist), total, 1e-6)
		assertEquals(0.0, CloudPushMath.pushStep(s, front, speed, dt, CloudPushMath.reach(s) * 2.0))
	}
}
