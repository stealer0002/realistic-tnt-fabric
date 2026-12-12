package dev.realistictnt.core

import org.junit.jupiter.api.Test
import kotlin.math.hypot
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class DroneMathTest {
	@Test
	fun circuitRequiresOrderAndReturnToOriginalGold() {
		val race = DroneCircuit()
		assertEquals(0, race.cross(2, 3, 10))
		race.cross(1, 1, 12)
		race.cross(3, 5, 17)
		assertEquals(1, race.stage)
		race.cross(2, 3, 22)
		race.cross(3, 5, 24)
		assertEquals(0, race.cross(1, 2, 40))
		assertEquals(40, race.cross(1, 1, 52))
		assertEquals(1, race.stage)
		race.reset()
		assertEquals(0, race.stage)
	}

	@Test
	fun variantsScaleThrustAndPreserveWind() {
		for (kind in DroneKind.entries) {
			assertSame(kind, DroneKind.fromId(kind.id))
			val sample = doubleArrayOf(2.0, -1.0)
			DroneMath.velocity(DroneMath.FORWARD, 0f, sample, kind.speed)
			assertEquals(.1, sample[0], 1e-9)
			assertEquals(.4 * kind.speed - .05, sample[1], 1e-9)
		}
		assertSame(DroneKind.SCOUT, DroneKind.fromId("legacy"))
		assertEquals(120, DroneMath.recharge(110, 120, 10))
		assertEquals(40, DroneMath.recharge(0, 120, 2))
		assertEquals(16, DroneMath.remaining(20, true, 4))
	}

	@Test
	fun batteryCountsServerTicksAndSaturates() {
		var dry = 20
		var wet = 20
		repeat(10) {
			dry = DroneMath.remaining(dry, false)
			wet = DroneMath.remaining(wet, true)
		}
		assertEquals(10, dry)
		assertEquals(0, wet)
		assertEquals(0, DroneMath.remaining(1, true))
		assertEquals(0, DroneMath.remaining(0, false))
	}

	@Test
	fun signalAndLinkHaveDistinctThresholds() {
		assertEquals(1.0, DroneMath.signal(0.0, 100))
		assertEquals(1.0, DroneMath.signal(80.0, 100))
		assertEquals(0.5, DroneMath.signal(90.0, 100))
		assertEquals(0.0, DroneMath.signal(101.0, 100))
		assertTrue(DroneMath.inRange(10000.0, 100))
		assertFalse(DroneMath.inRange(10000.01, 100))
	}

	@Test
	fun hoverDriftsWithTheSharedWeather() {
		val buffer = DoubleArray(2)
		assertSame(buffer, NuclearWinterMath.windAt(6000.0, 1f, 1f, buffer))
		val sample = NuclearWinterMath.windAt(6000.0, 1f, 1f)
		DroneMath.velocity(0, 173f, buffer)
		for (i in 0..1) assertEquals(sample[i] / 20, buffer[i], 1e-9)
	}

	@Test
	fun headingAndDiagonalsRespectTheSpeedLimit() {
		val v = doubleArrayOf(1.0, -1.0)
		DroneMath.velocity(DroneMath.FORWARD, 90f, v)
		assertEquals(-0.35, v[0], 1e-9)
		assertEquals(-0.05, v[1], 1e-9)
		v.fill(0.0)
		DroneMath.velocity(DroneMath.FORWARD or DroneMath.RIGHT, 0f, v)
		assertEquals(0.4, hypot(v[0], v[1]), 1e-9)
		assertTrue(v[0] < 0 && v[1] > 0)
		assertEquals(0.0, DroneMath.vertical(DroneMath.UP or DroneMath.DOWN))
	}

	@Test
	fun configRoundTripAndInvalidValues() {
		val tuning = Tuning(drones = false, droneBattery = 45, droneRange = 42, droneNoise = 0.35f)
		assertEquals(tuning, BlastConfig.parse(BlastConfig.fileText(tuning)))
		assertEquals(Tuning(), BlastConfig.parse("DRONE_RANGE = -1\nDRONE_BATTERY_SECONDS = 0\nDRONE_NOISE = NaN"))
	}
}
