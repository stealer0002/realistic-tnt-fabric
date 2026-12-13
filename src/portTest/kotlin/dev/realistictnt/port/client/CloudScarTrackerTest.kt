package dev.realistictnt.port.client

import dev.realistictnt.core.BlastMath
import dev.realistictnt.core.CloudPushMath
import org.junit.jupiter.api.Test
import kotlin.math.max
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class CloudScarTrackerTest {
	private val dimOverworld = "minecraft:overworld"
	private val dimNether = "minecraft:the_nether"
	private val sec = 1_000_000_000L

	@Test
	fun scarLifeScalesWithYieldAndFloorsAtFortyFiveSeconds() {
		val smallSize = BlastMath.visualSize(1.0f)
		assertEquals(45.0f, CloudScarTracker.scarLifeSecs(smallSize), 1e-4f)

		val tnt1000Size = BlastMath.visualSize(1000.0f)
		val tnt1000Life = CloudScarTracker.scarLifeSecs(tnt1000Size)
		assertTrue(tnt1000Life in 82.0f..85.0f, "Expected ~83.5s for /tnt 1000, got $tnt1000Life")

		val tnt10000Size = BlastMath.visualSize(10_000.0f)
		val tnt10000Life = CloudScarTracker.scarLifeSecs(tnt10000Size)
		assertTrue(tnt10000Life in 120.0f..125.0f, "Expected ~122.5s for /tnt 10000, got $tnt10000Life")
	}

	@Test
	fun recoveryHoldsAtOneAcrossFirstSixtyFivePercentThenSmoothstepsToZero() {
		val size = 48.0f
		val scarLife = CloudScarTracker.scarLifeSecs(size)

		assertEquals(1.0f, CloudScarTracker.recovery(0.0f, size), 1e-6f)
		assertEquals(1.0f, CloudScarTracker.recovery(scarLife * 0.30f, size), 1e-6f)
		assertEquals(1.0f, CloudScarTracker.recovery(scarLife * 0.65f, size), 1e-6f)
		assertEquals(0.5f, CloudScarTracker.recovery(scarLife * 0.825f, size), 1e-4f)

		var prev = 1.0f
		for (step in 65..100) {
			val r = CloudScarTracker.recovery(scarLife * (step / 100.0f), size)
			assertTrue(r <= prev + 1e-6f, "Expected monotonic decay at step=$step: $r > $prev")
			prev = r
		}
		assertEquals(0.0f, CloudScarTracker.recovery(scarLife, size), 1e-6f)
		assertEquals(0.0f, CloudScarTracker.recovery(scarLife + 5.0f, size), 1e-6f)
	}

	@Test
	fun scarPersistsPastBlastLifeWithMonotonicFrontAndPrunesAtScarLife() {
		val tracker = CloudScarTracker()
		val size = 48.0f
		val blastLife = BlastMath.lifeSecs(size)

		tracker.sync(
			dimOverworld,
			listOf(
				CloudBlastInput(
					id = 7L,
					dimension = dimOverworld,
					originX = 100.0,
					originY = 64.0,
					originZ = -40.0,
					grounded = true,
					size = size,
					ageSecs = 10.0f,
					front = 180.0f,
				)
			),
			nowNanos = 10L * sec,
		)

		val tPastBlast = 42L * sec
		val snap1 = tracker.resolve(dimOverworld, 90.0, 60.0, -30.0, tPastBlast, 1.25f, emptyList())
		val slot1 = snap1.slot(0)
		assertTrue(slot1.active, "Scar must persist past BlastMath.lifeSecs ($blastLife s)")
		assertEquals(10.0f, slot1.posX, 1e-4f)
		assertEquals(4.5f, slot1.posY, 1e-4f)
		assertEquals(-10.0f, slot1.posZ, 1e-4f)
		assertEquals(42.0f, slot1.ageSecs, 1e-3f)
		assertEquals(1.0f, slot1.recovery, 1e-5f)
		assertEquals(1.25f, slot1.distortion, 1e-6f)
		val maxFront = max(size * 7.5f, CloudPushMath.reach(size.toDouble()).toFloat() * 1.05f)
		assertEquals(maxFront, slot1.front, 1e-3f)

		val snap2 = tracker.resolve(dimOverworld, 90.0, 60.0, -30.0, 70L * sec, 1.25f, emptyList())
		val slot2 = snap2.slot(0)
		assertTrue(slot2.active)
		assertTrue(slot2.ageSecs > slot1.ageSecs)
		assertTrue(slot2.front >= slot1.front)
		assertTrue(slot2.recovery in 0.01f..0.99f, "Expected gradual tail recovery, got ${slot2.recovery}")

		val snap3 = tracker.resolve(dimOverworld, 90.0, 60.0, -30.0, 85L * sec, 1.25f, emptyList())
		assertFalse(snap3.slot(0).active)
		assertFalse(tracker.hasActiveScars(dimOverworld, 85L * sec))
	}

	@Test
	fun frontAndAgeRemainMonotonicUnderOutOfOrderOrPausedSyncs() {
		val tracker = CloudScarTracker()
		val size = 12.0f
		tracker.sync(
			dimOverworld,
			listOf(CloudBlastInput(1L, dimOverworld, 0.0, 70.0, 0.0, false, size, ageSecs = 5.0f, front = 80.0f)),
			nowNanos = 5L * sec,
		)
		tracker.sync(
			dimOverworld,
			listOf(CloudBlastInput(1L, dimOverworld, 0.0, 70.0, 0.0, false, size, ageSecs = 3.0f, front = 50.0f)),
			nowNanos = 6L * sec,
		)
		val snap = tracker.resolve(dimOverworld, 0.0, 0.0, 0.0, 6L * sec, 1.0f)
		val s = snap.slot(0)
		assertTrue(s.active)
		assertEquals(5.0f, s.ageSecs, 1e-5f)
		assertEquals(80.0f, s.front, 1e-5f)
		assertEquals(70.0f + 0.45f * size, s.posY, 1e-4f)

		tracker.shift(10L * sec)
		val afterPause = tracker.resolve(dimOverworld, 0.0, 0.0, 0.0, 16L * sec, 1.0f, emptyList())
		assertEquals(5.0f, afterPause.slot(0).ageSecs, 1e-4f)
		assertEquals(80.0f, afterPause.slot(0).front, 1e-4f)

		val coasted = tracker.resolve(dimOverworld, 0.0, 0.0, 0.0, 17L * sec, 1.0f, emptyList())
		assertEquals(6.0f, coasted.slot(0).ageSecs, 1e-4f)
		assertTrue(coasted.slot(0).front > 80.0f)
	}

	@Test
	fun enforcesMaxThreeSlotsPerDimensionAndCachesIdenticalResolve() {
		val tracker = CloudScarTracker()
		val inputs = listOf(
			CloudBlastInput(1L, dimOverworld, 0.0, 64.0, 0.0, true, 10.0f, 1.0f, 20.0f),
			CloudBlastInput(2L, dimOverworld, 10.0, 64.0, 0.0, true, 20.0f, 1.0f, 30.0f),
			CloudBlastInput(3L, dimOverworld, 20.0, 64.0, 0.0, true, 30.0f, 1.0f, 40.0f),
			CloudBlastInput(4L, dimOverworld, 30.0, 64.0, 0.0, true, 40.0f, 1.0f, 50.0f),
		)
		tracker.sync(dimOverworld, inputs, 1L * sec)

		val active = tracker.activeScars(dimOverworld)
		assertEquals(3, active.size)
		assertEquals(setOf(2L, 3L, 4L), active.map { it.id }.toSet())

		val snapA = tracker.resolve(dimOverworld, 0.0, 0.0, 0.0, 1L * sec, 1.0f)
		val snapB = tracker.resolve(dimOverworld, 0.0, 0.0, 0.0, 1L * sec, 1.0f)
		assertSame(snapA, snapB)

		val zeroSnap = tracker.resolve(dimOverworld, 0.0, 0.0, 0.0, 1L * sec, 0.0f)
		assertFalse(zeroSnap.slot(0).active)
		assertTrue(tracker.hasActiveScars(dimOverworld, 1L * sec))
	}

	@Test
	fun isolatesDimensionsAndClearsCleanly() {
		val tracker = CloudScarTracker()
		tracker.sync(
			dimOverworld,
			listOf(CloudBlastInput(10L, dimOverworld, 5.0, 64.0, 5.0, true, 24.0f, 2.0f, 40.0f)),
			2L * sec,
		)
		tracker.sync(
			dimNether,
			listOf(CloudBlastInput(20L, dimNether, -5.0, 32.0, -5.0, false, 16.0f, 1.0f, 20.0f)),
			2L * sec,
		)

		val overworldSnap = tracker.resolve(dimOverworld, 0.0, 0.0, 0.0, 2L * sec, 1.0f)
		val netherSnap = tracker.resolve(dimNether, 0.0, 0.0, 0.0, 2L * sec, 1.0f)
		assertEquals(24.0f, overworldSnap.slot(0).size, 1e-6f)
		assertEquals(16.0f, netherSnap.slot(0).size, 1e-6f)
		assertFalse(overworldSnap.slot(1).active)
		assertFalse(netherSnap.slot(1).active)

		tracker.clearOtherDimensions(dimNether)
		assertFalse(tracker.hasActiveScars(dimOverworld, 2L * sec))
		assertTrue(tracker.hasActiveScars(dimNether, 2L * sec))

		tracker.clear()
		assertFalse(tracker.hasActiveScars(dimNether, 2L * sec))
	}
}
