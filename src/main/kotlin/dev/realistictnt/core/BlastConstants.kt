package dev.realistictnt.core

object BlastConstants {
	const val MAX_DEBRIS: Int = 24
	const val DEBRIS_PERCENT: Long = 5L
	const val LIFE_SECS: Float = 12.0f
	const val SHOCK_SPEED: Float = 42.0f
	const val BASE_SIZE: Float = 4.8f
	/** Crater radius scale: radius = CRATER * cbrt(Y) blocks (capped by CRATER_MAX_RADIUS). Same as 0.1.3. */
	const val CRATER: Double = 4.5
	const val BIG_YIELD: Float = 1.5f
	const val MAX_FOLD: Int = 200_000
	const val SHOCK_DAMAGE_LETHAL_HP: Double = 20.0
	const val SHOCK_DAMAGE_LETHAL_Z: Double = 2.9
	const val SHOCK_DAMAGE_EXPONENT: Double = 2.16
	const val SHOCK_DAMAGE_CAP: Float = 1000.0f
	const val SHOCK_PUSH: Double = 1.3
	const val CARVE_PER_TICK: Double = 6000.0

	/** Claude M18: milliseconds per tick all live big blasts together aim to spend on their ring passes. */
	const val BLAST_TICK_BUDGET_MS: Double = 12.0
	const val DEFAULT_TICK_BUDGET_MS: Int = 15
	const val MIN_TICK_BUDGET_MS: Int = 2
	const val MAX_TICK_BUDGET_MS: Int = 100
	const val TOTAL_MOD_TICK_BUDGET_NS: Long = 15_000_000L
	const val MIN_WORK_SCALE: Double = 0.02
	const val EJECTA_PER_TICK: Int = 5
	const val LIFT_YIELD: Float = 4.0f
	const val LIFT_PUSH: Double = 0.5
	const val LIFT_PER_TICK: Double = 8000.0
	const val LIFT_DEPTH: Int = 40
	const val SEEN_FLYING: Double = 160.0
	const val LIFT_THROWS: Int = 20
	const val DEFAULT_MAX_THROW_SPEED: Double = 1.6
	const val MUSHROOM_MIN_YIELD: Float = 1000.0f
	const val MUSHROOM_FULL_YIELD: Float = 5000.0f
	/** Claude M32: seconds a full mushroom cloud stays in the sky after the blast itself is over. */
	const val CLOUD_LINGER_SECS: Float = 240.0f
	const val DEFAULT_NUCLEAR_WINTER: Boolean = true
	/** Blocks burnt inside a bomb's fire zone that bring the winter to about 63% (see NuclearWinterMath.sootDose). */
	const val WINTER_SOOT_BLOCKS: Float = 200_000.0f
	/** Smallest blast (1 kt) whose thermal pulse sets fires, like a nuclear flash does. */
	const val THERMAL_PULSE_YIELD: Float = 1_000_000.0f
	/** Ticks (one in-game day) a bomb's fire zone keeps sending the soot of what burns in it to the upper sky. */
	const val FIRESTORM_TICKS: Long = 24_000L
	const val WINTER_HALF_LIFE_DAYS: Float = 3.0f
	const val DEFAULT_WINTER_FREEZE: Boolean = true
	const val DEFAULT_TSUNAMI: Boolean = true
	const val DEFAULT_TSUNAMI_FLOOD: Boolean = true
	const val DEFAULT_TSUNAMI_SHADER: Boolean = true
	const val TSUNAMI_MIN_YIELD: Float = 10.0f
	const val TSUNAMI_MAX_HEIGHT: Int = 18
	const val TSUNAMI_SECTORS: Int = 72
	const val TSUNAMI_MAX_ACTIVE: Int = 4
	const val TSUNAMI_DELAY_TICKS: Int = 4
	const val TSUNAMI_MAX_TRAVEL: Double = 140.0
	const val LIFT_PUFFS: Int = 20
	const val WAVE_SLOTS: Int = 3
	const val MAX_BLASTS: Int = 24
	const val MAX_TRAILS: Int = 28
	const val TRAIL_TICKS: Int = 34
	const val DEFAULT_SCORCH: Boolean = true
	const val DEFAULT_FIRE: Boolean = true
	const val GLASS_YIELD: Float = 64.0f

	/**
	 * Claude M31: windows shatter as the shock front sweeps past them, all the way to the end of the shock
	 * range (real blast waves break glass far beyond the structural damage). Every window inside this share
	 * of the range breaks; from there the chance falls linearly to [GLASS_EDGE_CHANCE] at the very edge.
	 */
	const val GLASS_SURE_FRACTION: Double = 0.6
	const val GLASS_EDGE_CHANCE: Double = 0.45

