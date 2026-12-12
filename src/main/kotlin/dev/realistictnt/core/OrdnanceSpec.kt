package dev.realistictnt.core

import kotlin.math.max
import kotlin.math.min

enum class DetonationMode {
	CONTACT,
	AIRBURST,
}

enum class DeliveryType {
	CARGO_DROP,
	BOMBER_DROP,
	DIVE,

	/** No aircraft: a fixed test device fired in place, from a distance (Ivy Mike in its shot cab). */
	SURFACE_SHOT,
}

enum class AircraftKind {
	MC130_US,
	TU16_SU,
	JU87_DE,
	C130_FAB,
	B36_US,
}

data class AircraftSpec(
	val kind: AircraftKind,
	val modelId: String,
	val texturePath: String,
	val liveryName: String,
	val engineSoundId: String,
	val enginePitch: Float = 1.0f,
	val diveSirenSoundId: String? = null,
)

data class OrdnanceSounds(
	val engineSoundId: String,
	val enginePitch: Float = 1.0f,
	val warningSirenSoundId: String?,
	val diveSirenSoundId: String? = null,
	val anthemSoundId: String?,
)

data class CardSpecLine(
	val label: String,
	val value: String,
)

/**
 * Metadata, tactical limits, delivery aircraft, audio, and UI card specs for a selectable ordnance payload.
 */
