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
		assertEquals("GBU-43/B", moab.code)
		assertEquals("MOAB", moab.displayName)
		assertEquals("Mother of All Bombs · Airburst", moab.subtitle)
		assertEquals(3200.0f, moab.baseYield)
		assertEquals(10, moab.defaultBurstHeight)
		assertEquals(0, moab.minBurstHeight)
		assertEquals(24, moab.maxBurstHeight)
		assertTrue(moab.warningBadge)
		assertEquals("K", moab.defaultKeyLabel)

		assertEquals(moab, OrdnanceRegistry.byId("moab"))
		assertNull(OrdnanceRegistry.byId("unknown_bomb"))
		assertEquals(moab, OrdnanceRegistry.resolveOrDefault("unknown_bomb"))

		val moabRecipe = OrdnanceRegistry.recipeById("moab")
		assertNotNull(moabRecipe)
		assertEquals("realistic_tnt:moab", moabRecipe.outputItemId)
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
		assertTrue(defaults.parachute)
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
	fun airburstDetonationYHonorsFlagAndBounds() {
		assertEquals(74.0, OrdnanceSpec.airburstDetonationY(64.0, 10, airburstEnabled = true))
		assertEquals(88.0, OrdnanceSpec.airburstDetonationY(64.0, 40, airburstEnabled = true))
		assertEquals(64.0, OrdnanceSpec.airburstDetonationY(64.0, -5, airburstEnabled = true))
		assertEquals(64.0, OrdnanceSpec.airburstDetonationY(64.0, 10, airburstEnabled = false))
	}

	@Test
	fun fallSpeedPerTickRespectsParachuteAndDropSpeedMultiplier() {
		assertEquals(0.42, OrdnanceSpec.fallSpeedPerTick(parachute = true, dropSpeedMult = 1.0f), 1e-6)
		assertEquals(1.35, OrdnanceSpec.fallSpeedPerTick(parachute = false, dropSpeedMult = 1.0f), 1e-6)
		assertEquals(0.42 * 0.5, OrdnanceSpec.fallSpeedPerTick(parachute = true, dropSpeedMult = 0.1f), 1e-6)
		assertEquals(1.35 * 2.0, OrdnanceSpec.fallSpeedPerTick(parachute = false, dropSpeedMult = 5.0f), 1e-6)
		assertEquals(0.42, OrdnanceSpec.fallSpeedPerTick(parachute = true, dropSpeedMult = Float.NaN), 1e-6)
	}
}
