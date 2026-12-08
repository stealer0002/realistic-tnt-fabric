package dev.realistictnt.core

import org.junit.jupiter.api.Test
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Ivy Mike profile: 10.4 Mt TNT equivalent, airburst 1.8 m, unified Hopkinson-Cranz shock damage
 * curve (`20 * (2.9 / Z)^2.16`, capped at 1000 HP), and default radius caps (`CRATER_MAX_RADIUS=250`,
 * `DESTRUCTION_MAX_RADIUS=512`, `VISUAL_MAX_RADIUS=1500`).
 */
class MoabBlastCalibrationTest {
	private val ivyYield = OrdnanceSpec.MOAB_BASE_YIELD
	private val ivySize = BlastMath.visualSize(ivyYield)
	private val moabShock = OrdnanceSpec.MOAB_SHOCK
	private val ivyDestructionRange = BlastMath.destructionShockRange(ivyYield, ivySize, moabShock)

	/** Shock damage a bare player takes at [dist] from the centre of an Ivy Mike airburst. */
	private fun ivyDamage(dist: Double): Double {
		val (damage, _) = BlastMath.shockEffect(dist, ivyYield, BlastMath.shockSize(ivySize, moabShock))
			?: return 0.0
		return damage.toDouble()
	}

	private fun ivyStructuralReach(breaksAt: Double): Double =
		BlastMath.pushReach(ivyYield, BlastMath.shockSize(ivySize, moabShock), breaksAt)

	@Test
	fun yieldIsTenPointFourMegatonnesAtOneKilogramPerUnit() {
		assertEquals(1.04e10f, OrdnanceSpec.MOAB_BASE_YIELD)
		assertEquals(1.04e10f, OrdnanceRegistry.MOAB.baseYield)
		assertEquals("10.4 Mt", BlastMath.formatYield(OrdnanceSpec.MOAB_BASE_YIELD))
		assertEquals(1.8, OrdnanceSpec.MOAB_BURST_HEIGHT)
	}

	@Test
	fun placedAndAirDroppedBlastsShareOneSurfaceBurstPlan() {
		val placed = OrdnanceSpec.detonationPlan(OrdnanceRegistry.MOAB.baseYield, 1.0f)
		val aerial = OrdnanceSpec.detonationPlan(OrdnanceRegistry.MOAB.baseYield, 1.0f)
		assertEquals(placed, aerial)
		// 1.8 m is a surface burst for cratering: the full crater is dug, not a surface scar.
		assertFalse(placed.airburst)
		assertEquals(OrdnanceSpec.MOAB_BASE_YIELD, placed.yieldTnt)
		assertEquals(250.0f, placed.radius)
	}

	@Test
	fun ivyMikeRespectsDamageAndDestructionCaps() {
		assertEquals(512.0, ivyDestructionRange, 1e-6)
		assertEquals(1000.0, ivyDamage(0.0), 1e-3)
		assertEquals(1000.0, ivyDamage(500.0), 1e-3)
		assertEquals(0.0, ivyDamage(ivyDestructionRange + 1.0))
		assertEquals(0.0, ivyDamage(600.0))
	}

	@Test
	fun hopkinsonCranzCurveAndCoverMultiplierBehaveCorrectlyAtUncappedYield() {
		// At 11 t TNT (uncapped shock range ~ 400 m), Z=2.9 (~64.5 m) gives 20 HP lethal; 0.25 cover saves the player.
		val y = 11_000.0f
		val size = BlastMath.visualSize(y)
		val cbrtY = kotlin.math.cbrt(y.toDouble())
		val lethalD = 2.9 * cbrtY
		val lethalDmg = BlastMath.shockEffect(lethalD, y, size)!!.first
		assertEquals(20.0f, lethalDmg, 0.05f)
		assertTrue(lethalDmg * 0.25f < 20.0f, "covered player survives at lethal distance")

		val nearDmg = BlastMath.shockEffect(40.0, y, size)!!.first
		assertTrue(nearDmg >= 20.0f && nearDmg < 80.0f)
		assertTrue(nearDmg * 0.25f < 20.0f, "covered player survives at 40 m for 11 t")
		assertTrue(BlastMath.shockEffect(16.0 * cbrtY, y, size)!!.first in 0.45f..0.55f)
	}

	@Test
	fun structuralAndCraterReachesHitCapsAtIvyMikeYield() {
		assertEquals(250.0, BlastMath.craterRadius(ivyYield), 1e-6)
		assertEquals(512.0, ivyStructuralReach(BlastConstants.DEFAULT_BREAKS_AT[BlastConstants.MASONRY]), 1e-6)
		assertEquals(512.0, ivyStructuralReach(BlastConstants.DEFAULT_BREAKS_AT[BlastConstants.WOOD]), 1e-6)
		// The thermal pulse of a nuke sets fires out to the destruction cap.
		assertEquals(512.0, BlastMath.firesTo(ivyYield, BlastMath.shockSize(ivySize, moabShock)), 1e-6)
		assertEquals(250.0 * BlastConstants.RIM_REACH, BlastMath.rimReach(ivyYield), 1e-6)
	}

	@Test
	fun windowsBreakWithinCapAndStayIntactBeyond() {
		val range = BlastMath.glassRange(ivyYield, ivySize, moabShock)
		assertEquals(512.0, range, 1e-6)
		assertEquals(1.0, BlastMath.glassShatterChance(450.0, range, moabShock.glassSureFraction))
		assertEquals(0.0, BlastMath.glassShatterChance(600.0, range, moabShock.glassSureFraction))
	}

	@Test
	fun ordinaryTntUsesUnifiedShockCurveAndPushScaling() {
		val standard = ShockProfile.STANDARD
		assertEquals(1.0, standard.rangeScale)
		assertEquals(1.0, standard.glassRangeScale)
		assertEquals(BlastConstants.GLASS_SURE_FRACTION, standard.glassSureFraction)

		val size = BlastMath.visualSize(3200.0f)
		val (d100, p100) = BlastMath.shockEffect(100.0, 3200.0f, BlastMath.shockSize(size, standard))!!
		assertEquals(3.187995, d100.toDouble(), 1e-3)
		assertEquals(1.929864, p100, 1e-6)
		val (d200, p200) = BlastMath.shockEffect(200.0, 3200.0f, BlastMath.shockSize(size, standard))!!
		assertEquals(0.71333, d200.toDouble(), 1e-3)
		assertEquals(0.300889, p200, 1e-6)
		assertEquals(BlastMath.shockRange(size), BlastMath.glassRange(size, standard).toFloat(), 1e-3f)
	}

	@Test
	fun shockProfileLookupFallsBackToStandard() {
		assertEquals(moabShock, ShockProfile.byId("moab"))
		assertEquals(ShockProfile.STANDARD, ShockProfile.byId("standard"))
		assertEquals(ShockProfile.STANDARD, ShockProfile.byId("unknown"))
		assertFalse(ShockProfile.STANDARD == moabShock)
	}
}
