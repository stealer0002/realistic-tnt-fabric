package dev.realistictnt.core

import kotlin.math.pow
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RadiationMathTest {
	@Test
	fun alarmCyclesAndConverts() {
		assertEquals(3, RadiationMath.nextAlarm(2))
		assertEquals(0, RadiationMath.nextAlarm(3))
		assertTrue(RadiationMath.alarmRph(0).isInfinite())
		// 1 mSv/h ≈ 0.104 R/h.
		assertEquals(1000.0, RadiationMath.microSvPerHour(RadiationMath.alarmRph(1)) - RadiationMath.microSvPerHour(0.0), 1e-6)
	}

	@Test
	fun directionsPickCleanAndHotOrNothingWhenFlat() {
		val samples = doubleArrayOf(10.0, 12.0, 20.0, 12.0, 10.0, 6.0, 2.0, 6.0)
		assertEquals(6 to 2, RadiationMath.directions(10.0, samples))
		assertEquals(-1 to -1, RadiationMath.directions(10.0, DoubleArray(8) { 10.5 }))
		assertEquals(-1 to -1, RadiationMath.directions(0.0, DoubleArray(8)))
	}

	@Test
	fun offsetFollowsCompass() {
		val (nx, nz) = RadiationMath.offset(0, 10.0)
		assertEquals(0.0, nx, 1e-9)
		assertEquals(-10.0, nz, 1e-9)
		val (ex, ez) = RadiationMath.offset(2, 10.0)
		assertEquals(10.0, ex, 1e-9)
		assertEquals(0.0, ez, 1e-9)
	}

	@Test
	fun ticksToDose() {
		assertEquals(0L, RadiationMath.ticksToDose(1.0, 0.4, 100.0))
		assertNull(RadiationMath.ticksToDose(0.0, 0.4, 0.0))
		// 100 R/h = 0.96 Sv/h, 1000 ticks per hour: 0.4 Sv in about 417 ticks.
		val t = assertNotNull(RadiationMath.ticksToDose(0.0, 0.4, 100.0, 0.0))
		assertEquals(417L, t, "got $t")
	}

	@Test
	fun ticksUntilBelowOnPowerLawDecay() {
		// Rate halves every 1000 ticks from 64: below 1 after 6000 ticks.
		val t = assertNotNull(RadiationMath.ticksUntilBelow(1.0, 1_000_000L) { dt -> 64.0 * 0.5.pow(dt / 1000.0) })
		assertTrue(t in 6000L..6030L, "got $t")
		assertEquals(0L, RadiationMath.ticksUntilBelow(1.0, 1000L) { 0.5 })
		assertNull(RadiationMath.ticksUntilBelow(1.0, 1000L) { 5.0 })
	}

	@Test
	fun dialAndTrend() {
		assertEquals(0.0, RadiationMath.dialFraction(0.0), 0.01)
		assertEquals(1.0, RadiationMath.dialFraction(1.0e6), 1e-9)
		assertTrue(RadiationMath.dialFraction(1.0) < RadiationMath.dialFraction(10.0))
		assertEquals(1, RadiationMath.trend(1.0, 2.0))
		assertEquals(-1, RadiationMath.trend(2.0, 1.0))
		assertEquals(0, RadiationMath.trend(1.0, 1.05))
	}

	@Test
	fun dosimeterAlertsAndStages() {
		assertEquals(0.1, RadiationMath.crossedAlert(0.05, 0.2))
		assertEquals(1.0, RadiationMath.crossedAlert(0.3, 1.5))
		assertNull(RadiationMath.crossedAlert(0.2, 0.3))
		assertEquals(0.4, RadiationMath.nextStageDose(0.0))
		assertNull(RadiationMath.nextStageDose(9.0))
	}

	@Test
	fun iodineOnlyHelpsWithFreshFallout() {
		assertEquals(1.0, RadiationMath.iodineFactor(false, 0L))
		assertEquals(RadiationMath.IODINE_DOSE_FACTOR, RadiationMath.iodineFactor(true, 0L), 1e-9)
		assertEquals(1.0, RadiationMath.iodineFactor(true, Long.MAX_VALUE), 1e-9)
		assertTrue(RadiationMath.repairFactor(true) > RadiationMath.repairFactor(false))
	}

	@Test
	fun formatTicks() {
		assertEquals("45s", RadiationMath.formatTicks(900))
		assertEquals("12min", RadiationMath.formatTicks(20 * 60 * 12))
		assertEquals("40min", RadiationMath.formatTicks(48_000))
		assertEquals("2.0h", RadiationMath.formatTicks(144_000))
	}
}
