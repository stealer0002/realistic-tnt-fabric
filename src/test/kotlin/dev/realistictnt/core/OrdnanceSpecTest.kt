package dev.realistictnt.core

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OrdnanceSpecTest {
	@Test
	fun registryContainsMoabAndAssemblyRecipes() {
		assertTrue(OrdnanceRegistry.ALL.isNotEmpty())
		val moab = OrdnanceRegistry.ALL.first()
		assertEquals("moab", moab.id)
		assertEquals("IVY MIKE", moab.code)
		assertEquals("Ivy Mike", moab.displayName)
		assertEquals("Test device · Surface burst", moab.subtitle)
		// Ivy Mike was a fixed test device fired on the ground: no aircraft, no parachute, no siren.
		assertEquals(DeliveryType.SURFACE_SHOT, moab.deliveryType)
		assertEquals(DetonationMode.CONTACT, moab.detonationMode)
		assertFalse(moab.supportsParachute)
		assertNull(moab.sounds.warningSirenSoundId)
		val plan = OrdnanceSpec.detonationPlan(moab, 1.0f)
		assertFalse(plan.airburst)
		assertFalse(plan.noCrater)
		assertEquals(0.0, plan.burstHeight)
		assertEquals(1.04e10f, moab.baseYield)
		assertTrue(moab.warningBadge)
		assertEquals("K", moab.defaultKeyLabel)

		assertEquals(moab, OrdnanceRegistry.byId("moab"))
		assertNull(OrdnanceRegistry.byId("unknown_bomb"))
		assertEquals(moab, OrdnanceRegistry.resolveOrDefault("unknown_bomb"))

		val moabRecipe = OrdnanceRegistry.recipeById("moab")
		assertNotNull(moabRecipe)
		assertEquals("realistic_tnt:moab", moabRecipe.outputItemId)
		assertTrue("10.4 Mt" in moabRecipe.summary, moabRecipe.summary)
		assertEquals(4, moabRecipe.ingredients.size)
		assertEquals(IngredientSpec("minecraft:iron_block", 4), moabRecipe.ingredients[0])
		assertEquals(IngredientSpec("realistic_tnt:tnt_x1000", 2), moabRecipe.ingredients[1])
		assertEquals(IngredientSpec("minecraft:redstone_block", 4), moabRecipe.ingredients[2])
		assertEquals(IngredientSpec("realistic_tnt:detonator", 1), moabRecipe.ingredients[3])

		val remoteRecipe = OrdnanceRegistry.recipeById("tactical_remote")
		assertNotNull(remoteRecipe)
		assertEquals("realistic_tnt:tactical_remote", remoteRecipe.outputItemId)
		assertEquals(4, remoteRecipe.ingredients.size)
		assertEquals(IngredientSpec("minecraft:iron_block", 2), remoteRecipe.ingredients[0])
		assertEquals(IngredientSpec("minecraft:compass", 1), remoteRecipe.ingredients[1])
		assertEquals(IngredientSpec("minecraft:redstone_block", 2), remoteRecipe.ingredients[2])
		assertEquals(IngredientSpec("realistic_tnt:detonator", 1), remoteRecipe.ingredients[3])
	}

	@Test
	fun everyOrdnanceEntryIsCompleteAndWithinBounds() {
		assertEquals(listOf("moab", "rds37", "sc500", "trocano", "castle_bravo", "gbu43", "mk16"), OrdnanceRegistry.ALL.map { it.id })
		for (entry in OrdnanceRegistry.ALL) {
			assertTrue(entry.country.isNotBlank(), "blank country for ${entry.id}")
			assertTrue(entry.countryLabel.isNotBlank(), "blank countryLabel for ${entry.id}")
			assertTrue(entry.cardTexture.startsWith("textures/gui/") && entry.cardTexture.endsWith(".png"), "bad cardTexture for ${entry.id}: ${entry.cardTexture}")
			assertNotNull(entry.flagTexture, "missing flagTexture for ${entry.id}")
			assertTrue(entry.flagTexture.startsWith("textures/gui/") && entry.flagTexture.endsWith(".png"), "bad flagTexture for ${entry.id}")
			val recipe = OrdnanceRegistry.recipeById(entry.id)
			assertNotNull(recipe, "missing assembly recipe for ${entry.id}")
			assertEquals(entry.blockId, recipe.outputItemId)
			assertTrue(recipe.ingredients.isNotEmpty(), "empty recipe for ${entry.id}")

			val countryAnthem = CountryAnthems.soundIdFor(entry.country)
			// Newer bombs may carry an era recording of their country's anthem (anthem.us_1954, ...).
			val anthem = entry.sounds.anthemSoundId
			assertNotNull(countryAnthem)
			assertNotNull(anthem)
			assertTrue(anthem == countryAnthem || anthem.startsWith(countryAnthem + "_"), "anthem mismatch for ${entry.id}: $anthem")
			assertNotNull(countryAnthem, "no anthem for ${entry.id} (${entry.country})")

			assertTrue(entry.baseYield > 0.0f && entry.baseYield <= BlastConstants.MAX_YIELD, "baseYield out of range for ${entry.id}")
			assertTrue(entry.minPowerMult > 0.0f && entry.minPowerMult <= 1.0f, "minPowerMult out of range for ${entry.id}")
			assertTrue(entry.maxPowerMult >= 1.0f, "maxPowerMult < 1 for ${entry.id}")
			assertTrue(entry.minPowerMult <= entry.maxPowerMult, "inverted powerMult bounds for ${entry.id}")
			assertEquals(entry, OrdnanceRegistry.byId(entry.id))
			assertEquals(entry, OrdnanceRegistry.byBlockId(entry.blockId))

			assertEquals(
				(entry.baseYield * entry.minPowerMult).coerceAtMost(BlastConstants.MAX_YIELD),
				OrdnanceSpec.effectiveYield(entry, 0.01f),
			)
			assertEquals(
				(entry.baseYield * entry.maxPowerMult).coerceAtMost(BlastConstants.MAX_YIELD),
				OrdnanceSpec.effectiveYield(entry, 99.0f),
			)
			assertEquals(
				entry.baseYield.coerceAtMost(BlastConstants.MAX_YIELD),
				OrdnanceSpec.effectiveYield(entry, Float.NaN),
			)
		}
		assertEquals("US", OrdnanceRegistry.MOAB.country)
		assertEquals("realistic_tnt:anthem.us", CountryAnthems.soundIdFor("US"))
		assertEquals("realistic_tnt:anthem.su", CountryAnthems.soundIdFor("SU"))
		assertEquals("realistic_tnt:anthem.de", CountryAnthems.soundIdFor("DE"))
		assertEquals("realistic_tnt:anthem.br", CountryAnthems.soundIdFor("BR"))
		assertNull(CountryAnthems.soundIdFor("XX"))
	}

	@Test
	fun tacticalRemoteStateRoundTripsAndSanitizesAllOrdnance() {
		for (entry in OrdnanceRegistry.ALL) {
			val base = TacticalRemoteState(
				selectedId = entry.id,
				parachute = true,
				siren = entry.sounds.warningSirenSoundId != null,
				powerMult = 1.0f,
				dropSpeed = 1.2f,
				dropAltitude = 110,
				strikeRange = 200,
				cooldownTicks = 40,
			).sanitized()
			assertEquals(entry.id, base.selectedId)
			assertEquals(entry.supportsParachute, base.parachute)
			assertEquals(1.0f, base.powerMult)
			assertEquals(OrdnanceSpec.effectiveYield(entry, 1.0f), base.effectiveYield())

			val belowMin = TacticalRemoteState(selectedId = entry.id, powerMult = 0.05f, parachute = true).sanitized()
			assertEquals(entry.minPowerMult, belowMin.powerMult)
			assertEquals(entry.supportsParachute, belowMin.parachute)

			val aboveMax = TacticalRemoteState(selectedId = entry.id, powerMult = 9.9f).sanitized()
			assertEquals(entry.maxPowerMult, aboveMax.powerMult)
		}
		assertEquals("rds37", OrdnanceRegistry.next("moab").id)
		assertEquals("sc500", OrdnanceRegistry.next("rds37").id)
		assertEquals("trocano", OrdnanceRegistry.next("sc500").id)
		assertEquals("castle_bravo", OrdnanceRegistry.next("trocano").id)
		assertEquals("gbu43", OrdnanceRegistry.next("castle_bravo").id)
		assertEquals("mk16", OrdnanceRegistry.next("gbu43").id)
		assertEquals("moab", OrdnanceRegistry.next("mk16").id)
		assertEquals("mk16", OrdnanceRegistry.prev("moab").id)
	}

	@Test
	fun effectiveYieldScalesAndClamps() {
		assertEquals(3200.0f, OrdnanceSpec.effectiveYield(3200.0f, 1.0f))
		assertEquals(1600.0f, OrdnanceSpec.effectiveYield(3200.0f, 0.1f))
		assertEquals(12800.0f, OrdnanceSpec.effectiveYield(3200.0f, 10.0f))
		assertEquals(3200.0f, OrdnanceSpec.effectiveYield(3200.0f, Float.NaN))
		assertEquals(BlastConstants.MAX_YIELD, OrdnanceSpec.effectiveYield(BlastConstants.MAX_YIELD, 4.0f))
	}

	@Test
	fun tacticalRemoteStateSanitizedClampsAndFallsBack() {
		val defaults = TacticalRemoteState().sanitized()
		assertEquals("moab", defaults.selectedId)
		assertTrue(defaults.airburst)
		// The default bomb is the Ivy Mike, a surface shot with no parachute.
		assertFalse(defaults.parachute)
		assertTrue(TacticalRemoteState(selectedId = "rds37").sanitized().parachute)
		assertTrue(defaults.siren)
		assertEquals(1.0f, defaults.powerMult)
		assertEquals(10, defaults.burstHeight)
		assertEquals(1.0f, defaults.dropSpeed)
		assertEquals(96, defaults.dropAltitude)
		assertEquals(192, defaults.strikeRange)
		assertEquals(20, defaults.cooldownTicks)

		val clamped = TacticalRemoteState(
			selectedId = "invalid_id",
			airburst = false,
			parachute = false,
			siren = false,
			powerMult = 9.5f,
			burstHeight = 99,
			dropSpeed = 0.05f,
			dropAltitude = 500,
			strikeRange = 999,
			cooldownTicks = 999,
		).sanitized()
		assertEquals("moab", clamped.selectedId)
		assertFalse(clamped.airburst)
		assertFalse(clamped.parachute)
		assertFalse(clamped.siren)
		assertEquals(4.0f, clamped.powerMult)
		assertEquals(24, clamped.burstHeight)
		assertEquals(0.5f, clamped.dropSpeed)
		assertEquals(160, clamped.dropAltitude)
		assertEquals(320, clamped.strikeRange)
		assertEquals(200, clamped.cooldownTicks)

		val lowClamped = TacticalRemoteState(
			powerMult = Float.NaN,
			burstHeight = -5,
			dropSpeed = Float.POSITIVE_INFINITY,
			dropAltitude = 10,
			strikeRange = 16,
			cooldownTicks = -10,
		).sanitized()
		assertEquals(1.0f, lowClamped.powerMult)
		assertEquals(0, lowClamped.burstHeight)
		assertEquals(1.0f, lowClamped.dropSpeed)
		assertEquals(32, lowClamped.dropAltitude)
		assertEquals(64, lowClamped.strikeRange)
		assertEquals(0, lowClamped.cooldownTicks)

		val exactBounds = TacticalRemoteState(
			dropAltitude = 32,
			strikeRange = 64,
			cooldownTicks = 0,
		).sanitized()
		assertEquals(32, exactBounds.dropAltitude)
		assertEquals(64, exactBounds.strikeRange)
		assertEquals(0, exactBounds.cooldownTicks)

		val maxBounds = TacticalRemoteState(
			dropAltitude = 160,
			strikeRange = 320,
			cooldownTicks = 200,
		).sanitized()
		assertEquals(160, maxBounds.dropAltitude)
		assertEquals(320, maxBounds.strikeRange)
		assertEquals(200, maxBounds.cooldownTicks)
	}

	@Test
	fun moabMultiblockOffsetsMatchFacingSteps() {
		val north = OrdnanceSpec.moabMultiblockOffsets(0, -1)
		assertEquals(Int2(0, -1), north.nose)
		assertEquals(Int2(0, 0), north.core)
		assertEquals(Int2(0, 1), north.tail)

		val east = OrdnanceSpec.moabMultiblockOffsets(1, 0)
		assertEquals(Int2(1, 0), east.nose)
		assertEquals(Int2(0, 0), east.core)
		assertEquals(Int2(-1, 0), east.tail)
	}

	@Test
	fun fallSpeedPerTickRespectsParachuteAndDropSpeedMultiplier() {
		assertEquals(0.42, OrdnanceSpec.fallSpeedPerTick(parachute = true, dropSpeedMult = 1.0f), 1e-6)
		assertEquals(1.35, OrdnanceSpec.fallSpeedPerTick(parachute = false, dropSpeedMult = 1.0f), 1e-6)
		assertEquals(0.42 * 0.5, OrdnanceSpec.fallSpeedPerTick(parachute = true, dropSpeedMult = 0.1f), 1e-6)
		assertEquals(1.35 * 2.0, OrdnanceSpec.fallSpeedPerTick(parachute = false, dropSpeedMult = 5.0f), 1e-6)
		assertEquals(0.42, OrdnanceSpec.fallSpeedPerTick(parachute = true, dropSpeedMult = Float.NaN), 1e-6)
	}

	@Test
	fun nuclearEntriesUseMoabShockAndOthersStandard() {
		assertEquals(OrdnanceSpec.MOAB_SHOCK, OrdnanceRegistry.MOAB.shockProfile)
		assertEquals(OrdnanceSpec.MOAB_SHOCK, OrdnanceRegistry.RDS37.shockProfile)
		assertEquals(ShockProfile.STANDARD, OrdnanceRegistry.SC500.shockProfile)
		assertEquals(ShockProfile.STANDARD, OrdnanceRegistry.TROCANO.shockProfile)
	}

	@Test
	fun shockForResolvesByEntryIdAndFallsBackToStandard() {
		// Ivy Mike behaviour is unchanged: the "moab" id still maps to MOAB_SHOCK.
		assertEquals(OrdnanceSpec.MOAB_SHOCK, OrdnanceRegistry.shockFor("moab"))
		assertEquals(OrdnanceSpec.MOAB_SHOCK, OrdnanceRegistry.shockFor("rds37"))
		assertEquals(ShockProfile.STANDARD, OrdnanceRegistry.shockFor("sc500"))
		assertEquals(ShockProfile.STANDARD, OrdnanceRegistry.shockFor("trocano"))
		assertEquals(ShockProfile.STANDARD, OrdnanceRegistry.shockFor("tu16"))
		assertEquals(ShockProfile.STANDARD, OrdnanceRegistry.shockFor(null))
	}

	@Test
	fun blastProfileForBlockMatchesEntry() {
		assertEquals(BlastProfile.THERMOBARIC, OrdnanceRegistry.blastProfileForBlock(OrdnanceRegistry.TROCANO.blockId))
		assertEquals(BlastProfile.STANDARD, OrdnanceRegistry.blastProfileForBlock(OrdnanceRegistry.RDS37.blockId))
		assertEquals(BlastProfile.STANDARD, OrdnanceRegistry.blastProfileForBlock("minecraft:tnt"))
	}

	@Test
	fun castleBravoIsANuclearSurfaceBurstWithFullFallout() {
		val bravo = OrdnanceRegistry.CASTLE_BRAVO
		assertEquals(1.5e10f, bravo.baseYield)
		assertEquals(DetonationMode.CONTACT, bravo.detonationMode)
		assertEquals(0.0, bravo.effectiveBurstHeight(64.0, 320.0))
		assertEquals(OrdnanceSpec.MOAB_SHOCK, bravo.shockProfile)
		assertEquals(1.0, FalloutMath.groundFactor(bravo.effectiveBurstHeight(64.0, 320.0)))
		val plan = OrdnanceSpec.detonationPlan(bravo, 1.0f)
		assertFalse(plan.airburst)
		assertFalse(plan.noCrater)
		assertTrue(OrdnanceSpec.effectiveYield(bravo, 2.0f) <= BlastConstants.MAX_YIELD)
	}

	@Test
	fun gbu43IsAConventionalMoabWithoutFallout() {
		val moab = OrdnanceRegistry.GBU43
		assertEquals(11_000.0f, moab.baseYield)
		assertEquals(1.8, moab.burstHeight)
		assertEquals(ShockProfile.STANDARD, moab.shockProfile)
		assertEquals(BlastProfile.STANDARD, moab.blastProfile)
		// The extraction chute only pulls the cradle out; the bomb itself falls free.
		assertFalse(moab.supportsParachute)
		val plan = OrdnanceSpec.detonationPlan(moab, 1.0f)
		assertFalse(plan.airburst)
		assertFalse(plan.noCrater)
	}

	@Test
	fun mk16IsABomberDroppedParachuteAirburst() {
		val mk16 = OrdnanceRegistry.MK16
		assertEquals(DeliveryType.BOMBER_DROP, mk16.deliveryType)
		assertEquals(AircraftKind.B36_US, mk16.aircraft.kind)
		assertTrue(mk16.supportsParachute)
		assertTrue(OrdnanceSpec.isHighAirburst(mk16.burstHeight))
		// Placed on the ground it fires where it lies, like the RDS-37.
		assertEquals(OrdnanceSpec.MOAB_BURST_HEIGHT, OrdnanceSpec.placedBurstHeight(mk16, 64.0, 320.0))
		assertEquals("realistic_tnt:anthem.us_1954", mk16.sounds.anthemSoundId)
	}
}
