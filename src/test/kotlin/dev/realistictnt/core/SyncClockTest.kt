package dev.realistictnt.core

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SyncClockTest {
	private val tick = 50_000_000L

	@Test
	fun clockNeverRunsMoreThanTheLeadPastTheServer() {
		val clock = SyncClock(serverTicks = 0, nowNanos = 0L)
		// The server stalls (no report) for one whole second: the clock stops 2.5 ticks ahead.
		assertEquals(SyncClock.MAX_LEAD_TICKS, clock.ticksAt(20 * tick), 1e-9)
		clock.onServerTicks(3, 20 * tick)
		assertEquals(3.0 + 0.5, clock.ticksAt(20 * tick + tick / 2), 1e-9)
	}

	@Test
	fun clockIsMonotoneWhenAReportLandsBehindTheExtrapolation() {
		val clock = SyncClock(serverTicks = 10, nowNanos = 0L)
		val shown = clock.ticksAt(2 * tick) // 12
		clock.onServerTicks(11, 2 * tick)
		assertTrue(clock.ticksAt(2 * tick) >= shown)
		// Older reports never pull it back either.
		clock.onServerTicks(5, 3 * tick)
		assertEquals(11.0, clock.serverTicks, 1e-9)
	}

	@Test
	fun pauseShiftDoesNotGrowTheLead() {
		val clock = SyncClock(serverTicks = 4, nowNanos = 0L)
		clock.shift(100 * tick)
		assertEquals(4.0, clock.ticksAt(100 * tick), 1e-9)
	}

	@Test
	fun destructionFrontIsHeldByALaggingPassOnly() {
		// carve 0..50 at 30 while the front is at 60: held at 30.
		assertEquals(30.0, ShockSync.destructionFront(60.0, listOf(doubleArrayOf(0.0, 50.0, 30.0))), 1e-9)
		// carve finished: not held.
		assertEquals(60.0, ShockSync.destructionFront(60.0, listOf(doubleArrayOf(0.0, 50.0, 50.0))), 1e-9)
		// lift starts at 40 and the front has not got there: not held.
		assertEquals(35.0, ShockSync.destructionFront(35.0, listOf(doubleArrayOf(40.0, 120.0, 0.0))), 1e-9)
		// lift has not even started though the front passed its start: held at its start.
		assertEquals(40.0, ShockSync.destructionFront(70.0, listOf(doubleArrayOf(40.0, 120.0, 0.0))), 1e-9)
		// pass with no range (no lift for this yield) is ignored.
		assertEquals(70.0, ShockSync.destructionFront(70.0, listOf(doubleArrayOf(40.0, 0.0, 0.0))), 1e-9)
	}

	@Test
	fun visibleFrontTrailsByTheDeliveryLagAndNeverPassesTheReportedFront() {
		val speed = 40.0
		assertEquals(0.0, ShockSync.visibleFront(speed, 1.0, null), 1e-9)
		assertEquals(speed * 8.0 / 20.0, ShockSync.visibleFront(speed, 10.0, null), 1e-9)
		assertEquals(5.0, ShockSync.visibleFront(speed, 10.0, 5.0), 1e-9)
	}

	@Test
	fun entityShockFrontMatchesVisibleFrontAndWaitsForLaggingPasses() {
		val speed = 40.0
		val range = 100.0
		// During delivery lag (ticks <= 2), entity shockwave has not arrived yet.
		assertEquals(null, ShockSync.entityShockFront(speed, 1, 200.0, range, 0.0))
		assertEquals(null, ShockSync.entityShockFront(speed, 2, 200.0, range, 0.0))

		// Held back by lagging destructionFront even when age allows further.
		val held = ShockSync.entityShockFront(speed, 10, 12.0, range, 0.0)
		assertEquals(12.0, held!!, 1e-9)
		// Stays held on subsequent tick if destructionFront has not moved past alreadyReached.
		assertEquals(null, ShockSync.entityShockFront(speed, 11, 12.0, range, held))

		// Advances again once destructionFront progresses, up to range even if raw front already passed range.
		val advanced = ShockSync.entityShockFront(speed, 80, 140.0, range, held)
		assertEquals(range, advanced!!, 1e-9)
		assertEquals(null, ShockSync.entityShockFront(speed, 81, 160.0, range, advanced))
	}

	@Test
	fun bigBlastShockWaitsForTheTerrainAtMostOneSecond() {
		val speed = 383.4
		// Carve still at 74 blocks at tick 100: the front may only sit 20 ticks behind the true front.
		val front = speed * 100 / 20.0
		val held = ShockSync.heldFront(front, 74.0, speed)
		assertEquals(speed * 80 / 20.0, held, 1e-9)
		// The ring then reaches a player 1500 blocks out about one second late, not after the carve ends.
		val arrivalTick = (1..400).first { t -> ShockSync.heldFront(speed * t / 20.0, 74.0, speed) >= 1500.0 }
		assertTrue(arrivalTick in 95..100, "arrives at tick $arrivalTick")
		// When the terrain keeps up, nothing changes, and the front never leads the true front.
		assertEquals(120.0, ShockSync.heldFront(130.0, 120.0, speed), 1e-9)
		assertEquals(130.0, ShockSync.heldFront(130.0, 500.0, speed), 1e-9)
		assertEquals(0.0, ShockSync.heldFront(0.0, 0.0, speed), 1e-9)
	}
}
