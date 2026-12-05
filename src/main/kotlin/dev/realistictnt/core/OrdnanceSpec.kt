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
	val warningBadge: Boolean,
	val defaultKeyLabel: String,
	/** ISO 3166-1 alpha-2 code of the country that owns the device. Selects its national anthem (see [CountryAnthems]). */
	val country: String,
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
		code = "IVY MIKE",
		displayName = "Ivy Mike",
		subtitle = "Atomic device · Airburst 1.8 m",
		baseYield = OrdnanceSpec.MOAB_BASE_YIELD,
		warningBadge = true,
		defaultKeyLabel = "K",
		country = "US",
	)

	val ALL: List<OrdnanceEntry> = listOf(
		MOAB,
	)

	val ASSEMBLY_RECIPES: List<AssemblyRecipe> = listOf(
		AssemblyRecipe(
			id = "moab",
			outputItemId = "realistic_tnt:moab",
			titleKey = "block.realistic_tnt.moab",
			summary = "Ivy Mike atomic device · 11,000 TNT in game · Airburst 1.8 m",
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

	/**
	 * Yield of one MOAB, in yield units. One unit is one kilogram of TNT, so 11,000 units is 11 t,
	 * the TNT equivalent of the real GBU-43/B (about 8.5 t of H-6 fill).
	 */
	const val MOAB_BASE_YIELD: Float = 11_000.0f

	/**
	 * Height above the ground where the MOAB fuze fires. The real bomb airbursts about 1.8 m (6 ft)
	 * above the target. Placed and air-dropped MOABs both detonate here, at the same relative height.
	 */
	const val MOAB_BURST_HEIGHT: Double = 1.8

	/** Structural shock range of the MOAB in metres (windows excluded): heavy structural damage to about 120 m. */
	const val MOAB_SHOCK_RANGE_M: Double = 325.0

	/** Window-breaking range of the MOAB in metres (real 1 psi window breakage is about 360 m). */
	const val MOAB_GLASS_RANGE_M: Double = 380.0

	/** Shock damage at ground zero in hit points for the base yield. Gives death to about 50 m and light damage to about 245 m. */
	const val MOAB_CENTRE_DAMAGE: Double = 33.0

	/** Share of the window range where every window breaks (the rest breaks with falling chance to the edge). */
	const val MOAB_GLASS_SURE_FRACTION: Double = 0.9

	/**
	 * Real-world shock profile of the MOAB, calibrated against overpressure data (see docs/README-0.1.4.md).
	 * The factors are fixed at the base yield; a power setting scales range and damage with the yield, as TNT does.
	 */
	val MOAB_SHOCK: ShockProfile = run {
		val baseRange = BlastMath.shockRange(BlastMath.visualSize(MOAB_BASE_YIELD)).toDouble()
		ShockProfile(
			id = "moab",
			rangeScale = MOAB_SHOCK_RANGE_M / baseRange,
			damageScale = MOAB_CENTRE_DAMAGE / (BlastConstants.SHOCK_DAMAGE.toDouble() * kotlin.math.sqrt(MOAB_BASE_YIELD.toDouble())),
			glassRangeScale = MOAB_GLASS_RANGE_M / baseRange,
			glassSureFraction = MOAB_GLASS_SURE_FRACTION,
		)
	}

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
	 * Always an airburst at [MOAB_BURST_HEIGHT] above the ground, through the airburst engine path.
	 */
	fun detonationPlan(baseYield: Float, powerMult: Float): DetonationPlan {
		val yieldTnt = effectiveYield(baseYield, powerMult)
		val radius = BlastMath.craterRadius(yieldTnt).toFloat().coerceAtLeast(MIN_DETONATION_RADIUS)
		return DetonationPlan(yieldTnt = yieldTnt, radius = radius, airburst = true)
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
