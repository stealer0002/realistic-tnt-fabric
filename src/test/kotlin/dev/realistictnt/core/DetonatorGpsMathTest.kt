package dev.realistictnt.core

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DetonatorGpsMathTest {
	@Test
	fun staleIvyMikeLinkRefreshesToCurrentYield() {
		// Links made by older versions stored 11000 for the Ivy Mike; the refresh must store the current yield.
		assertNull(DetonatorGpsMath.refreshedMoabWorth("minecraft:tnt"))
		assertNull(DetonatorGpsMath.refreshedMoabWorth("realistic_tnt:tnt_x10"))
		assertEquals(10_400_000_000L, DetonatorGpsMath.refreshedMoabWorth(DetonatorGpsMath.MOAB_BLOCK_NAME))

		val links = DetonatorLinks()
		links.toggle("minecraft:overworld", Int3(0, 64, 0), 11_000L)
		val refreshed = DetonatorGpsMath.refreshedMoabWorth(DetonatorGpsMath.MOAB_BLOCK_NAME)!!
		assertTrue(links.setWorth("minecraft:overworld", Int3(0, 64, 0), refreshed))
		assertEquals(10_400_000_000L, links.worthOf("minecraft:overworld", Int3(0, 64, 0)))
		assertFalse(links.setWorth("minecraft:overworld", Int3(0, 64, 0), refreshed))
	}

	@Test
	fun idleAndOtherDimensionStates() {
		val links = DetonatorLinks()
		assertEquals(
			DetonatorGpsMath.STATE_IDLE,
			DetonatorGpsMath.gpsStateValue(links, "minecraft:overworld", 0.5, 0.5, 0f)
		)

		links.toggle("minecraft:the_nether", Int3(100, 64, 100))
		assertEquals(
			DetonatorGpsMath.STATE_NO_SIGNAL,
			DetonatorGpsMath.gpsStateValue(links, "minecraft:overworld", 0.5, 0.5, 0f)
		)
	}

	@Test
	fun onTargetReturnsHereState() {
		val links = DetonatorLinks()
		links.toggle("minecraft:overworld", Int3(10, 64, 20))
		assertEquals(
			DetonatorGpsMath.STATE_HERE,
			DetonatorGpsMath.gpsStateValue(links, "minecraft:overworld", 10.5, 20.5, 0f)
		)
		assertEquals(
			DetonatorGpsMath.STATE_HERE,
			DetonatorGpsMath.gpsStateValue(links, "minecraft:overworld", 12.0, 21.0, 45f)
		)
	}

	@Test
	fun cardinalAndDiagonalDirectionsMatchPlayerYaw() {
		val links = DetonatorLinks()
		// South (+Z): yaw = 0° (0°=South, 90°=West, 180°=North, 270°=East)
		links.toggle("minecraft:overworld", Int3(0, 64, 50))
		assertEquals(DetonatorGpsMath.STATE_DIR_BASE + 0f, DetonatorGpsMath.gpsStateValue(links, "minecraft:overworld", 0.5, 0.5, 0f))
		assertEquals(DetonatorGpsMath.STATE_DIR_BASE + 12f, DetonatorGpsMath.gpsStateValue(links, "minecraft:overworld", 0.5, 0.5, 90f))
		assertEquals(DetonatorGpsMath.STATE_DIR_BASE + 8f, DetonatorGpsMath.gpsStateValue(links, "minecraft:overworld", 0.5, 0.5, 180f))
		assertEquals(DetonatorGpsMath.STATE_DIR_BASE + 4f, DetonatorGpsMath.gpsStateValue(links, "minecraft:overworld", 0.5, 0.5, 270f))

		// Equivalent negative and wrapped yaw angles (-90° == 270° East, 450° == 90° West)
		assertEquals(DetonatorGpsMath.STATE_DIR_BASE + 4f, DetonatorGpsMath.gpsStateValue(links, "minecraft:overworld", 0.5, 0.5, -90f))
		assertEquals(DetonatorGpsMath.STATE_DIR_BASE + 12f, DetonatorGpsMath.gpsStateValue(links, "minecraft:overworld", 0.5, 0.5, 450f))

		// Diagonals around target at +Z when turning yaw by 45°, 135°, 225°, 315°
		assertEquals(DetonatorGpsMath.STATE_DIR_BASE + 14f, DetonatorGpsMath.gpsStateValue(links, "minecraft:overworld", 0.5, 0.5, 45f))
		assertEquals(DetonatorGpsMath.STATE_DIR_BASE + 10f, DetonatorGpsMath.gpsStateValue(links, "minecraft:overworld", 0.5, 0.5, 135f))
		assertEquals(DetonatorGpsMath.STATE_DIR_BASE + 6f, DetonatorGpsMath.gpsStateValue(links, "minecraft:overworld", 0.5, 0.5, 225f))
		assertEquals(DetonatorGpsMath.STATE_DIR_BASE + 2f, DetonatorGpsMath.gpsStateValue(links, "minecraft:overworld", 0.5, 0.5, 315f))

		// Facing North (yaw=180°), target at East (+X, dx > 0, dz = 0) -> to the player's RIGHT (sector 4)
		val eastLinks = DetonatorLinks()
		eastLinks.toggle("minecraft:overworld", Int3(50, 64, 0))
		assertEquals(DetonatorGpsMath.STATE_DIR_BASE + 4f, DetonatorGpsMath.gpsStateValue(eastLinks, "minecraft:overworld", 0.5, 0.5, 180f))
	}

	@Test
	fun sectorWrapAroundAndNearestSelection() {
		assertEquals(0, DetonatorGpsMath.directionSector(0.0))
		assertEquals(0, DetonatorGpsMath.directionSector(0.9999))
		assertEquals(0, DetonatorGpsMath.directionSector(0.97))
		assertEquals(15, DetonatorGpsMath.directionSector(0.96))

		val links = DetonatorLinks()
		val farTarget = Int3(500, 64, 0)
		val nearTarget = Int3(0, 64, 20)
		links.toggle("minecraft:overworld", farTarget)
		links.toggle("minecraft:overworld", nearTarget)
		links.toggle("minecraft:the_nether", Int3(0, 64, 1))

		assertEquals(nearTarget, DetonatorGpsMath.nearestInDimension(links, "minecraft:overworld", 0.5, 0.5))
		assertNull(DetonatorGpsMath.nearestInDimension(links, "minecraft:the_end", 0.5, 0.5))
		// Facing South (yaw=0°), nearest target is straight ahead (+Z) -> sector 0
		assertEquals(DetonatorGpsMath.STATE_DIR_BASE + 0f, DetonatorGpsMath.gpsStateValue(links, "minecraft:overworld", 0.5, 0.5, 0f))
	}

	@Test
	fun dangerTiersMatchLethalCautionAndSeismicZones() {
		val links = DetonatorLinks()
		assertEquals(
			DetonatorGpsMath.DANGER_IDLE,
			DetonatorGpsMath.dangerStateValue(links, "minecraft:overworld", 0.5, 64.5, 0.5)
		)

		links.toggle("minecraft:the_nether", Int3(0, 64, 0), 1_000_000L)
		assertEquals(
			DetonatorGpsMath.DANGER_NO_SIGNAL,
			DetonatorGpsMath.dangerStateValue(links, "minecraft:overworld", 0.5, 64.5, 0.5)
		)

		// 1,000,000 TNT: crater=45.0, rimReach=69.75, destructionShockRange capped at 512.0
		links.toggle("minecraft:overworld", Int3(0, 64, 0), 1_000_000L)
		assertEquals(
			DetonatorGpsMath.DANGER_LETHAL,
			DetonatorGpsMath.dangerStateValue(links, "minecraft:overworld", 200.5, 64.5, 0.5)
		)
		assertEquals(
			DetonatorGpsMath.DANGER_SAFE_SEISMIC,
			DetonatorGpsMath.dangerStateValue(links, "minecraft:overworld", 520.5, 64.5, 0.5)
		)
		// 3D vertical distance also shifts into safe seismic zone beyond destruction cap (512 m)
		assertEquals(
			DetonatorGpsMath.DANGER_SAFE_SEISMIC,
			DetonatorGpsMath.dangerStateValue(links, "minecraft:overworld", 0.5, 590.5, 0.5)
		)

		// 1,000 TNT (size = 48.0, shockRange = 180.0): lethal -> caution -> safe
		assertEquals(DetonatorGpsMath.DANGER_LETHAL, DetonatorGpsMath.dangerForTarget(25.0, 1_000L))
		assertEquals(DetonatorGpsMath.DANGER_CAUTION, DetonatorGpsMath.dangerForTarget(155.0, 1_000L))
		assertEquals(DetonatorGpsMath.DANGER_SAFE_SEISMIC, DetonatorGpsMath.dangerForTarget(185.0, 1_000L))

		// Vanilla TNT (yield = 1, crater = 4.5, crater*1.1 = 4.95, shockRange = 18.0)
		assertEquals(DetonatorGpsMath.DANGER_LETHAL, DetonatorGpsMath.dangerForTarget(3.0, 1L))
		assertEquals(DetonatorGpsMath.DANGER_CAUTION, DetonatorGpsMath.dangerForTarget(7.0, 1L))
		assertEquals(DetonatorGpsMath.DANGER_SAFE_SEISMIC, DetonatorGpsMath.dangerForTarget(20.0, 1L))
	}

	@Test
	fun dangerPicksWorstTierAcrossMultipleLinkedTntsAndRoundTripsWorth() {
		val links = DetonatorLinks()
		links.toggle("minecraft:overworld", Int3(0, 64, 0), 10L)
		links.toggle("minecraft:overworld", Int3(450, 64, 0), 1_000_000L)

		// At (0, 64, 0): 10 TNT is near -> LETHAL even though 1M TNT is 450m away
		assertEquals(
			DetonatorGpsMath.DANGER_LETHAL,
			DetonatorGpsMath.dangerStateValue(links, "minecraft:overworld", 0.5, 64.5, 0.5)
		)
		// At (200, 64, 0): 10 TNT is 200m away (SAFE), 1M TNT is 250m away -> LETHAL
		assertEquals(
			DetonatorGpsMath.DANGER_LETHAL,
			DetonatorGpsMath.dangerStateValue(links, "minecraft:overworld", 200.5, 64.5, 0.5)
		)
		// Round-trip via raw maps preserves yields
		val decoded = DetonatorLinks.fromRawMap(links.byDimension(), links.worthsByDimension())
		assertEquals(10L, decoded.worthOf("minecraft:overworld", Int3(0, 64, 0)))
		assertEquals(1_000_000L, decoded.worthOf("minecraft:overworld", Int3(450, 64, 0)))
		// Missing worths defaults cleanly to 1L
		val fallbackDecoded = DetonatorLinks.fromRawMap(links.byDimension(), null)
		assertEquals(1L, fallbackDecoded.worthOf("minecraft:overworld", Int3(450, 64, 0)))
	}

	@Test
	fun hardDifficultyAndLowHealthEscalateYellowToLethal() {
		val links = DetonatorLinks()
		links.toggle("minecraft:overworld", Int3(0, 64, 0), 1_000L)
		// 75 m from 1,000 TNT is outside the crater rim (45 * 1.55 = 69.75 m), so only the shock counts.
		val x = 75.5
		fun at(health: Float, difficulty: DetonatorGpsMath.DifficultyScale) =
			DetonatorGpsMath.assessDanger(links, "minecraft:overworld", x, 64.5, 0.5, effectiveHealth = health, difficulty = difficulty)
		val normal20 = at(20.0f, DetonatorGpsMath.DifficultyScale.NORMAL)
		val hard20 = at(20.0f, DetonatorGpsMath.DifficultyScale.HARD)
		assertFalse(normal20.inCraterOrRim)
		assertEquals(DetonatorGpsMath.DANGER_CAUTION, normal20.tier)
		assertTrue(hard20.estimatedDamage > normal20.estimatedDamage)
		// Pick a health whose lethal limit falls between the Normal and Hard estimates.
		val limit = (normal20.estimatedDamage + hard20.estimatedDamage) / 2.0f
		val health = limit + 3.0f
		assertEquals(limit, DetonatorGpsMath.lethalThresholdForHealth(health), 1e-4f)
		assertEquals(DetonatorGpsMath.DANGER_CAUTION, at(health, DetonatorGpsMath.DifficultyScale.NORMAL).tier)
		assertEquals(DetonatorGpsMath.DANGER_LETHAL, at(health, DetonatorGpsMath.DifficultyScale.HARD).tier)
		// Badly injured -> LETHAL on Normal too.
		assertEquals(DetonatorGpsMath.DANGER_LETHAL, at(1.0f, DetonatorGpsMath.DifficultyScale.NORMAL).tier)
	}

	@Test
	fun launchFallDamageAndCraterRimAndFireAreAccounted() {
		// Vertical launch vy = 2.6 produces lethal fall height (> 20 HP fall damage)
		val fallDmg = DetonatorGpsMath.estimateFallDamageFromVy(2.6)
		assertTrue(fallDmg >= 16.0f, "Expected high vertical launch fall damage >= 16, got $fallDmg")

		// Standing inside crater/rim reach (1,000,000 TNT -> crater=45, rim=69.75) forces LETHAL even with high HP
		val rimLinks = DetonatorLinks()
		rimLinks.toggle("minecraft:overworld", Int3(0, 64, 0), 1_000_000L)
		val rimAssessment = DetonatorGpsMath.assessDanger(
			rimLinks, "minecraft:overworld", 60.5, 64.5, 0.5,
			effectiveHealth = 40.0f,
			difficulty = DetonatorGpsMath.DifficultyScale.NORMAL,
		)
		assertTrue(rimAssessment.inCraterOrRim)
		assertEquals(DetonatorGpsMath.DANGER_LETHAL, rimAssessment.tier)
		assertTrue(rimAssessment.extraDistForCaution > 0.0)
		assertTrue(rimAssessment.extraDistForSafe >= rimAssessment.extraDistForCaution)
	}

	@Test
	fun multiTntMergesAndAccumulatesAndRetreatDistancesReachExpectedZones() {
		// Two 1,000-TNT piles 94m apart (too far to merge) both hit a player at x=0; their damage adds up -> LETHAL
		val links = DetonatorLinks()
		links.toggle("minecraft:overworld", Int3(-47, 64, 0), 1_000L)
		links.toggle("minecraft:overworld", Int3(47, 64, 0), 1_000L)
		val multi = DetonatorGpsMath.assessDanger(links, "minecraft:overworld", 0.5, 64.5, 0.5)
		val one = DetonatorLinks().apply { toggle("minecraft:overworld", Int3(-47, 64, 0), 1_000L) }
		val single47 = DetonatorGpsMath.assessDanger(one, "minecraft:overworld", 0.5, 64.5, 0.5)
		assertEquals(2, DetonatorGpsMath.mergeLinkedTargets(links, "minecraft:overworld").size)
		assertTrue(multi.estimatedDamage >= 16.0f, "Expected summed damage >= 16, got ${multi.estimatedDamage}")
		assertTrue(multi.estimatedDamage > single47.estimatedDamage * 1.9f)
		assertEquals(DetonatorGpsMath.DANGER_LETHAL, multi.tier)

		// Touching TNTs (<= 1.5m apart) do not double-count yield
		val touching = DetonatorLinks()
		touching.toggle("minecraft:overworld", Int3(0, 64, 0), 1_000L)
		touching.toggle("minecraft:overworld", Int3(1, 64, 0), 1_000L)
		val merged = DetonatorGpsMath.mergeLinkedTargets(touching, "minecraft:overworld")
		assertEquals(1, merged.size)
		assertEquals(1_000.0f, merged[0].yieldTnt)

		// Retreat distance drops tier out of LETHAL -> CAUTION -> SAFE
		val single = DetonatorLinks()
		single.toggle("minecraft:overworld", Int3(0, 64, 0), 1_000L)
		val inside = DetonatorGpsMath.assessDanger(single, "minecraft:overworld", 25.5, 64.5, 0.5)
		assertEquals(DetonatorGpsMath.DANGER_LETHAL, inside.tier)
		val afterYellowStep = DetonatorGpsMath.assessDanger(
			single,
			"minecraft:overworld",
			25.5 + inside.extraDistForCaution,
			64.5,
			0.5,
		)
		assertFalse(afterYellowStep.tier >= DetonatorGpsMath.DANGER_LETHAL, "Retreat +${inside.extraDistForCaution}m should exit LETHAL")
		val afterSafeStep = DetonatorGpsMath.assessDanger(
			single,
			"minecraft:overworld",
			25.5 + inside.extraDistForSafe,
			64.5,
			0.5,
		)
		assertEquals(DetonatorGpsMath.DANGER_SAFE_SEISMIC, afterSafeStep.tier)
	}

	@Test
	fun maxYieldDangerAssessmentHasNoOverflow() {
		val links = DetonatorLinks()
		links.toggle("minecraft:overworld", Int3(0, 64, 0), BlastConstants.COMMAND_MAX_YIELD)
		val inside = DetonatorGpsMath.assessDanger(links, "minecraft:overworld", 400.5, 64.5, 0.5)
		assertEquals(DetonatorGpsMath.DANGER_LETHAL, inside.tier)
		// Float yields carry MAX_YIELD (5.0e10f) as 49,999,998,976 kg, so allow 1 Mt of slack here.
		assertTrue(kotlin.math.abs(BlastConstants.COMMAND_MAX_YIELD - inside.combinedYield) <= 1_000_000L)
		assertTrue(inside.estimatedDamage.isFinite() && inside.extraDistForSafe.isFinite())
		assertTrue(inside.extraDistForSafe > 100.0)

		val outside = DetonatorGpsMath.assessDanger(links, "minecraft:overworld", 520.5, 64.5, 0.5)
		assertEquals(DetonatorGpsMath.DANGER_SAFE_SEISMIC, outside.tier)
	}

	@Test
	fun thermobaricProfileShrinksCraterAndAddsFireInSafeRadius() {
		val y = 1_000f
		val t = BlastConfig.get()
		val std = BlastProfile.STANDARD
		val tb = BlastProfile.THERMOBARIC
		assertTrue(BlastMath.rimReach(y, t, tb) < BlastMath.rimReach(y, t, std))
		val size = BlastMath.visualSize(y, t)
		assertTrue(BlastMath.firesTo(y, size, t, tb) > BlastMath.firesTo(y, size, t, std))
		// Default argument keeps the STANDARD golden behaviour.
		assertEquals(
			DetonatorGpsMath.safeRadiusForBlast(y, t, std),
			DetonatorGpsMath.safeRadiusForBlast(y, t),
		)
		assertEquals(
			DetonatorGpsMath.dangerForTarget(25.0, 1_000L),
			DetonatorGpsMath.dangerForTarget(25.0, 1_000L, profile = std),
		)
		// Fire reach grows and the crater shrinks, so the envelope never drops below the fire reach.
		assertTrue(DetonatorGpsMath.safeRadiusForBlast(y, t, tb) >= BlastMath.firesTo(y, size, t, tb) + 2.0)
	}

	@Test
	fun thermobaricLinkedTargetUsesItsOwnMergeReach() {
		val t = BlastConfig.get()
		val y = 1_000f
		val stdReach = BlastMath.craterRadius(y, t) + 6.0
		val tbReach = BlastMath.craterRadius(y, t, BlastProfile.THERMOBARIC) + 6.0
		assertTrue(tbReach < stdReach)
		val gap = ((tbReach + stdReach) / 2.0).toInt()
		assertTrue(gap > tbReach && gap < stdReach, "gap $gap must fall between $tbReach and $stdReach")

		val links = DetonatorLinks()
		links.toggle("minecraft:overworld", Int3(0, 64, 0), 1_000L)
		links.toggle("minecraft:overworld", Int3(gap, 64, 0), 1_000L)

		assertEquals(1, DetonatorGpsMath.mergeLinkedTargets(links, "minecraft:overworld").size)
		val thermo = DetonatorGpsMath.mergeLinkedTargets(links, "minecraft:overworld", profileOf = { BlastProfile.THERMOBARIC })
		assertEquals(2, thermo.size)
		assertTrue(thermo.all { it.profile == BlastProfile.THERMOBARIC })

		// Mixed profiles never merge, matching the engine's profile check.
		val mixed = DetonatorGpsMath.mergeLinkedTargets(
			links,
			"minecraft:overworld",
			profileOf = { if (it.x == 0) BlastProfile.THERMOBARIC else BlastProfile.STANDARD },
		)
		assertEquals(2, mixed.size)
	}

	@Test
	fun assessDangerThreadsProfileThroughHud() {
		assertEquals(BlastProfile.THERMOBARIC, DetonatorGpsMath.profileForBlock("realistic_tnt:trocano"))
		assertEquals(BlastProfile.STANDARD, DetonatorGpsMath.profileForBlock("minecraft:tnt"))
		val links = DetonatorLinks()
		links.toggle("minecraft:overworld", Int3(0, 64, 0), 1_000L)
		val std = DetonatorGpsMath.assessDanger(links, "minecraft:overworld", 0.5, 64.5, 0.5)
		val tb = DetonatorGpsMath.assessDanger(
			links, "minecraft:overworld", 0.5, 64.5, 0.5,
			profileOf = { BlastProfile.THERMOBARIC },
		)
		assertTrue(tb.extraDistForSafe >= std.extraDistForSafe)
		// Only thermobaric blasts set fires, so only they raise the HUD fire hazard.
		assertFalse(std.fireHazard)
		assertTrue(tb.fireHazard)
	}

	@Test
	fun hudFireReachIsZeroForStandardBlasts() {
		val t = Tuning()
		val y = 9_500.0f
		val size = BlastMath.visualSize(y, t)
		assertEquals(0.0, BlastMath.firesTo(y, size, t, BlastProfile.STANDARD))
		assertTrue(BlastMath.firesTo(y, size, t, BlastProfile.THERMOBARIC) > 0.0)
		val links = DetonatorLinks()
		links.toggle("minecraft:overworld", Int3(0, 64, 0), 9_500L)
		val x = BlastMath.firesTo(y, size, t, BlastProfile.THERMOBARIC) - 5.0
		val std = DetonatorGpsMath.assessDanger(links, "minecraft:overworld", x, 64.5, 0.5, tuning = t)
		val tb = DetonatorGpsMath.assessDanger(
			links, "minecraft:overworld", x, 64.5, 0.5, tuning = t,
			profileOf = { BlastProfile.THERMOBARIC },
		)
		assertFalse(std.fireHazard)
		assertTrue(tb.fireHazard)
		// FIRE=false disables the Trocano fire hazard too.
		val off = DetonatorGpsMath.assessDanger(
			links, "minecraft:overworld", x, 64.5, 0.5, tuning = t.copy(fire = false),
			profileOf = { BlastProfile.THERMOBARIC },
		)
		assertFalse(off.fireHazard)
	}
}
