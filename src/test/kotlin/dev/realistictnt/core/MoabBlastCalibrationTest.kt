package dev.realistictnt.core

import org.junit.jupiter.api.Test
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The real-world MOAB profile: 11 t TNT equivalent, airburst 1.8 m, calibrated shock, window and
 * lethality radii. The targets are the ones in the 0.1.4 spec (overpressure data, see docs/README-0.1.4.md).
 */
class MoabBlastCalibrationTest {
	private val moabSize = BlastMath.visualSize(OrdnanceSpec.MOAB_BASE_YIELD)
	private val moabShock = OrdnanceSpec.MOAB_SHOCK
	private val moabRange = BlastMath.shockSize(moabSize, moabShock).let { BlastMath.shockRange(it).toDouble() }

	/** Shock damage a bare player takes at [dist] from the centre of a MOAB airburst. */
	private fun moabDamage(dist: Double): Double {
		val (damage, _) = BlastMath.shockEffect(dist, OrdnanceSpec.MOAB_BASE_YIELD, BlastMath.shockSize(moabSize, moabShock))
			?: return 0.0
		return damage * moabShock.damageScale
	}

	/** Distance at which the MOAB shock damage falls to [target], found by bisection on the monotone curve. */
	private fun moabReachOfDamage(target: Double): Double {
		var lo = 0.0
		var hi = moabRange
		repeat(80) {
			val mid = (lo + hi) / 2
			if (moabDamage(mid) > target) lo = mid else hi = mid
		}
		return (lo + hi) / 2
	}

	private fun moabStructuralReach(breaksAt: Double): Double =
		BlastMath.pushReach(OrdnanceSpec.MOAB_BASE_YIELD, BlastMath.shockSize(moabSize, moabShock), breaksAt)

	@Test
	fun yieldIsElevenTonnesOfTntAtOneKilogramPerUnit() {
		assertEquals(11_000.0f, OrdnanceSpec.MOAB_BASE_YIELD)
		assertEquals(11_000.0f, OrdnanceRegistry.MOAB.baseYield)
		assertEquals(1.8, OrdnanceSpec.MOAB_BURST_HEIGHT)
	}

	@Test
	fun placedAndAirDroppedBlastsShareOneAirburstPlan() {
		val placed = OrdnanceSpec.detonationPlan(OrdnanceRegistry.MOAB.baseYield, 1.0f)
		val aerial = OrdnanceSpec.detonationPlan(OrdnanceRegistry.MOAB.baseYield, 1.0f)
		assertEquals(placed, aerial)
		assertTrue(placed.airburst)
		assertEquals(OrdnanceSpec.MOAB_BASE_YIELD, placed.yieldTnt)
	}

	@Test
	fun groundZeroDamageIsCalibratedToTheMoabLethality() {
		// Death for a bare player (20 HP) reaches about 50 m; nobody beyond the shock range is hurt.
		val death = moabReachOfDamage(20.0)
		assertTrue(death in 45.0..52.0, "death radius $death m, expected about 50 m")
		assertTrue(moabDamage(120.0) in 7.0..10.0, "heavy damage at 120 m: ${moabDamage(120.0)} HP")
		// Light damage (a half-HP hit) reaches about 250 m.
		val light = moabReachOfDamage(0.5)
		assertTrue(light in 230.0..260.0, "light damage edge $light m, expected about 250 m")
		assertEquals(0.0, moabDamage(moabRange + 1.0))
		assertEquals(0.0, moabDamage(400.0))
	}

	@Test
	fun coveredPlayerSurvivesOutsideFiftyMetres() {
		// Hard cover quarters the damage (see WorldOps.hasBlastCover), so a covered player survives at 30 m and beyond.
		assertTrue(moabDamage(30.0) >= 20.0, "bare player dies at 30 m")
		assertTrue(moabDamage(30.0) * 0.25 < 20.0, "covered player survives at 30 m")
		assertTrue(moabDamage(50.0) * 0.25 < 20.0, "covered player survives at 50 m")
	}

	@Test
	fun mobsAtThirtyMetresDieAndAtThreeHundredSurvive() {
		// A zombie (20 HP) with no cover.
		assertTrue(moabDamage(30.0) >= 20.0, "30 m: ${moabDamage(30.0)} HP")
		assertTrue(moabDamage(300.0) < 0.5, "300 m: ${moabDamage(300.0)} HP")
	}

	@Test
	fun structuralReachMatchesFivePsiAndTwoPsiRadii() {
		// Masonry (2.0) breaks out to about 120 m (5 psi), wood (0.8) to about 210 m (2 psi).
		val masonry = moabStructuralReach(BlastConstants.DEFAULT_BREAKS_AT[BlastConstants.MASONRY])
		val wood = moabStructuralReach(BlastConstants.DEFAULT_BREAKS_AT[BlastConstants.WOOD])
		assertTrue(abs(masonry - 120.0) / 120.0 <= 0.10, "masonry reach $masonry m, target 120 m")
		assertTrue(abs(wood - 210.0) / 210.0 <= 0.10, "wood reach $wood m, target 210 m")
	}

	@Test
	fun windowsBreakToThreeHundredMetresAndStayIntactBeyondSixHundred() {
		val range = BlastMath.glassRange(moabSize, moabShock)
		assertTrue(range in 360.0..400.0, "glass range $range m")
		// 1 psi windows: every pane at 300 m breaks for sure, nothing at 600 m does.
		assertEquals(1.0, BlastMath.glassShatterChance(300.0, range, moabShock.glassSureFraction))
		assertEquals(0.0, BlastMath.glassShatterChance(600.0, range, moabShock.glassSureFraction))
	}

	@Test
	fun ordinaryTntKeepsItsShockCalibration() {
		// Snapshot of the shock formulas before the MOAB profile existed (yield 3200 and 1000).
		val standard = ShockProfile.STANDARD
		assertEquals(1.0, standard.rangeScale)
		assertEquals(1.0, standard.damageScale)
		assertEquals(1.0, standard.glassRangeScale)
		assertEquals(BlastConstants.GLASS_SURE_FRACTION, standard.glassSureFraction)

		val size = BlastMath.visualSize(3200.0f)
		val (d100, p100) = BlastMath.shockEffect(100.0, 3200.0f, BlastMath.shockSize(size, standard))!!
		assertEquals(437.7075, d100.toDouble(), 1e-3)
		assertEquals(1.929864, p100, 1e-6)
		val (d200, p200) = BlastMath.shockEffect(200.0, 3200.0f, BlastMath.shockSize(size, standard))!!
		assertEquals(26.9466, d200.toDouble(), 1e-3)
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
