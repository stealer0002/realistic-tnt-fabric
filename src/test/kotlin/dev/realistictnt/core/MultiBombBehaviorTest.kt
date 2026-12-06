package dev.realistictnt.core

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MultiBombBehaviorTest {
	@Test
	fun rds37IsNoCraterAndClampsHighAltitudeBurstBelowCeiling() {
		val rds = OrdnanceRegistry.RDS37
		assertFalse(rds.opensCrater)
		assertEquals(DetonationMode.AIRBURST, rds.detonationMode)
		assertEquals(150.0, rds.burstHeight)
		assertEquals(BlastProfile.STANDARD, rds.blastProfile)
		assertEquals(DeliveryType.BOMBER_DROP, rds.deliveryType)

		val plan = OrdnanceSpec.detonationPlan(rds, 1.0f)
		assertTrue(plan.airburst)
		assertTrue(plan.noCrater)
		assertEquals(BlastProfile.STANDARD, plan.profile)
		assertEquals(1.6e9f, plan.yieldTnt)

		// Placed on the ground it is a surface burst that digs a crater, at 1.8 m instead of 150 m.
		val placed = OrdnanceSpec.detonationPlan(rds, 1.0f, placed = true)
		assertFalse(placed.airburst)
		assertFalse(placed.noCrater)
		assertEquals(OrdnanceSpec.MOAB_BURST_HEIGHT, OrdnanceSpec.placedBurstHeight(rds, 64.0, 320.0))
		// Bombs that already burst low keep their height when placed.
		assertEquals(1.8, OrdnanceSpec.placedBurstHeight(OrdnanceRegistry.TROCANO, 64.0, 320.0))

		// Plenty of headroom: uses full 150 m airburst.
		assertEquals(150.0, rds.effectiveBurstHeight(surfaceY = 64.0, maxBuildY = 320.0))
		// Tight ceiling (maxBuildY = 180, surfaceY = 64 -> maxBuildY - surfaceY - 10 = 106): clamped below ceiling.
		assertEquals(106.0, rds.effectiveBurstHeight(surfaceY = 64.0, maxBuildY = 180.0))
		// Extreme surface near ceiling: floored at 10.0.
		assertEquals(10.0, rds.effectiveBurstHeight(surfaceY = 315.0, maxBuildY = 320.0))
	}

	@Test
	fun sc500IsContactDiveBombWithoutParachute() {
		val sc500 = OrdnanceRegistry.SC500
		assertEquals(DetonationMode.CONTACT, sc500.detonationMode)
		assertEquals(DeliveryType.DIVE, sc500.deliveryType)
		assertFalse(sc500.supportsParachute)
		assertTrue(sc500.opensCrater)
		assertEquals(BlastProfile.STANDARD, sc500.blastProfile)
		assertEquals(0.0, sc500.effectiveBurstHeight(64.0, 320.0))

		val plan = OrdnanceSpec.detonationPlan(sc500, 1.0f)
		assertFalse(plan.airburst)
		assertFalse(plan.noCrater)
		assertEquals(0.0, plan.burstHeight)
		assertEquals(220.0f, plan.yieldTnt)
	}

	@Test
	fun trocanoIsThermobaricWithOnePointEightMetreAirburst() {
		val trocano = OrdnanceRegistry.TROCANO
		assertEquals(BlastProfile.THERMOBARIC, trocano.blastProfile)
		assertEquals(DetonationMode.AIRBURST, trocano.detonationMode)
		assertEquals(1.8, trocano.burstHeight)
		assertEquals(1.8, trocano.effectiveBurstHeight(64.0, 320.0))
		assertTrue(trocano.opensCrater)
		assertTrue(trocano.supportsParachute)
		assertEquals(DeliveryType.CARGO_DROP, trocano.deliveryType)

		val plan = OrdnanceSpec.detonationPlan(trocano, 1.0f)
		// The fuze fires 1.8 m up, which counts as a surface burst: the full (0.6x) crater is dug.
		assertFalse(plan.airburst)
		assertFalse(plan.noCrater)
		assertEquals(BlastProfile.THERMOBARIC, plan.profile)
		assertEquals(1.8, plan.burstHeight)
		assertEquals(9_500.0f, plan.yieldTnt)
	}

	@Test
	fun detonatorGpsRefreshesWorthForAllFourOrdnanceBlocks() {
		assertEquals(10_400_000_000L, DetonatorGpsMath.refreshedOrdnanceWorth("realistic_tnt:moab"))
		assertEquals(1_600_000_000L, DetonatorGpsMath.refreshedOrdnanceWorth("realistic_tnt:rds37"))
		assertEquals(220L, DetonatorGpsMath.refreshedOrdnanceWorth("realistic_tnt:sc500"))
		assertEquals(9_500L, DetonatorGpsMath.refreshedOrdnanceWorth("realistic_tnt:trocano"))

		assertNull(DetonatorGpsMath.refreshedOrdnanceWorth("minecraft:tnt"))
		assertNull(DetonatorGpsMath.refreshedOrdnanceWorth("realistic_tnt:tnt_x1000"))

		// Legacy helper remains restricted to MOAB for compatibility.
		assertEquals(10_400_000_000L, DetonatorGpsMath.refreshedMoabWorth(DetonatorGpsMath.MOAB_BLOCK_NAME))
		assertNull(DetonatorGpsMath.refreshedMoabWorth("realistic_tnt:rds37"))
	}
}
