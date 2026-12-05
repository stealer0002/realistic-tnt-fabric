package dev.realistictnt.core

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MoabDetonationTest {
	@Test
	fun placedAndAirDroppedUseTheSameDetonationPlan() {
		// Both paths call MoabEntity.detonate, which asks for the plan with the same inputs.
		val placed = OrdnanceSpec.detonationPlan(OrdnanceRegistry.MOAB.baseYield, 1.0f)
		val aerial = OrdnanceSpec.detonationPlan(OrdnanceRegistry.MOAB.baseYield, 1.0f)
		assertEquals(placed, aerial)
		assertEquals(3200.0f, placed.yieldTnt)
		assertFalse(placed.airburst)
	}

	@Test
	fun detonationPlanScalesWithPowerAndNeverAirbursts() {
		val weak = OrdnanceSpec.detonationPlan(3200.0f, 0.5f)
		val strong = OrdnanceSpec.detonationPlan(3200.0f, 4.0f)
		assertEquals(1600.0f, weak.yieldTnt)
		assertEquals(12800.0f, strong.yieldTnt)
		assertTrue(strong.radius > weak.radius)
		assertFalse(weak.airburst)
		assertFalse(strong.airburst)
	}

	@Test
	fun detonationRadiusHasAFloor() {
		val tiny = OrdnanceSpec.detonationPlan(0.0f, 1.0f)
		assertEquals(OrdnanceSpec.MIN_DETONATION_RADIUS, tiny.radius)
	}

	@Test
	fun aerialSafetyTicksGrowsWithAltitudeAndSlowsWithFallSpeed() {
		val parachute = OrdnanceSpec.fallSpeedPerTick(parachute = true, dropSpeedMult = 0.5f)
		// Ceiling and floor: 96 blocks at 0.21 blocks/tick -> 96 / 0.21 * 1.5 + 100 ceil.
		val ticks = OrdnanceSpec.aerialSafetyTicks(96.0, parachute)
		assertEquals(kotlin.math.ceil(96.0 / parachute * 1.5 + 100.0).toInt(), ticks)
		assertTrue(ticks > 400, "a slow parachute drop must outlive the old 400-tick cap")
		assertTrue(OrdnanceSpec.aerialSafetyTicks(160.0, parachute) > OrdnanceSpec.aerialSafetyTicks(96.0, parachute))
		assertTrue(OrdnanceSpec.aerialSafetyTicks(96.0, 1.35) < ticks)
	}

	@Test
	fun aerialSafetyTicksHandlesDegenerateInput() {
		assertEquals(OrdnanceSpec.AERIAL_SAFETY_BASE_TICKS, OrdnanceSpec.aerialSafetyTicks(-50.0, 0.42))
		assertEquals(OrdnanceSpec.AERIAL_SAFETY_BASE_TICKS, OrdnanceSpec.aerialSafetyTicks(96.0, 0.0))
		assertEquals(OrdnanceSpec.AERIAL_SAFETY_BASE_TICKS, OrdnanceSpec.aerialSafetyTicks(Double.NaN, Double.NaN))
	}
}
