package dev.realistictnt.core

/**
 * Metadata and tactical limits for a selectable ordnance payload.
 */
data class OrdnanceEntry(
	val id: String,
	val code: String,
	val displayName: String,
	val subtitle: String,
	val baseYield: Float,
	val defaultBurstHeight: Int,
	val minBurstHeight: Int,
	val maxBurstHeight: Int,
	val warningBadge: Boolean,
	val defaultKeyLabel: String,
)

/**
 * One required stack in an ordnance assembly recipe.
 */
data class IngredientSpec(
	val itemId: String,
	val count: Int,
)

/**
 * Recipe craftable at the Bomb Assembly Table.
 */
data class AssemblyRecipe(
	val id: String,
	val outputItemId: String,
	val titleKey: String,
	val summary: String,
	val ingredients: List<IngredientSpec>,
)

/**
 * Offset triples (in XZ) for placing and resolving the 3-block horizontal MOAB cradle.
 */
data class MoabMultiblockOffsets(
	val nose: Int2,
	val core: Int2,
	val tail: Int2,
)

/**
 * Modular catalog of heavy ordnance entries and assembly recipes.
 */
object OrdnanceRegistry {
	val MOAB = OrdnanceEntry(
		id = "moab",
		code = "GBU-43/B",
		displayName = "MOAB",
		subtitle = "Mother of All Bombs · Airburst",
		baseYield = 3200.0f,
		defaultBurstHeight = 10,
		minBurstHeight = 0,
		maxBurstHeight = 24,
		warningBadge = true,
		defaultKeyLabel = "K",
	)

	val ALL: List<OrdnanceEntry> = listOf(
		MOAB,
	)

	val ASSEMBLY_RECIPES: List<AssemblyRecipe> = listOf(
		AssemblyRecipe(
			id = "moab",
			outputItemId = "realistic_tnt:moab",
			titleKey = "block.realistic_tnt.moab",
			summary = "GBU-43/B MOAB · 3,200 TNT Airburst Ordnance",
			ingredients = listOf(
				IngredientSpec("minecraft:iron_block", 4),
				IngredientSpec("realistic_tnt:tnt_x1000", 2),
				IngredientSpec("minecraft:redstone_block", 4),
				IngredientSpec("realistic_tnt:detonator", 1),
			),
		),
		AssemblyRecipe(
			id = "tactical_remote",
			outputItemId = "realistic_tnt:tactical_remote",
			titleKey = "item.realistic_tnt.tactical_remote",
			summary = "Tactical Strike Remote · Airburst & Drop Control",
			ingredients = listOf(
				IngredientSpec("minecraft:iron_block", 2),
				IngredientSpec("minecraft:compass", 1),
				IngredientSpec("minecraft:redstone_block", 2),
				IngredientSpec("realistic_tnt:detonator", 1),
			),
		),
	)

	fun byId(id: String): OrdnanceEntry? = ALL.firstOrNull { it.id == id }

	fun isKnown(id: String): Boolean = byId(id) != null

	fun resolveOrDefault(id: String): OrdnanceEntry = byId(id) ?: MOAB

	fun recipeById(id: String): AssemblyRecipe? = ASSEMBLY_RECIPES.firstOrNull { it.id == id }
}

/**
 * Pure math and layout helpers for MOAB and tactical airburst ordnance.
 */
object OrdnanceSpec {
	const val MIN_POWER_MULT: Float = 0.5f
	const val MAX_POWER_MULT: Float = 4.0f
	const val MIN_DROP_SPEED: Float = 0.5f
	const val MAX_DROP_SPEED: Float = 2.0f
	const val DEFAULT_DROP_ALTITUDE: Int = 96
	const val MIN_DROP_ALTITUDE: Int = 32
	const val MAX_DROP_ALTITUDE: Int = 160
	const val DEFAULT_STRIKE_RANGE: Int = 192
	const val MIN_STRIKE_RANGE: Int = 64
	const val MAX_STRIKE_RANGE: Int = 320
	const val DEFAULT_COOLDOWN_TICKS: Int = 20
	const val MIN_COOLDOWN_TICKS: Int = 0
	const val MAX_COOLDOWN_TICKS: Int = 200
	const val PARACHUTE_FALL_SPEED: Double = 0.42
	const val FREEFALL_SPEED: Double = 1.35

	val ASSEMBLY_RECIPES: List<AssemblyRecipe>
		get() = OrdnanceRegistry.ASSEMBLY_RECIPES

	fun effectiveYield(baseYield: Float, powerMult: Float): Float {
		val clampedMult = if (powerMult.isFinite()) powerMult.coerceIn(MIN_POWER_MULT, MAX_POWER_MULT) else 1.0f
		val safeBase = if (baseYield.isFinite()) baseYield.coerceAtLeast(0.0f) else 0.0f
		return (safeBase * clampedMult).coerceAtMost(BlastConstants.MAX_YIELD)
	}

	fun moabMultiblockOffsets(facingStepX: Int, facingStepZ: Int): MoabMultiblockOffsets {
		val dx = facingStepX.coerceIn(-1, 1)
		val dz = facingStepZ.coerceIn(-1, 1)
		return MoabMultiblockOffsets(
			nose = Int2(dx, dz),
			core = Int2(0, 0),
			tail = Int2(-dx, -dz),
		)
	}

	fun airburstDetonationY(groundY: Double, burstHeight: Int, airburstEnabled: Boolean): Double {
		if (!airburstEnabled) return groundY
		return groundY + burstHeight.coerceIn(0, 24).toDouble()
	}

	fun fallSpeedPerTick(parachute: Boolean, dropSpeedMult: Float): Double {
		val base = if (parachute) PARACHUTE_FALL_SPEED else FREEFALL_SPEED
		val mult = if (dropSpeedMult.isFinite()) dropSpeedMult.coerceIn(MIN_DROP_SPEED, MAX_DROP_SPEED) else 1.0f
		return base * mult
	}

	/**
	 * Safety deadline for an aerial drop, in ticks from the start of the fall.
	 * Sized from the drop altitude and fall speed so a slow parachute drop still
	 * reaches the ground before the deadline. It is a backstop, not a normal trigger.
	 */
	fun aerialSafetyTicks(altitude: Double, fallPerTick: Double): Int {
		if (!fallPerTick.isFinite() || fallPerTick <= 0.0) return AERIAL_SAFETY_BASE_TICKS
		val drop = if (altitude.isFinite()) altitude.coerceAtLeast(0.0) else 0.0
		return kotlin.math.ceil(drop / fallPerTick * AERIAL_SAFETY_FACTOR + AERIAL_SAFETY_BASE_TICKS).toInt()
	}

	/**
	 * Detonation parameters shared by every MOAB detonation (placed or air-dropped).
	 * Airburst is never used: the blast is always a ground blast at the bomb position.
	 */
	fun detonationPlan(baseYield: Float, powerMult: Float): DetonationPlan {
		val yieldTnt = effectiveYield(baseYield, powerMult)
		val radius = BlastMath.craterRadius(yieldTnt).toFloat().coerceAtLeast(MIN_DETONATION_RADIUS)
		return DetonationPlan(yieldTnt = yieldTnt, radius = radius, airburst = false)
	}

	const val AERIAL_SAFETY_FACTOR: Double = 1.5
	const val AERIAL_SAFETY_BASE_TICKS: Int = 100
	const val MIN_DETONATION_RADIUS: Float = 8.0f
}

/**
 * Explosion parameters for a MOAB detonation.
 */
data class DetonationPlan(
	val yieldTnt: Float,
	val radius: Float,
	val airburst: Boolean,
)
