package dev.realistictnt.core

import kotlin.math.PI
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StrikeFormationTest {
	@Test
	fun leaderFliesTheDiveTrackItself() {
		assertEquals(StrikeFormation.Slot(0.0, 0.0), StrikeFormation.slot(0))
	}

	@Test
	fun noTwoAircraftOfAnyFormationOverlap() {
		val slots = List(StrikeFormation.SIZES.max()) { StrikeFormation.slot(it) }
		var closest = Double.MAX_VALUE
		for (i in slots.indices) for (j in i + 1 until slots.size) {
			closest = minOf(closest, hypot(slots[i].back - slots[j].back, slots[i].side - slots[j].side))
		}
		assertTrue(closest >= 14.0, "closest pair only $closest blocks apart")
	}

	@Test
	fun echelonIsCloseTogetherAndAlwaysBehindTheLeader() {
		val slots = List(90) { StrikeFormation.slot(it) }
		assertTrue(slots.all { it.back >= 0.0 })
		assertTrue(slots.maxOf { it.back } < 400.0)
		assertTrue(slots.maxOf { kotlin.math.abs(it.side) } < 100.0)
	}

	@Test
	fun diveStartsAreSpacedByTheInterval() {
		assertEquals(50, DiveBombDelivery.DIVE_INTERVAL_TICKS)
		for (i in 1 until 90) {
			assertEquals(
				DiveBombDelivery.DIVE_INTERVAL_TICKS,
				DiveBombDelivery.holdPassTick(i) - DiveBombDelivery.holdPassTick(i - 1),
			)
		}
	}

	@Test
	fun everyFollowerWaitsLongEnoughForItsSlot() {
		// A follower reaches the hold point (back / speed) ticks after the leader, never later than its slot.
		for (i in 1 until 90) {
			val arrival = DiveBombDelivery.holdPassTick(0) + StrikeFormation.slot(i).back / DiveBombDelivery.LEVEL_SPEED
			assertTrue(DiveBombDelivery.holdPassTick(i) - arrival >= DiveBombDelivery.MIN_HOLD_TICKS)
		}
	}

	@Test
	fun waitingCircleTakesExactlyTheWaitAtLevelSpeed() {
		assertNull(DiveBombDelivery.holdOrbit(0))
		for (wait in listOf(20, 47, 160, 161, 1000, 4450)) {
			val orbit = assertNotNull(DiveBombDelivery.holdOrbit(wait))
			val ticks = 2.0 * PI * orbit.radius * orbit.laps / DiveBombDelivery.LEVEL_SPEED
			assertEquals(wait.toDouble(), ticks, 1e-6)
			assertTrue(orbit.radius > 5.0 && orbit.radius < 100.0)
		}
	}

	@Test
	fun formationOffsetEasesOntoTheTrackBeforeTheDive() {
		val far = DiveBombDelivery.HOLD_REMAINING_BLOCKS
		assertEquals(42.0, DiveBombDelivery.formationLateral(42.0, far + 50.0), 1e-9)
		assertEquals(42.0, DiveBombDelivery.formationLateral(42.0, far), 1e-9)
		assertEquals(0.0, DiveBombDelivery.formationLateral(42.0, far - DiveBombDelivery.FORMATION_BLEND_BLOCKS), 1e-9)
		assertEquals(0.0, DiveBombDelivery.formationLateral(0.0, 100.0), 1e-9)
	}

	@Test
	fun formationValuesAreClampedToTheFourSizes() {
		assertEquals(listOf(3, 9, 27, 90), StrikeFormation.SIZES)
		assertEquals(3, StrikeFormation.sanitize(-5))
		assertEquals(3, StrikeFormation.sanitize(0))
		assertEquals(9, StrikeFormation.sanitize(8))
		assertEquals(27, StrikeFormation.sanitize(30))
		assertEquals(90, StrikeFormation.sanitize(Int.MAX_VALUE))
		for (n in StrikeFormation.SIZES) assertEquals(n, StrikeFormation.sanitize(n))
		assertEquals(90, TacticalRemoteState(formation = 1_000_000).sanitized().formation)
		assertEquals(3, TacticalRemoteState().formation)
	}

	@Test
	fun stepCyclesThroughAllSizes() {
		assertEquals(9, StrikeFormation.step(3, 1))
		assertEquals(90, StrikeFormation.step(3, -1))
		assertEquals(3, StrikeFormation.step(90, 1))
	}
}