data class OrdnanceEntry(
	val id: String,
	val code: String,
	val displayName: String,
	val subtitle: String,
	/** ISO 3166-1 alpha-2 code of the country that owns the device. Selects its national anthem (see [CountryAnthems]). */
	val country: String,
	val countryLabel: String,
	val flagTexture: String?,
	val cardTexture: String,
	val blockId: String,
	val baseYield: Float,
	val minPowerMult: Float,
	val maxPowerMult: Float,
	val detonationMode: DetonationMode,
	val burstHeight: Double,
	val opensCrater: Boolean,
	val blastProfile: BlastProfile,
	val deliveryType: DeliveryType,
	val supportsParachute: Boolean,
	val aircraft: AircraftSpec,
	val sounds: OrdnanceSounds,
	val cardSpecs: List<CardSpecLine>,
	val contextNote: String? = null,
	val warningBadge: Boolean = true,
	val defaultKeyLabel: String = "K",
	/** Shock calibration of this device's blast. Nuclear entries use [OrdnanceSpec.MOAB_SHOCK]; everything else is [ShockProfile.STANDARD]. */
	val shockProfile: ShockProfile = ShockProfile.STANDARD,
) {
	/**
	 * Effective height above [surfaceY] at which the device detonates, clamping high-altitude airbursts
	 * cleanly below [maxBuildY].
	 */
	fun effectiveBurstHeight(surfaceY: Double, maxBuildY: Double): Double {
		if (detonationMode == DetonationMode.CONTACT) return 0.0
		return if (burstHeight > 10.0) {
			min(burstHeight, max(10.0, maxBuildY - surfaceY - 10.0))
		} else {
			burstHeight
		}
	}
}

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
 * Offset triples (in XZ) for placing and resolving a 3-block horizontal cradle bomb.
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
	/**
	 * Ivy Mike was never a bomb: it was a ~74 t cryogenic test device (the "Sausage" plus its liquid
	 * deuterium plant) fired in a shot cab on Elugelab, a surface burst. No aircraft carried it, so the
	 * notebook fires it in place ([DeliveryType.SURFACE_SHOT]). The id stays "moab" (an old leftover of the
	 * GBU-43 this slot once held) because worlds and items already store it.
	 */
	val MOAB = OrdnanceEntry(
		id = "moab",
		code = "IVY MIKE",
		displayName = "Ivy Mike",
		subtitle = "Test device · Surface burst",
		country = "US",
		countryLabel = "USA",
		flagTexture = "textures/gui/flag_us.png",
		cardTexture = "textures/gui/moab_thumb.png",
		blockId = "realistic_tnt:moab",
		baseYield = OrdnanceSpec.MOAB_BASE_YIELD,
		minPowerMult = 0.5f,
		maxPowerMult = 4.0f,
		detonationMode = DetonationMode.CONTACT,
		burstHeight = 0.0,
		opensCrater = true,
		blastProfile = BlastProfile.STANDARD,
		deliveryType = DeliveryType.SURFACE_SHOT,
		supportsParachute = false,
		// Unused: no aircraft flies a surface shot. Kept because every entry carries an aircraft spec.
		aircraft = AircraftSpec(
			kind = AircraftKind.MC130_US,
			modelId = "realistic_tnt:mc130",
			texturePath = "textures/entity/mc130.png",
			liveryName = "None (fixed test device)",
			engineSoundId = "realistic_tnt:aircraft.drone",
			enginePitch = 1.0f,
		),
		sounds = OrdnanceSounds(
			engineSoundId = "realistic_tnt:aircraft.drone",
			enginePitch = 1.0f,
			warningSirenSoundId = null,
			diveSirenSoundId = null,
			anthemSoundId = "realistic_tnt:anthem.us",
		),
		cardSpecs = listOf(
			CardSpecLine("Type", "Thermonuclear test device"),
			CardSpecLine("Country", "United States"),
			CardSpecLine("Test", "Operation Ivy"),
			CardSpecLine("Date", "1 Nov 1952"),
			CardSpecLine("Site", "Elugelab, Enewetak Atoll"),
			CardSpecLine("Real yield", "10.4 Mt"),
			CardSpecLine("Mass", "~74 t with cryo plant"),
		),
		contextNote = "Not a weapon: too heavy to fly. It vaporised the island of Elugelab and left a crater about 1.9 km wide.",
		warningBadge = true,
		defaultKeyLabel = "K",
		shockProfile = OrdnanceSpec.MOAB_SHOCK,
	)

	val RDS37 = OrdnanceEntry(
		id = "rds37",
		code = "RDS-37",
		displayName = "RDS-37",
		subtitle = "Two-stage thermonuclear · Airburst",
		country = "SU",
		countryLabel = "USSR",
		flagTexture = "textures/gui/flag_su.png",
		cardTexture = "textures/gui/rds37_thumb.png",
		blockId = "realistic_tnt:rds37",
		baseYield = 1.6e9f,
		minPowerMult = 0.5f,
		maxPowerMult = 2.0f,
		detonationMode = DetonationMode.AIRBURST,
		burstHeight = 150.0,
		opensCrater = false,
		blastProfile = BlastProfile.STANDARD,
		deliveryType = DeliveryType.BOMBER_DROP,
		supportsParachute = true,
		aircraft = AircraftSpec(
			kind = AircraftKind.TU16_SU,
			modelId = "realistic_tnt:tu16",
			texturePath = "textures/entity/tu16.png",
			liveryName = "Tupolev Tu-16 Badger",
			engineSoundId = "realistic_tnt:aircraft.drone",
			enginePitch = 0.78f,
		),
		sounds = OrdnanceSounds(
			engineSoundId = "realistic_tnt:aircraft.drone",
			enginePitch = 0.78f,
			warningSirenSoundId = "realistic_tnt:moab.siren",
			diveSirenSoundId = null,
			anthemSoundId = "realistic_tnt:anthem.su",
		),
		cardSpecs = listOf(
			CardSpecLine("Type", "Two-stage thermonuclear"),
			CardSpecLine("Country", "Soviet Union"),
			CardSpecLine("Test", "22 Nov 1955, Semipalatinsk"),
			CardSpecLine("Real yield", "1.6 Mt (reduced from ~3 Mt)"),
			CardSpecLine("Burst", "Airburst, 1,550 m"),
			CardSpecLine("Aircraft", "Tu-16, parachute drop"),
			CardSpecLine("Mass", "Not confirmed"),
		),
		contextNote = "Killed 2 people (a soldier and a 2-year-old girl) when the shock wave was focused back to the ground.",
		warningBadge = true,
		defaultKeyLabel = "K",
		shockProfile = OrdnanceSpec.MOAB_SHOCK,
	)

	val SC500 = OrdnanceEntry(
		id = "sc500",
		code = "JU 87 STUKA",
		displayName = "Stuka SC 500",
		subtitle = "Dive bomber · Contact bomb",
		country = "DE",
		countryLabel = "Germany",
		flagTexture = "textures/gui/flag_de.png",
		cardTexture = "textures/gui/sc500_thumb.png",
		blockId = "realistic_tnt:sc500",
		baseYield = 220.0f,
		minPowerMult = 0.6f,
		maxPowerMult = 2.7f,
		detonationMode = DetonationMode.CONTACT,
		burstHeight = 0.0,
		opensCrater = true,
		blastProfile = BlastProfile.STANDARD,
		deliveryType = DeliveryType.DIVE,
		supportsParachute = false,
		aircraft = AircraftSpec(
			kind = AircraftKind.JU87_DE,
			modelId = "realistic_tnt:ju87",
			texturePath = "textures/entity/ju87.png",
			liveryName = "Junkers Ju 87 B \"Stuka\"",
			engineSoundId = "realistic_tnt:aircraft.drone",
			enginePitch = 1.35f,
			diveSirenSoundId = "realistic_tnt:stuka.jericho",
		),
		sounds = OrdnanceSounds(
			engineSoundId = "realistic_tnt:aircraft.drone",
			enginePitch = 1.35f,
			warningSirenSoundId = null,
			diveSirenSoundId = "realistic_tnt:stuka.jericho",
			anthemSoundId = "realistic_tnt:anthem.de",
		),
		cardSpecs = listOf(
			CardSpecLine("Aircraft", "Junkers Ju 87 B \"Stuka\""),
			CardSpecLine("Country", "Germany"),
			CardSpecLine("Bomb", "SC 500 (500 kg, ~220 kg fill)"),
			CardSpecLine("Attack", "Dive bombing, 60-90 deg"),
			CardSpecLine("Siren", "\"Jericho trumpet\" on gear leg"),
		),
		contextNote = "Ju 87s bombed the Polish town of Wielun on 1 Sep 1939, one of the first attacks of WWII.",
		warningBadge = true,
		defaultKeyLabel = "K",
	)

	val TROCANO = OrdnanceEntry(
		id = "trocano",
		code = "TROCANO",
		displayName = "Trocano",
		subtitle = "Large-blast bomb · Airburst 1.8 m",
		country = "BR",
		countryLabel = "Brazil",
		flagTexture = "textures/gui/flag_br.png",
		cardTexture = "textures/gui/trocano_thumb.png",
		blockId = "realistic_tnt:trocano",
		baseYield = 9_500.0f,
		minPowerMult = 0.5f,
		maxPowerMult = 2.0f,
		detonationMode = DetonationMode.AIRBURST,
		burstHeight = 1.8,
		opensCrater = true,
		blastProfile = BlastProfile.THERMOBARIC,
		deliveryType = DeliveryType.CARGO_DROP,
		supportsParachute = true,
		aircraft = AircraftSpec(
			kind = AircraftKind.C130_FAB,
			modelId = "realistic_tnt:mc130",
			texturePath = "textures/entity/cargo_plane_fab.png",
			liveryName = "FAB C-130 Hercules",
			engineSoundId = "realistic_tnt:aircraft.drone",
			enginePitch = 1.0f,
		),
		sounds = OrdnanceSounds(
			engineSoundId = "realistic_tnt:aircraft.drone",
			enginePitch = 1.0f,
			warningSirenSoundId = "realistic_tnt:moab.siren",
			diveSirenSoundId = null,
			anthemSoundId = "realistic_tnt:anthem.br",
		),
		cardSpecs = listOf(
			CardSpecLine("Type", "Large-blast bomb"),
			CardSpecLine("Country", "Brazil"),
			CardSpecLine("Maker", "IAE / DCTA, Air Force (FAB)"),
			CardSpecLine("Project", "2004-2011, prototype certified"),
			CardSpecLine("Status", "Never in series production"),
			CardSpecLine("Mass/fill", "Not published (restricted)"),
			CardSpecLine("Delivery", "C-130, parachute extraction"),
		),
		contextNote = "DCTA only says \"large blast effect\". The ~9.5 t yield and the fires are game estimates, not official data.",
		warningBadge = true,
		defaultKeyLabel = "K",
	)

	val CASTLE_BRAVO = OrdnanceEntry(
		id = "castle_bravo",
		code = "CASTLE BRAVO",
		displayName = "Castle Bravo",
		subtitle = "Thermonuclear · Surface burst",
		country = "US",
		countryLabel = "USA",
		flagTexture = "textures/gui/flag_us.png",
		cardTexture = "textures/gui/castle_bravo_thumb.png",
		blockId = "realistic_tnt:castle_bravo",
		baseYield = OrdnanceSpec.CASTLE_BRAVO_YIELD,
		minPowerMult = 0.4f,
		maxPowerMult = 2.0f,
		detonationMode = DetonationMode.CONTACT,
		burstHeight = 0.0,
		opensCrater = true,
		blastProfile = BlastProfile.STANDARD,
		deliveryType = DeliveryType.CARGO_DROP,
		supportsParachute = true,
		aircraft = AircraftSpec(
			kind = AircraftKind.MC130_US,
			modelId = "realistic_tnt:mc130",
			texturePath = "textures/entity/mc130.png",
			liveryName = "MC-130 Combat Talon II",
			engineSoundId = "realistic_tnt:aircraft.drone",
			enginePitch = 1.0f,
		),
		sounds = OrdnanceSounds(
			engineSoundId = "realistic_tnt:aircraft.drone",
			enginePitch = 1.0f,
			warningSirenSoundId = "realistic_tnt:moab.siren",
			diveSirenSoundId = null,
			anthemSoundId = "realistic_tnt:anthem.us_1954",
		),
		cardSpecs = listOf(
			CardSpecLine("Type", "Thermonuclear, dry LiD"),
			CardSpecLine("Device", "SHRIMP (TX-21)"),
			CardSpecLine("Test", "Operation Castle"),
			CardSpecLine("Date", "1 Mar 1954"),
			CardSpecLine("Site", "Bikini Atoll"),
			CardSpecLine("Real yield", "15 Mt (predicted 6 Mt)"),
			CardSpecLine("Mass", "~10.7 t"),
		),
		contextNote = "Fuel was only ~40% Li-6; the Li-7 thought inert also fused, giving 2.5x the yield. Fallout hit the Daigo Fukuryu Maru crew and Rongelap and Utirik.",
		warningBadge = true,
		defaultKeyLabel = "K",
		shockProfile = OrdnanceSpec.MOAB_SHOCK,
	)

	val GBU43 = OrdnanceEntry(
		id = "gbu43",
		code = "GBU-43/B",
		displayName = "MOAB",
		subtitle = "Massive Ordnance Air Blast · GPS-guided",
		country = "US",
		countryLabel = "USA",
		flagTexture = "textures/gui/flag_us.png",
		cardTexture = "textures/gui/gbu43_thumb.png",
		blockId = "realistic_tnt:gbu43",
		baseYield = 11_000.0f,
		minPowerMult = 0.5f,
		maxPowerMult = 2.0f,
		detonationMode = DetonationMode.AIRBURST,
		burstHeight = 1.8,
		opensCrater = true,
		blastProfile = BlastProfile.STANDARD,
		deliveryType = DeliveryType.CARGO_DROP,
		supportsParachute = false,
		aircraft = AircraftSpec(
			kind = AircraftKind.MC130_US,
			modelId = "realistic_tnt:mc130",
			texturePath = "textures/entity/mc130.png",
			liveryName = "MC-130 Combat Talon II",
			engineSoundId = "realistic_tnt:aircraft.drone",
			enginePitch = 1.0f,
		),
		sounds = OrdnanceSounds(
			engineSoundId = "realistic_tnt:aircraft.drone",
			enginePitch = 1.0f,
			warningSirenSoundId = "realistic_tnt:moab.siren",
			diveSirenSoundId = null,
			anthemSoundId = "realistic_tnt:anthem.us_2017",
		),
		cardSpecs = listOf(
			CardSpecLine("Type", "Large blast, conventional"),
			CardSpecLine("Country", "United States"),
			CardSpecLine("Fill", "~8.5 t H6"),
			CardSpecLine("Mass", "~9.8 t"),
			CardSpecLine("Size", "~9.1 m x 1.03 m"),
			CardSpecLine("Real yield", "~11 t TNT (est.)"),
			CardSpecLine("Delivery", "MC-130 extraction, freefall"),
		),
		contextNote = "First combat use 13 Apr 2017 on ISIS-K tunnels in Achin, Afghanistan. Airburst reportedly ~1.8 m. Not thermobaric. \"Mother of All Bombs\" is a nickname.",
		warningBadge = true,
		defaultKeyLabel = "K",
	)

	val MK16 = OrdnanceEntry(
		id = "mk16",
		code = "MK 16",
		displayName = "Mk 16 (EC-16)",
		subtitle = "Weaponized Ivy Mike · Parachute airburst",
		country = "US",
		countryLabel = "USA",
		flagTexture = "textures/gui/flag_us.png",
		cardTexture = "textures/gui/mk16_thumb.png",
		blockId = "realistic_tnt:mk16",
		baseYield = 7.0e9f,
		minPowerMult = 0.5f,
		maxPowerMult = 2.0f,
		detonationMode = DetonationMode.AIRBURST,
		burstHeight = 150.0,
		opensCrater = false,
		blastProfile = BlastProfile.STANDARD,
		deliveryType = DeliveryType.BOMBER_DROP,
		supportsParachute = true,
		aircraft = AircraftSpec(
			kind = AircraftKind.B36_US,
			modelId = "realistic_tnt:b36",
			texturePath = "textures/entity/b36.png",
			liveryName = "Convair B-36 Peacemaker",
			engineSoundId = "realistic_tnt:aircraft.drone",
			enginePitch = 0.7f,
		),
		sounds = OrdnanceSounds(
			engineSoundId = "realistic_tnt:aircraft.drone",
			enginePitch = 0.7f,
			warningSirenSoundId = "realistic_tnt:moab.siren",
			diveSirenSoundId = null,
			anthemSoundId = "realistic_tnt:anthem.us_1954",
		),
		cardSpecs = listOf(
			CardSpecLine("Type", "Thermonuclear, liquid D2"),
			CardSpecLine("Design yield", "6-8 Mt (est.)"),
			CardSpecLine("Mass", "17.7-19.1 t"),
			CardSpecLine("Size", "7.54 m x 1.56 m"),
			CardSpecLine("Built", "5, Jan 1954"),
			CardSpecLine("Retired", "Apr 1954"),
			CardSpecLine("Fuze", "Barometric airburst"),
		),
		contextNote = "Weaponized Ivy Mike. Five built in Jan 1954 as an emergency stopgap; Castle Bravo's dry-fuel success made them obsolete within three months. Burst height is not public.",
		warningBadge = true,
		defaultKeyLabel = "K",
		shockProfile = OrdnanceSpec.MOAB_SHOCK,
	)

	val ALL: List<OrdnanceEntry> = listOf(
		MOAB,
		RDS37,
		SC500,
		TROCANO,
		CASTLE_BRAVO,
		GBU43,
		MK16,
	)

	val ASSEMBLY_RECIPES: List<AssemblyRecipe> = listOf(
		AssemblyRecipe(
			id = "moab",
			outputItemId = "realistic_tnt:moab",
			titleKey = "block.realistic_tnt.moab",
			summary = "Ivy Mike thermonuclear test device · ${BlastMath.formatYield(OrdnanceSpec.MOAB_BASE_YIELD)} in game · Surface burst",
			ingredients = listOf(
				IngredientSpec("minecraft:iron_block", 4),
				IngredientSpec("realistic_tnt:tnt_x1000", 2),
				IngredientSpec("minecraft:redstone_block", 4),
				IngredientSpec("realistic_tnt:detonator", 1),
			),
		),
		AssemblyRecipe(
			id = "rds37",
			outputItemId = "realistic_tnt:rds37",
			titleKey = "block.realistic_tnt.rds37",
			summary = "RDS-37 two-stage thermonuclear bomb · ${BlastMath.formatYield(RDS37.baseYield)} · High-altitude airburst",
			ingredients = listOf(
				IngredientSpec("minecraft:iron_block", 3),
				IngredientSpec("realistic_tnt:tnt_x1000", 1),
				IngredientSpec("minecraft:redstone_block", 3),
				IngredientSpec("realistic_tnt:detonator", 1),
			),
		),
		AssemblyRecipe(
			id = "sc500",
			outputItemId = "realistic_tnt:sc500",
			titleKey = "block.realistic_tnt.sc500",
			summary = "Stuka SC 500 contact bomb · ${BlastMath.formatYield(SC500.baseYield)} · Ju 87 dive strike",
			ingredients = listOf(
				IngredientSpec("minecraft:iron_block", 1),
				IngredientSpec("realistic_tnt:tnt_x100", 2),
				IngredientSpec("minecraft:redstone_block", 1),
				IngredientSpec("realistic_tnt:detonator", 1),
			),
		),
		AssemblyRecipe(
			id = "trocano",
			outputItemId = "realistic_tnt:trocano",
			titleKey = "block.realistic_tnt.trocano",
			summary = "Trocano thermobaric blast bomb · ${BlastMath.formatYield(TROCANO.baseYield)} · Airburst 1.8 m",
			ingredients = listOf(
				IngredientSpec("minecraft:iron_block", 2),
				IngredientSpec("realistic_tnt:tnt_x1000", 1),
				IngredientSpec("minecraft:redstone_block", 2),
				IngredientSpec("realistic_tnt:detonator", 1),
			),
		),
		AssemblyRecipe(
			id = "castle_bravo",
			outputItemId = "realistic_tnt:castle_bravo",
			titleKey = "block.realistic_tnt.castle_bravo",
			summary = "Castle Bravo SHRIMP device · ${BlastMath.formatYield(CASTLE_BRAVO.baseYield)} · Surface burst, heavy fallout",
			ingredients = listOf(
				IngredientSpec("minecraft:iron_block", 5),
				IngredientSpec("realistic_tnt:tnt_x1000", 3),
				IngredientSpec("minecraft:redstone_block", 4),
				IngredientSpec("realistic_tnt:detonator", 1),
			),
		),
		AssemblyRecipe(
			id = "gbu43",
			outputItemId = "realistic_tnt:gbu43",
			titleKey = "block.realistic_tnt.gbu43",
			summary = "GBU-43/B MOAB · ${BlastMath.formatYield(GBU43.baseYield)} · Airburst ~1.8 m, GPS-guided freefall",
			ingredients = listOf(
				IngredientSpec("minecraft:iron_block", 2),
				IngredientSpec("realistic_tnt:tnt_x1000", 1),
				IngredientSpec("minecraft:redstone_block", 2),
				IngredientSpec("realistic_tnt:detonator", 1),
			),
		),
		AssemblyRecipe(
			id = "mk16",
			outputItemId = "realistic_tnt:mk16",
			titleKey = "block.realistic_tnt.mk16",
			summary = "Mk 16 (EC-16) weaponized Ivy Mike · ${BlastMath.formatYield(MK16.baseYield)} · B-36 parachute airburst",
			ingredients = listOf(
				IngredientSpec("minecraft:iron_block", 4),
				IngredientSpec("realistic_tnt:tnt_x1000", 2),
				IngredientSpec("minecraft:redstone_block", 3),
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
		AssemblyRecipe(
			id = "kamikaze_drone",
			outputItemId = "realistic_tnt:kamikaze_drone",
			titleKey = "item.realistic_tnt.kamikaze_drone",
			summary = "FPV drone",
			ingredients = listOf(
				IngredientSpec("minecraft:iron_ingot", 4),
				IngredientSpec("minecraft:observer", 1),
				IngredientSpec("minecraft:redstone", 2),
				IngredientSpec("realistic_tnt:tnt_x2", 1),
			),
		),
	)

	fun byId(id: String): OrdnanceEntry? = ALL.firstOrNull { it.id == id }

	/**
	 * Shock profile for the ordnance registered under [id] (an entry id such as "rds37", which is also the
	 * entity type path). Unknown or null ids get [ShockProfile.STANDARD].
	 */
	fun shockFor(id: String?): ShockProfile = id?.let(::byId)?.shockProfile ?: ShockProfile.STANDARD

	/** Blast profile for the ordnance whose block is [blockId]; [BlastProfile.STANDARD] when it is not ordnance. */
	fun blastProfileForBlock(blockId: String): BlastProfile = byBlockId(blockId)?.blastProfile ?: BlastProfile.STANDARD

	fun byBlockId(blockId: String): OrdnanceEntry? = ALL.firstOrNull { it.blockId == blockId }

	fun resolveOrDefault(id: String): OrdnanceEntry = byId(id) ?: MOAB

	fun recipeById(id: String): AssemblyRecipe? = ASSEMBLY_RECIPES.firstOrNull { it.id == id }

	fun next(currentId: String): OrdnanceEntry {
		val idx = ALL.indexOfFirst { it.id == currentId }
		return if (idx < 0) ALL.first() else ALL[(idx + 1) % ALL.size]
	}

	fun prev(currentId: String): OrdnanceEntry {
		val idx = ALL.indexOfFirst { it.id == currentId }
		return if (idx < 0) ALL.first() else ALL[(idx - 1 + ALL.size) % ALL.size]
	}
}

/**
 * Pure math and layout helpers for heavy ordnance and tactical delivery.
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
	 * Yield of Ivy Mike, in yield units. One unit is one kilogram of TNT, so 1.04e10 units is 10.4 Mt.
	 */
	const val MOAB_BASE_YIELD: Float = 1.04e10f

	/**
	 * Height above the ground where a heavy bomb's fuze fires (1.8 m, a surface burst for cratering).
	 * Used by air drops; Ivy Mike itself is fired on the ground (burst height 0).
	 */
	const val MOAB_BURST_HEIGHT: Double = 1.8

	/** Castle Bravo, 15 Mt (1.5e10 kg of TNT). It was meant to be 6 Mt; unexpected Li-7 fusion gave 2.5x. */
	const val CASTLE_BRAVO_YIELD: Float = 1.5e10f

	/** Share of the window range where every window breaks (the rest breaks with falling chance to the edge). */
	const val MOAB_GLASS_SURE_FRACTION: Double = 0.9

	/**
	 * Shock profile for Ivy Mike (`id = "moab"`). Uses unified Hopkinson-Cranz scaling with 90% sure glass breakage.
	 */
	val MOAB_SHOCK: ShockProfile = ShockProfile(
		id = "moab",
		rangeScale = 1.0,
		glassRangeScale = 1.0,
		glassSureFraction = MOAB_GLASS_SURE_FRACTION,
	)

	val ASSEMBLY_RECIPES: List<AssemblyRecipe>
		get() = OrdnanceRegistry.ASSEMBLY_RECIPES

	fun effectiveYield(baseYield: Float, powerMult: Float): Float {
		val clampedMult = if (powerMult.isFinite()) powerMult.coerceIn(MIN_POWER_MULT, MAX_POWER_MULT) else 1.0f
		val safeBase = if (baseYield.isFinite()) baseYield.coerceAtLeast(0.0f) else 0.0f
		return (safeBase * clampedMult).coerceAtMost(BlastConstants.MAX_YIELD)
	}

	fun effectiveYield(entry: OrdnanceEntry, powerMult: Float): Float {
		val clampedMult = if (powerMult.isFinite()) {
			powerMult.coerceIn(entry.minPowerMult, entry.maxPowerMult)
		} else {
			1.0f.coerceIn(entry.minPowerMult, entry.maxPowerMult)
		}
		val safeBase = if (entry.baseYield.isFinite()) entry.baseYield.coerceAtLeast(0.0f) else 0.0f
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
	 * Detonation parameters for a legacy Ivy Mike call (placed or air-dropped). The fuze fires
	 * [MOAB_BURST_HEIGHT] above the ground, which is low enough to count as a surface burst: the blast
	 * digs a full crater, so the engine's surface-skin airburst path is not used.
	 */
	fun detonationPlan(baseYield: Float, powerMult: Float): DetonationPlan {
		val yieldTnt = effectiveYield(baseYield, powerMult)
		val radius = BlastMath.craterRadius(yieldTnt).toFloat().coerceAtLeast(MIN_DETONATION_RADIUS)
		return DetonationPlan(
			yieldTnt = yieldTnt,
			radius = radius,
			airburst = isHighAirburst(MOAB_BURST_HEIGHT),
		)
	}

	/**
	 * Highest burst height (metres) that still counts as a surface burst for cratering. Bursts at or
	 * below it (Ivy Mike and Trocano at 1.8 m) dig a full crater; only higher airbursts (RDS-37 at
	 * 150 m) use the engine's airburst path, which leaves the deeper ground intact.
	 */
	const val SURFACE_BURST_MAX_HEIGHT: Double = 10.0

	/** Whether a burst at [burstHeight] metres is a true airburst (see [SURFACE_BURST_MAX_HEIGHT]). */
	fun isHighAirburst(burstHeight: Double): Boolean = burstHeight > SURFACE_BURST_MAX_HEIGHT

	/**
	 * Height above its block at which a bomb placed on the ground goes off. A high airburst (RDS-37)
	 * only makes sense when dropped from a bomber; set on the ground it fires where it lies, like the
	 * Ivy Mike, instead of jumping 150 m up.
	 */
	fun placedBurstHeight(entry: OrdnanceEntry, surfaceY: Double, maxBuildY: Double): Double =
		if (isHighAirburst(entry.burstHeight)) MOAB_BURST_HEIGHT else entry.effectiveBurstHeight(surfaceY, maxBuildY)

	/**
	 * Detonation parameters derived from an [OrdnanceEntry] and [powerMult]. A [placed] bomb is a
	 * surface burst and always digs a crater; the airburst and no-crater rules apply to air drops only.
	 */
	fun detonationPlan(entry: OrdnanceEntry, powerMult: Float, placed: Boolean = false): DetonationPlan {
		val yieldTnt = effectiveYield(entry, powerMult)
		val radius = BlastMath.craterRadius(yieldTnt, BlastConfig.get(), entry.blastProfile)
			.toFloat()
			.coerceAtLeast(MIN_DETONATION_RADIUS)
		val fuzedAbove = entry.detonationMode == DetonationMode.AIRBURST
		return DetonationPlan(
			yieldTnt = yieldTnt,
			radius = radius,
			// A 1.8 m burst is effectively a surface burst and digs a crater; only high bursts skip the ground.
			airburst = !placed && fuzedAbove && isHighAirburst(entry.burstHeight),
			noCrater = !placed && !entry.opensCrater,
			profile = entry.blastProfile,
			burstHeight = if (fuzedAbove) entry.burstHeight else 0.0,
		)
	}

	const val AERIAL_SAFETY_FACTOR: Double = 1.5
	const val AERIAL_SAFETY_BASE_TICKS: Int = 100
	const val MIN_DETONATION_RADIUS: Float = 8.0f
}

/**
 * Explosion parameters for an ordnance detonation.
 */
data class DetonationPlan(
	val yieldTnt: Float,
	val radius: Float,
	val airburst: Boolean,
	val noCrater: Boolean = false,
	val profile: BlastProfile = BlastProfile.STANDARD,
	val burstHeight: Double = OrdnanceSpec.MOAB_BURST_HEIGHT,
)