	/** Claude M31: per-blast, per-tick caps of the window pass (blocks set, and break particles/sounds). */
	const val GLASS_PER_TICK: Int = 6000
	const val GLASS_FX_PER_TICK: Int = 40
	const val GLASS_SALT: ULong = 0x6C61_7373_5348_4154uL
	const val SCORCH_PER_TICK: Int = 24
	const val DEFAULT_KNOCKBACK: Double = 1.35
	const val BOOM_PITCH: Float = 0.5f
	const val MERGE_TICKS: Int = 40
	const val FUSE_TICKS: Int = 80
	const val DEFAULT_ESCAPE_SPEED: Float = 10.0f
	const val MAX_FUSES: Int = 64
	const val FIND_TICKS: Int = 10
	const val DEFAULT_HOLD_CHUNKS: Int = 16
	const val HOLD_AFTER_TICKS: Int = 40
	const val HOLD_MAX_TICKS: Int = 1200
	const val COUNTDOWN_MARGIN: Double = 256.0
	const val COUNTDOWN_RESEND: Long = 40L
	const val MAX_YIELD: Float = 5.0e10f
	/** MAX_YIELD as an exact Long (5.0e10f is not exact as a Float, so MAX_YIELD.toLong() is 1 kg short). */
	const val MAX_YIELD_LONG: Long = 50_000_000_000L
	const val DEFAULT_CRATER_MAX_RADIUS: Int = 250
	const val DEFAULT_DESTRUCTION_MAX_RADIUS: Int = 512
	const val DEFAULT_VISUAL_MAX_RADIUS: Int = 1500
	/** Largest visual radius a config may set; clients clamp server-sent blast sizes to this. */
	const val ABSOLUTE_VISUAL_MAX_RADIUS: Int = 4000
	const val MAX_FALLING_DEFAULT: Int = 1024
	const val DEFAULT_TNT_FLASH: Float = 1.0f
	const val DEFAULT_TNT_DISTORTION: Float = 1.0f
	const val DEFAULT_TNT_DETAIL: Int = 1
	const val DEFAULT_DEFERRED_CHUNKS: Boolean = true
	const val MAX_DEFERRED_BLASTS: Int = 256
	const val DEFERRED_CHUNKS_PER_TICK: Int = 16
	const val DEFERRED_TICK_BUDGET_NS: Long = 15_000_000L
	const val DEFERRED_SCAN_INTERVAL_TICKS: Long = 10L

	const val FLASH_HEARD: Float = 3.0f
	const val GROUND_HEARD: Float = 4.0f
	const val CRACK_HEARD: Float = 1.2f
	const val BOOM_HEARD: Float = 6.0f
	const val WIND_HEARD: Float = 2.0f
	const val DEBRIS_HEARD: Float = 1.0f
	const val NEAR_BOOM: Float = 0.8f
	const val RINGING: Float = 0.4f
	const val GROUND_SPEEDUP: Int = 5

	const val FRAGILE: Int = 0
	const val WOOD: Int = 1
	const val SOIL: Int = 2
	const val MASONRY: Int = 3
	val DEFAULT_BREAKS_AT: List<Double> = listOf(LIFT_PUSH, 0.8, 1.5, 2.0)

	const val RIM_START: Double = 0.98
	const val RIM_REACH: Double = 1.55
	const val RIM_MIN_RADIUS: Double = 8.0
	const val RIM_MAX_PEAK: Double = 8.0
	const val RIM_DEPTH: Int = 24
	const val FIRE_YIELD: Float = 16.0f
	const val FIRE_REACH: Double = 2.5
	const val FIRE_CHANCE: Double = 0.04
	const val SLUMP_TRIES: Int = 8
	const val MAX_IMPACTS: Int = 400
	const val IMPACT_SPEED: Double = 0.6
	const val LARGE_DEBRIS_IMPACT_RADIUS: Double = 2.0
	const val MAX_IMPACTS_PER_BLAST_TICK: Int = 4
	const val MAX_IMPACTS_PER_LEVEL_TICK: Int = 8
	const val MAX_TRACKED_IMPACT_ENTITIES: Int = 400
	const val IMPACT_ENTITY_MAX_AGE_TICKS: Long = 300L

	const val COMMAND_REACH: Double = 128.0
	const val COMMAND_MAX_YIELD: Long = MAX_YIELD_LONG

	const val DETONATOR_ID: String = "realistic_tnt:detonator"
	const val MAX_LINKS: Int = 64
	const val DETONATOR_FUSE_TICKS: Int = 100
	const val LINKS_KEY: String = "realistic_tnt_links"
	const val LINKS_WORTH_KEY: String = "realistic_tnt_worths"

	val VALUED_TNT: List<Pair<String, Long>> = listOf(
		"realistic_tnt:tnt_x2" to 2L,
		"realistic_tnt:tnt_x10" to 10L,
		"realistic_tnt:tnt_x100" to 100L,
		"realistic_tnt:tnt_x1000" to 1_000L,
		"realistic_tnt:tnt_x10000" to 10_000L,
		"realistic_tnt:tnt_x100000" to 100_000L,
		"realistic_tnt:tnt_x1000000" to 1_000_000L,
	)

	val HEAT_RULES: List<Pair<String, String>> = listOf(
		"#minecraft:sand" to "minecraft:glass",
		"minecraft:sandstone" to "minecraft:glass",
		"minecraft:red_sandstone" to "minecraft:glass",
		"#minecraft:base_stone_overworld" to "minecraft:blackstone",
		"minecraft:cobblestone" to "minecraft:blackstone",
		"minecraft:mossy_cobblestone" to "minecraft:blackstone",
		"minecraft:cobbled_deepslate" to "minecraft:blackstone",
		"minecraft:stone_bricks" to "minecraft:cracked_stone_bricks",
		"#minecraft:dirt" to "minecraft:coarse_dirt",
		"minecraft:clay" to "minecraft:terracotta",
		"minecraft:mud" to "minecraft:packed_mud",
		"minecraft:gravel" to "minecraft:tuff",
		"#minecraft:snow" to "minecraft:air",
		"#minecraft:ice" to "minecraft:air",
		"#minecraft:leaves" to "minecraft:air",
		"minecraft:netherrack" to "minecraft:magma_block",
	)
}
