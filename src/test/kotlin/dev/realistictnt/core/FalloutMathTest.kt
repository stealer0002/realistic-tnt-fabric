package dev.realistictnt.core

import org.junit.jupiter.api.Test
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FalloutMathTest {
	private fun settled(megatons: Double, hob: Double, wind: Wind = Wind(1.0, 0.0, 5.0)): FalloutField {
		val field = FalloutField()
		field.add(FalloutMath.detonate(1, 0.0, 0.0, 0L, megatons, FalloutMath.groundFactor(hob)))
		var t = 0L
		while (field.events[0].active() && t < 400_000L) {
			field.tick(t, wind)
			t++
		}
		assertFalse(field.events[0].active(), "the plume must settle")
		return field
	}

	@Test
	fun decayFollowsTheSevenTenRule() {
		assertEquals(1.0, FalloutMath.decay(1000L), 1e-9)
		// Seven times the age, a tenth of the rate (t^-1.2 gives 0.097).
		assertEquals(0.1, FalloutMath.decay(7000L), 0.005)
		assertEquals(0.01, FalloutMath.decay(49_000L), 0.001)
		// Clamped before H+0.25 instead of blowing up at zero.
		assertEquals(FalloutMath.decay(250L), FalloutMath.decay(0L), 1e-9)
		assertTrue(FalloutMath.decay(0L).isFinite())
	}

	@Test
	fun highAirburstLeavesLittleLocalFallout() {
		assertEquals(1.0, FalloutMath.groundFactor(1.8), 1e-9)
		assertEquals(1.0, FalloutMath.groundFactor(0.0), 1e-9)
		assertEquals(FalloutMath.MIN_GROUND_FACTOR, FalloutMath.groundFactor(150.0), 1e-9)
		val mid = FalloutMath.groundFactor(70.0)
		assertTrue(mid < 1.0 && mid > FalloutMath.MIN_GROUND_FACTOR)
	}

	@Test
	fun gaussianDepositConservesActivity() {
		var sum = 0.0
		FalloutMath.depositGaussian(123.0, -456.0, 90.0, 1000.0) { _, _, v -> sum += v }
		assertEquals(1000.0, sum, 1e-6)
		var tiny = 0.0
		FalloutMath.depositGaussian(0.0, 0.0, 0.1, 5.0) { _, _, v -> tiny += v }
		assertEquals(5.0, tiny, 1e-9)
	}

	@Test
	fun wholeSourceEndsUpOnTheGround() {
		val mt = 1.0
		val field = settled(mt, 0.0)
		val total = field.events[0].cells.values.sumOf { it.toDouble() }
		val q = FalloutMath.sourceStrength(mt, 1.0)
		assertEquals(q, total, q * 1e-3)
	}

	@Test
	fun plumeRunsDownwindNotUpwind() {
		val field = settled(10.4, 1.8)
		val now = 1000L
		val gz = field.rateAt(0.0, 0.0, now)
		val down = field.rateAt(1000.0, 0.0, now)
		val up = field.rateAt(-1000.0, 0.0, now)
		val side = field.rateAt(0.0, 1000.0, now)
		assertTrue(gz > down, "ground zero is the hottest: $gz vs $down")
		assertTrue(down > 10.0, "1 km downwind of 10 Mt is still a killing zone: $down")
		assertTrue(up < 0.01, "upwind stays clean: $up")
		assertTrue(side < down / 20.0, "crosswind is much cleaner: $side vs $down")
		// The far tail exists but is light.
		val tail = field.rateAt(2600.0, 0.0, now)
		assertTrue(tail > 0.05 && tail < 20.0, "tail $tail")
	}

	@Test
	fun turningWindBendsThePlume() {
		val field = FalloutField()
		field.add(FalloutMath.detonate(1, 0.0, 0.0, 0L, 10.0, 1.0))
		var t = 0L
		while (field.events[0].active() && t < 400_000L) {
			// East for the first 60 s, then south.
			val wind = if (t < 1200L) Wind(1.0, 0.0, 5.0) else Wind(0.0, 1.0, 5.0)
			field.tick(t, wind)
			t++
		}
		val now = 1000L
		val bent = field.rateAt(300.0, 800.0, now)
		val straight = field.rateAt(1100.0, 0.0, now)
		assertTrue(bent > straight * 3.0, "plume follows the new wind: bent $bent straight $straight")
	}

	@Test
	fun pruneDropsDecayedChunks() {
		val field = settled(0.5, 0.0)
		val before = field.events[0].cells.size
		assertFalse(field.prune(1000L) && field.events.isEmpty())
		// Years later everything is under the clean threshold.
		field.prune(1000L * 24L * 365L * 50L)
		assertTrue(field.events.isEmpty() || field.events[0].cells.size < before)
	}

	@Test
	fun rateIsContinuousAcrossChunkBorders() {
		val field = settled(10.4, 1.8)
		val now = 2000L
		val a = field.rateAt(511.99, 40.0, now)
		val b = field.rateAt(512.01, 40.0, now)
		assertTrue(abs(a - b) < a * 0.01 + 1e-6)
	}

	@Test
	fun windIsDeterministicAndBounded() {
		for (t in 0L until 200_000L step 997L) {
			val w = WindMath.at(42L, t, false)
			assertEquals(w, WindMath.at(42L, t, false))
			assertTrue(w.speed in WindMath.MIN_SPEED..WindMath.MAX_SPEED)
			assertEquals(1.0, sqrt(w.dirX * w.dirX + w.dirZ * w.dirZ), 1e-9)
			assertTrue(w.headingDeg() in 0.0..360.0)
		}
		assertTrue(WindMath.at(1L, 0L, false) != WindMath.at(2L, 0L, false))
	}

	@Test
	fun headingUsesCompassDegrees() {
		assertEquals(0.0, Wind(0.0, -1.0, 1.0).headingDeg(), 1e-9)
		assertEquals(90.0, Wind(1.0, 0.0, 1.0).headingDeg(), 1e-9)
		assertEquals(180.0, Wind(0.0, 1.0, 1.0).headingDeg(), 1e-9)
		assertEquals(270.0, Wind(-1.0, 0.0, 1.0).headingDeg(), 1e-9)
	}

	@Test
	fun shieldingMatchesProtectionFactors() {
		assertEquals(1.0, FalloutMath.shielding(70.0, 64, true), 1e-9)
		assertEquals(0.25, FalloutMath.shielding(65.0, 66, false), 1e-9)
		assertEquals(0.02, FalloutMath.shielding(40.0, 64, false), 1e-9)
	}

	@Test
	fun sicknessStagesClimbWithDose() {
		assertEquals(0, FalloutMath.sicknessStage(0.1))
		assertEquals(2, FalloutMath.sicknessStage(1.5))
		assertEquals(4, FalloutMath.sicknessStage(4.5))
		assertEquals(5, FalloutMath.sicknessStage(9.0))
	}

	@Test
	fun readableUnits() {
		assertEquals("0.10 µSv/h", FalloutMath.formatRate(0.0))
		assertTrue(FalloutMath.formatRate(1.0).endsWith("mSv/h"))
		assertTrue(FalloutMath.formatRate(500.0).endsWith("Sv/h"))
		assertEquals("250 mSv", FalloutMath.formatDose(0.25))
	}

	@Test
	fun precipitationOnlyUnderThePlume() {
		val field = FalloutField()
		field.add(FalloutMath.detonate(1, 0.0, 0.0, 0L, 10.4, 1.0))
		val wind = Wind(1.0, 0.0, 5.0)
		for (t in 0L until 1200L) field.tick(t, wind)
		val (rainUnder, _) = field.precipitationAt(field.events[0].puffs.last().x, 0.0)
		val (rainFar, ashFar) = field.precipitationAt(-2000.0, 3000.0)
		assertTrue(rainUnder > 0.2, "black rain under a young plume: $rainUnder")
		assertEquals(0.0, rainFar)
		assertEquals(0.0, ashFar)
	}

	@Test
	fun blackRainFollowsTheCloudThenTurnsToAsh() {
		val field = FalloutField()
		// A high airburst: almost no fallout, but the cloud still rains.
		field.add(FalloutMath.detonate(1, 0.0, 0.0, 0L, 1.6, FalloutMath.groundFactor(150.0)))
		val wind = Wind(1.0, 0.0, 5.0)
		for (t in 0L until 2400L) field.tick(t, wind)
		// Two minutes in, it rains black under the cloud downwind.
		val x2 = field.events[0].puffs.map { it.x }.average()
		assertTrue(field.precipitationAt(x2, 0.0).first > 0.2)
		for (t in 2400L until 9000L) field.tick(t, wind)
		// The heavy fallout is down by now, but the drifting cloud keeps shedding ash.
		val x7 = field.events[0].puffs.map { it.x }.average()
		val (rain, ash) = field.precipitationAt(x7, 0.0)
		assertEquals(0.0, rain)
		assertTrue(ash > 0.2, "ash $ash")
		for (t in 9000L until FalloutMath.PUFF_LINGER_TICKS + 200L) field.tick(t, wind)
		assertTrue(field.events[0].puffs.isEmpty(), "the cloud is gone eventually")
	}

	@Test
	fun hotChunksAreFilteredAndCapped() {
		val field = settled(10.4, 1.8)
		val hot = field.hotChunks(0.0, 0.0, 4000.0, 1000L, 1.0, 500)
		assertTrue(hot.size <= 500)
		assertTrue(hot.values.all { it >= 1.0f })
		assertTrue(hot.containsKey(FalloutMath.chunkKey(0, 0)))
	}

	@Test
	fun chunkKeyRoundTrips() {
		for ((x, z) in listOf(0 to 0, -1 to 5, 123_456 to -654_321, -1_875_000 to 1_875_000)) {
			val k = FalloutMath.chunkKey(x, z)
			assertEquals(x, FalloutMath.chunkXOf(k))
			assertEquals(z, FalloutMath.chunkZOf(k))
		}
	}
}
