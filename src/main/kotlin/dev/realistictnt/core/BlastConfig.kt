package dev.realistictnt.core

import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption

data class Tuning(
	val escapeSpeed: Float = BlastConstants.DEFAULT_ESCAPE_SPEED,
	val maxFold: Int = BlastConstants.MAX_FOLD,
	val holdChunks: Int = BlastConstants.DEFAULT_HOLD_CHUNKS,
	val liftYield: Float = BlastConstants.LIFT_YIELD,
	val breaksAt: List<Double> = BlastConstants.DEFAULT_BREAKS_AT,
	val scorch: Boolean = BlastConstants.DEFAULT_SCORCH,
	val fire: Boolean = BlastConstants.DEFAULT_FIRE,
	val knockback: Double = BlastConstants.DEFAULT_KNOCKBACK,
	val maxFalling: Int = BlastConstants.MAX_FALLING_DEFAULT,
	val tntFlash: Float = BlastConstants.DEFAULT_TNT_FLASH,
	val tntDistortion: Float = BlastConstants.DEFAULT_TNT_DISTORTION,
	val tntDetail: Int = BlastConstants.DEFAULT_TNT_DETAIL,
	val deferredChunks: Boolean = BlastConstants.DEFAULT_DEFERRED_CHUNKS,
	val tickBudgetMs: Int = BlastConstants.DEFAULT_TICK_BUDGET_MS,
	val debrisPercent: Int = BlastConstants.DEBRIS_PERCENT.toInt(),
	val liftThrows: Int = BlastConstants.LIFT_THROWS,
	val maxThrowSpeed: Double = BlastConstants.DEFAULT_MAX_THROW_SPEED,
	val mushroomMinYield: Float = BlastConstants.MUSHROOM_MIN_YIELD,
	val mushroomFullYield: Float = BlastConstants.MUSHROOM_FULL_YIELD,
	val cloudLingerSecs: Float = BlastConstants.CLOUD_LINGER_SECS,
	val nuclearWinter: Boolean = BlastConstants.DEFAULT_NUCLEAR_WINTER,
	val winterSootBlocks: Float = BlastConstants.WINTER_SOOT_BLOCKS,
	/** Blasts at least this big set fires with their thermal pulse, not only the thermobaric ones. */
	val thermalPulseYield: Float = BlastConstants.THERMAL_PULSE_YIELD,
	val winterHalfLifeDays: Float = BlastConstants.WINTER_HALF_LIFE_DAYS,
	val winterFreeze: Boolean = BlastConstants.DEFAULT_WINTER_FREEZE,
	val tsunami: Boolean = BlastConstants.DEFAULT_TSUNAMI,
	val tsunamiMinYield: Float = BlastConstants.TSUNAMI_MIN_YIELD,
	val tsunamiMaxHeight: Int = BlastConstants.TSUNAMI_MAX_HEIGHT,
	val tsunamiFlood: Boolean = BlastConstants.DEFAULT_TSUNAMI_FLOOD,
	val tsunamiShader: Boolean = BlastConstants.DEFAULT_TSUNAMI_SHADER,
	/** Plays the bomb's national anthem while the Tactical Remote menu is open. */
	val anthem: Boolean = true,
	val drones: Boolean = true,
	val droneBattery: Int = 180,
	val droneRange: Int = 96,
	val droneSpeed: Int = 100,
	val droneAccel: Int = 50,
	val droneInertia: Int = 25,
	val droneWind: Int = 100,
	val droneRain: Int = 2,
	val droneRecharge: Int = 10,
	val droneFov: Int = 75,
	val droneSensitivity: Int = 100,
	val droneDamping: Int = 0,
	val droneBrightness: Int = 100,
	val droneContrast: Int = 100,
	val dronePalette: Int = 0,
	val droneScale: Int = 100,
	val droneMargin: Int = 0,
	val droneOpacity: Int = 85,
	val droneInk: Int = 0,
	val droneHorizon: Boolean = true,
	val droneTelemetry: Boolean = true,
	val droneLeds: Boolean = true,
	val droneParticles: Boolean = true,
	val droneAnimation: Boolean = true,
	val droneDetail: Boolean = true,
	val droneDraw: Int = 128,
	val droneEffects: Boolean = true,
	val droneMotors: Int = 55,
	val droneAlerts: Int = 70,
	val droneStatic: Int = 25,
	val droneEcho: Boolean = true,
	val droneWeather: Boolean = true,
	val droneHints: Boolean = true,
	val droneLimit: Int = 8,
	val droneAccess: Int = 0,
	val droneSharing: Boolean = true,
	val droneTotal: Int = 64,
	val droneDamage: Boolean = true,
	val droneRaces: Boolean = true,
	val droneNoise: Float = 0.5f,
	val kamikazeDrone: Boolean = false,
	val dronePayloadTier: Int = 2,
	val craterMaxRadius: Int = BlastConstants.DEFAULT_CRATER_MAX_RADIUS,
	val destructionMaxRadius: Int = BlastConstants.DEFAULT_DESTRUCTION_MAX_RADIUS,
	val visualMaxRadius: Int = BlastConstants.DEFAULT_VISUAL_MAX_RADIUS,
	/** Hills and buildings between the blast and a point shield it from the shock front. */
	val shockShadow: Boolean = true,
	/** The shock breaks building walls, and blocks left without support collapse in a cascade. */
	val collapse: Boolean = true,
	/** Nuclear blasts leave wind-blown radioactive fallout on the chunks downwind. */
	val fallout: Boolean = true,
	/** Players soak up a radiation dose in fallout and get radiation sickness from it. */
	val radiationSickness: Boolean = true,
	/** Fire spreads with the wind, leaves charred wood, smokes black and grows into firestorms. */
	val realisticFire: Boolean = true,
	/** Multiplayer: only operators may launch notebook strikes (the singleplayer or LAN host always may). */
	val strikeOpsOnly: Boolean = true,
	/** Multiplayer: seconds a player waits between notebook strikes, whatever the notebook says (host exempt). */
	val strikeCooldownSecs: Int = 30,
)

object BlastConfig {
	val DEFAULTS = Tuning()

	@Volatile
	private var current: Tuning = DEFAULTS

	fun get(): Tuning = current

	fun setForTest(tuning: Tuning) {
		current = tuning
	}

	const val FILE_NAME = "realistic_tnt.conf"

	fun load(configDir: Path, warn: (String) -> Unit = {}): Tuning {
		val path = configDir.resolve(FILE_NAME)
		if (!Files.exists(path)) {
			createDefaultFile(path, warn)
			current = DEFAULTS
			return current
		}
		val loaded = try {
			parse(Files.readString(path), warn)
		} catch (e: Exception) {
			warn("Could not read $path: ${e.message}")
			DEFAULTS
		}
		current = loaded
		return loaded
	}

	/** Writes [defaultFileText] to [path] only if nothing is there yet; never overwrites. */
	private fun createDefaultFile(path: Path, warn: (String) -> Unit) {
		try {
			path.parent?.let { Files.createDirectories(it) }
			Files.writeString(path, defaultFileText(), StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW)
		} catch (e: Exception) {
			warn("Could not create $path: ${e.message}")
		}
	}

	private class Setting(val key: String, val value: Any, val comment: String) {
		fun line(): String {
			val lhs = "$key = $value"
			return lhs + " ".repeat(maxOf(1, 30 - lhs.length)) + "# $comment"
		}
	}

	/**
	 * Saves [tuning] to the config file (used by the in-game config screen) and makes it the
	 * live config right away. Writes to a temp file first so a crash never leaves half a file.
	 */
	fun save(configDir: Path, tuning: Tuning, warn: (String) -> Unit = {}): Boolean {
		current = tuning
		val path = configDir.resolve(FILE_NAME)
		return try {
			Files.createDirectories(configDir)
			val tmp = configDir.resolve("$FILE_NAME.tmp")
			Files.writeString(tmp, fileText(tuning), StandardCharsets.UTF_8)
			try {
				Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
			} catch (_: AtomicMoveNotSupportedException) {
				Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING)
			}
			true
		} catch (e: Exception) {
			warn("Could not save $path: ${e.message}")
			false
		}
	}

	/** The commented first-launch config file. Every value is taken from [DEFAULTS]. */
	fun defaultFileText(): String = fileText(DEFAULTS)

	/** The commented config file for [d]. Parsing it gives back [d]. */
	fun fileText(d: Tuning): String {
		val isDefault = d == DEFAULTS
		val sections = listOf(
			"Visuals" to listOf(
				Setting("TNT_FLASH", d.tntFlash, "screen flash strength, 0 to 2 (0 for photosensitivity)"),
				Setting("TNT_DISTORTION", d.tntDistortion, "shockwave distortion strength, 0 to 2"),
				Setting("TNT_DETAIL", d.tntDetail, "shader quality: 0 low, 1 normal, 2 high"),
				Setting("MUSHROOM_MIN_YIELD", d.mushroomMinYield, "TNT count where the mushroom cloud starts to form"),
				Setting("MUSHROOM_FULL_YIELD", d.mushroomFullYield, "TNT count for a fully formed mushroom cloud"),
				Setting("CLOUD_LINGER_SECS", d.cloudLingerSecs, "seconds a full mushroom cloud stays in the sky, 0 to 1800"),
			),
			"Nuclear winter" to listOf(
				Setting("NUCLEAR_WINTER", d.nuclearWinter, "soot from what burns after a big blast darkens the sky and brings ash, snow and ice"),
				Setting("WINTER_SOOT_BLOCKS", d.winterSootBlocks, "blocks burnt in a blast's fire zone that bring the winter to about 63%"),
				Setting("THERMAL_PULSE_YIELD", d.thermalPulseYield, "smallest TNT count whose thermal pulse sets fires (thermobaric blasts always do)"),
				Setting("WINTER_HALF_LIFE_DAYS", d.winterHalfLifeDays, "in-game days for the winter to fade by half, 0.1 to 100"),
				Setting("WINTER_FREEZE", d.winterFreeze, "players out under a dark winter sky freeze, starve and die of frostbite (a roof or a fire nearby saves them)"),
			),
			"Destruction" to listOf(
				Setting("DEBRIS_PERCENT", d.debrisPercent, "% of destroyed blocks thrown as flying debris, 0 to 100"),
				Setting("LIFT_YIELD", d.liftYield, "yield where blasts start lifting the surface"),
				Setting("LIFT_THROWS", d.liftThrows, "max lifted blocks launched as debris"),
				Setting("MAX_THROW_SPEED", d.maxThrowSpeed, "speed cap for thrown blocks (max 3.9)"),
				Setting("MAX_FALLING", d.maxFalling, "cap on falling-block entities"),
				Setting("SCORCH", d.scorch, "scorched ground"),
				Setting("FIRE", d.fire, "secondary fires (thermobaric blasts such as the Trocano, and the thermal pulse of blasts from THERMAL_PULSE_YIELD up)"),
				Setting("KNOCKBACK", d.knockback, "knockback multiplier"),
				Setting("SHOCK_SHADOW", d.shockShadow, "hills and buildings shield what is behind them from the shock"),
				Setting("COLLAPSE", d.collapse, "the shock breaks building walls and unsupported blocks collapse"),
			),
			"Tsunami" to listOf(
				Setting("TSUNAMI", d.tsunami, "blasts in water make tsunamis"),
				Setting("TSUNAMI_MIN_YIELD", d.tsunamiMinYield, "smallest blast that makes a wave"),
				Setting("TSUNAMI_MAX_HEIGHT", d.tsunamiMaxHeight, "wave height cap in blocks, 2 to 64"),
				Setting("TSUNAMI_FLOOD", d.tsunamiFlood, "coastal flooding"),
				Setting("TSUNAMI_SHADER", d.tsunamiShader, "foamy crest shader on waves"),
			),
			"Drones" to listOf(
				Setting("KAMIKAZE_DRONE", d.kamikazeDrone, "enable kamikaze drones"),
				Setting("DRONE_PAYLOAD_TIER", d.dronePayloadTier, "TNT multiplier: ${DroneMath.payloadTiers.joinToString()}"),
				Setting("DRONE_SPEED", d.droneSpeed, "Speed % (30-150)"),
				Setting("DRONE_ACCEL", d.droneAccel, "Acceleration % (5-100)"),
				Setting("DRONE_INERTIA", d.droneInertia, "Inertia % (0-95)"),
				Setting("DRONE_WIND", d.droneWind, "Wind % (0-200)"),
				Setting("DRONE_RAIN", d.droneRain, "Rain drain × (1-5)"),
				Setting("DRONE_RECHARGE", d.droneRecharge, "Charge s / s (1-60)"),
				Setting("DRONE_FOV", d.droneFov, "FOV (40-110)"),
				Setting("DRONE_SENSITIVITY", d.droneSensitivity, "Sensitivity % (25-200)"),
				Setting("DRONE_DAMPING", d.droneDamping, "Stabilization % (0-90)"),
				Setting("DRONE_BRIGHTNESS", d.droneBrightness, "Brightness % (50-160)"),
				Setting("DRONE_CONTRAST", d.droneContrast, "Contrast % (50-160)"),
				Setting("DRONE_PALETTE", d.dronePalette, "Video (0-6)"),
				Setting("DRONE_SCALE", d.droneScale, "Scale % (70-140)"),
				Setting("DRONE_MARGIN", d.droneMargin, "Inset (0-20)"),
				Setting("DRONE_OPACITY", d.droneOpacity, "Panel opacity % (0-100)"),
				Setting("DRONE_INK", d.droneInk, "Colour (0-3)"),
				Setting("DRONE_HORIZON", d.droneHorizon, "Horizon"),
				Setting("DRONE_TELEMETRY", d.droneTelemetry, "Telemetry"),
				Setting("DRONE_LEDS", d.droneLeds, "LEDs"),
				Setting("DRONE_PARTICLES", d.droneParticles, "Rotor particles"),
				Setting("DRONE_ANIMATION", d.droneAnimation, "Body tilt"),
				Setting("DRONE_DETAIL", d.droneDetail, "Model detail"),
				Setting("DRONE_DRAW", d.droneDraw, "Draw distance (16-256)"),
				Setting("DRONE_EFFECTS", d.droneEffects, "Video effects"),
				Setting("DRONE_MOTORS", d.droneMotors, "Motors % (0-100)"),
				Setting("DRONE_ALERTS", d.droneAlerts, "Alerts % (0-100)"),
				Setting("DRONE_STATIC", d.droneStatic, "Static % (0-100)"),
				Setting("DRONE_ECHO", d.droneEcho, "Cave echo"),
				Setting("DRONE_WEATHER", d.droneWeather, "Rain sounds"),
				Setting("DRONE_HINTS", d.droneHints, "Key hints"),
				Setting("DRONE_LIMIT", d.droneLimit, "Active per player (1-64)"),
				Setting("DRONE_ACCESS", d.droneAccess, "Pilots (0-2)"),
				Setting("DRONE_SHARING", d.droneSharing, "Share marks"),
				Setting("DRONE_TOTAL", d.droneTotal, "Loaded per world (1-512)"),
				Setting("DRONE_DAMAGE", d.droneDamage, "Collision wear"),
				Setting("DRONE_RACES", d.droneRaces, "Racing"),
				Setting("DRONES", d.drones, "enable drone placement and flight"),
				Setting("DRONE_BATTERY_SECONDS", d.droneBattery, "dry flight time, 5 to 1800 seconds"),
				Setting("DRONE_RANGE", d.droneRange, "radio range, 8 to 256 blocks"),
				Setting("DRONE_NOISE", d.droneNoise, "camera interference, 0 to 1"),
			),
			"Bombs" to listOf(
				Setting("ANTHEM", d.anthem, "national anthem while the Tactical Remote menu is open"),
			),
			"Fallout" to listOf(
				Setting("FALLOUT", d.fallout, "nuclear blasts leave wind-blown radioactive fallout"),
				Setting("RADIATION_SICKNESS", d.radiationSickness, "players in fallout get radiation sickness"),
			),
			"Fire" to listOf(
				Setting("REALISTIC_FIRE", d.realisticFire, "fire spreads with the wind, chars wood, smokes and grows into firestorms"),
			),
			"Multiplayer" to listOf(
				Setting("STRIKE_OPS_ONLY", d.strikeOpsOnly, "only operators launch Tactical Remote strikes (the world host always can)"),
				Setting("STRIKE_COOLDOWN_SECS", d.strikeCooldownSecs, "seconds between a player's strikes, 0 to 3600 (the world host is exempt)"),
			),
			"Performance" to listOf(
				Setting("DEFERRED_CHUNKS", d.deferredChunks, "finish craters in chunks that load later"),
				Setting("HOLD_CHUNKS", d.holdChunks, "chunk radius kept loaded around a lit blast, 1 to 32"),
				Setting("TICK_BUDGET_MS", d.tickBudgetMs, "max server ms per tick shared across all blasts, 2 to 100"),
			),
			"Scale limits" to listOf(
				Setting("CRATER_MAX_RADIUS", d.craterMaxRadius, "crater radius cap in blocks, 16 to 512"),
				Setting("DESTRUCTION_MAX_RADIUS", d.destructionMaxRadius, "block destruction/damage radius cap, 64 to 1024"),
				Setting("VISUAL_MAX_RADIUS", d.visualMaxRadius, "shockwave/cloud visual radius cap, 256 to 4000"),
			),
			"Expert (leave alone unless you know what you are tuning)" to listOf(
				Setting("ESCAPE_SPEED", d.escapeSpeed, "fuse escape speed used for long fuses"),
				Setting("MAX_FOLD", d.maxFold, "max TNT blocks merged into one blast"),
				Setting("BREAKS_AT", d.breaksAt.joinToString(", "), "push needed to break fragile, wood, soil, masonry"),
			),
		)
		val out = StringBuilder()
		out.append("# Realistic TNT config. Edit a value and restart the game, or use the in-game screen (Mod Menu).\n")
		out.append("# Format: KEY = value. Lines starting with # are ignored.\n")
		if (isDefault) {
			out.append("# Every value below is the default. Delete this file to go back to defaults.\n")
		} else {
			out.append("# Saved from the in-game config screen. Delete this file to go back to defaults.\n")
		}
		sections.forEach { (title, settings) ->
			out.append('\n').append("# --- $title ---\n")
			settings.forEach { out.append(it.line()).append('\n') }
		}
		return out.toString()
	}

	fun parse(contents: String, warn: (String) -> Unit = {}): Tuning {
		var config = DEFAULTS
		contents.lineSequence().forEachIndexed { index, rawLine ->
			val line = rawLine.substringBefore('#').trim()
			if (line.isEmpty()) return@forEachIndexed
			val eq = line.indexOf('=')
			if (eq < 0) {
				warn("Invalid config entry on line ${index + 1}")
				return@forEachIndexed
			}
			val key = line.substring(0, eq).trim()
			val value = line.substring(eq + 1).trim()
			val updated = apply(config, key, value)
			if (updated == null) {
				warn("Invalid config entry on line ${index + 1}")
			} else {
				config = updated
			}
		}
		return config
	}

	private fun apply(config: Tuning, key: String, value: String): Tuning? = when (key) {
		"ESCAPE_SPEED" -> value.toFloatOrNull()?.takeIf { it.isFinite() && it > 0.0f }?.let { config.copy(escapeSpeed = it) }
		"MAX_FOLD" -> value.toIntOrNull()?.takeIf { it > 0 }?.let { config.copy(maxFold = it) }
		"HOLD_CHUNKS" -> value.toIntOrNull()?.takeIf { it in 1..32 }?.let { config.copy(holdChunks = it) }
		"LIFT_YIELD" -> value.toFloatOrNull()?.takeIf { it.isFinite() && it > 0.0f }?.let { config.copy(liftYield = it) }
		"BREAKS_AT" -> {
			val parts = value.split(',').map { it.trim().toDoubleOrNull() }
			if (parts.size != 4 || parts.any { it == null || !it.isFinite() || it < 0.0 }) {
				null
			} else {
				val values = parts.map { it!! }
				if ((0..2).any { values[it] >= values[it + 1] }) null else config.copy(breaksAt = values)
			}
		}
		"SCORCH" -> value.toBooleanStrictOrNull()?.let { config.copy(scorch = it) }
		"FIRE" -> value.toBooleanStrictOrNull()?.let { config.copy(fire = it) }
		"KNOCKBACK" -> value.toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0.0 }?.let { config.copy(knockback = it) }
		"MAX_FALLING" -> value.toIntOrNull()?.takeIf { it >= 0 }?.let { config.copy(maxFalling = it) }
		"TNT_FLASH" -> value.toFloatOrNull()?.takeIf { it.isFinite() && it in 0.0f..2.0f }?.let { config.copy(tntFlash = it) }
		"TNT_DISTORTION" -> value.toFloatOrNull()?.takeIf { it.isFinite() && it in 0.0f..2.0f }?.let { config.copy(tntDistortion = it) }
		"TNT_DETAIL" -> value.toIntOrNull()?.takeIf { it in 0..2 }?.let { config.copy(tntDetail = it) }
		"DEFERRED_CHUNKS" -> value.toBooleanStrictOrNull()?.let { config.copy(deferredChunks = it) }
		"TICK_BUDGET_MS" -> value.toIntOrNull()?.takeIf { it in BlastConstants.MIN_TICK_BUDGET_MS..BlastConstants.MAX_TICK_BUDGET_MS }?.let { config.copy(tickBudgetMs = it) }
		"DEBRIS_PERCENT" -> value.toIntOrNull()?.takeIf { it in 0..100 }?.let { config.copy(debrisPercent = it) }
		"LIFT_THROWS" -> value.toIntOrNull()?.takeIf { it >= 0 }?.let { config.copy(liftThrows = it) }
		"MAX_THROW_SPEED" -> value.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0.0 && it <= 3.9 }?.let { config.copy(maxThrowSpeed = it) }
		"MUSHROOM_MIN_YIELD" -> value.toFloatOrNull()?.takeIf { it.isFinite() && it > 0.0f }?.let { config.copy(mushroomMinYield = it) }
		"MUSHROOM_FULL_YIELD" -> value.toFloatOrNull()?.takeIf { it.isFinite() && it > 0.0f }?.let { config.copy(mushroomFullYield = it) }
		"CLOUD_LINGER_SECS" -> value.toFloatOrNull()?.takeIf { it.isFinite() && it in 0.0f..1800.0f }?.let { config.copy(cloudLingerSecs = it) }
		"NUCLEAR_WINTER" -> value.toBooleanStrictOrNull()?.let { config.copy(nuclearWinter = it) }
		"WINTER_SOOT_BLOCKS" -> value.toFloatOrNull()?.takeIf { it.isFinite() && it >= 1.0f }?.let { config.copy(winterSootBlocks = it) }
		"THERMAL_PULSE_YIELD" -> value.toFloatOrNull()?.takeIf { it.isFinite() && it > 0.0f }?.let { config.copy(thermalPulseYield = it) }
		"WINTER_HALF_LIFE_DAYS" -> value.toFloatOrNull()?.takeIf { it.isFinite() && it in 0.1f..100.0f }?.let { config.copy(winterHalfLifeDays = it) }
		"WINTER_FREEZE" -> value.toBooleanStrictOrNull()?.let { config.copy(winterFreeze = it) }
		"TSUNAMI" -> value.toBooleanStrictOrNull()?.let { config.copy(tsunami = it) }
		"TSUNAMI_MIN_YIELD" -> value.toFloatOrNull()?.takeIf { it.isFinite() && it > 0.0f }?.let { config.copy(tsunamiMinYield = it) }
		"TSUNAMI_MAX_HEIGHT" -> value.toIntOrNull()?.takeIf { it in 2..64 }?.let { config.copy(tsunamiMaxHeight = it) }
		"TSUNAMI_FLOOD" -> value.toBooleanStrictOrNull()?.let { config.copy(tsunamiFlood = it) }
		"TSUNAMI_SHADER" -> value.toBooleanStrictOrNull()?.let { config.copy(tsunamiShader = it) }
		"SHOCK_SHADOW" -> value.toBooleanStrictOrNull()?.let { config.copy(shockShadow = it) }
		"COLLAPSE" -> value.toBooleanStrictOrNull()?.let { config.copy(collapse = it) }
		"KAMIKAZE_DRONE" -> value.toBooleanStrictOrNull()?.let { config.copy(kamikazeDrone = it) }
		"DRONE_PAYLOAD_TIER" -> value.toIntOrNull()?.takeIf { it in DroneMath.payloadTiers }?.let { config.copy(dronePayloadTier = it) }
		"DRONE_SPEED" -> value.toIntOrNull()?.takeIf { it in 30..150 }?.let { config.copy(droneSpeed = it) }
		"DRONE_ACCEL" -> value.toIntOrNull()?.takeIf { it in 5..100 }?.let { config.copy(droneAccel = it) }
		"DRONE_INERTIA" -> value.toIntOrNull()?.takeIf { it in 0..95 }?.let { config.copy(droneInertia = it) }
		"DRONE_WIND" -> value.toIntOrNull()?.takeIf { it in 0..200 }?.let { config.copy(droneWind = it) }
		"DRONE_RAIN" -> value.toIntOrNull()?.takeIf { it in 1..5 }?.let { config.copy(droneRain = it) }
		"DRONE_RECHARGE" -> value.toIntOrNull()?.takeIf { it in 1..60 }?.let { config.copy(droneRecharge = it) }
		"DRONE_FOV" -> value.toIntOrNull()?.takeIf { it in 40..110 }?.let { config.copy(droneFov = it) }
		"DRONE_SENSITIVITY" -> value.toIntOrNull()?.takeIf { it in 25..200 }?.let { config.copy(droneSensitivity = it) }
		"DRONE_DAMPING" -> value.toIntOrNull()?.takeIf { it in 0..90 }?.let { config.copy(droneDamping = it) }
		"DRONE_BRIGHTNESS" -> value.toIntOrNull()?.takeIf { it in 50..160 }?.let { config.copy(droneBrightness = it) }
		"DRONE_CONTRAST" -> value.toIntOrNull()?.takeIf { it in 50..160 }?.let { config.copy(droneContrast = it) }
		"DRONE_PALETTE" -> value.toIntOrNull()?.takeIf { it in 0..6 }?.let { config.copy(dronePalette = it) }
		"DRONE_SCALE" -> value.toIntOrNull()?.takeIf { it in 70..140 }?.let { config.copy(droneScale = it) }
		"DRONE_MARGIN" -> value.toIntOrNull()?.takeIf { it in 0..20 }?.let { config.copy(droneMargin = it) }
		"DRONE_OPACITY" -> value.toIntOrNull()?.takeIf { it in 0..100 }?.let { config.copy(droneOpacity = it) }
		"DRONE_INK" -> value.toIntOrNull()?.takeIf { it in 0..3 }?.let { config.copy(droneInk = it) }
		"DRONE_HORIZON" -> value.toBooleanStrictOrNull()?.let { config.copy(droneHorizon = it) }
		"DRONE_TELEMETRY" -> value.toBooleanStrictOrNull()?.let { config.copy(droneTelemetry = it) }
		"DRONE_LEDS" -> value.toBooleanStrictOrNull()?.let { config.copy(droneLeds = it) }
		"DRONE_PARTICLES" -> value.toBooleanStrictOrNull()?.let { config.copy(droneParticles = it) }
		"DRONE_ANIMATION" -> value.toBooleanStrictOrNull()?.let { config.copy(droneAnimation = it) }
		"DRONE_DETAIL" -> value.toBooleanStrictOrNull()?.let { config.copy(droneDetail = it) }
		"DRONE_DRAW" -> value.toIntOrNull()?.takeIf { it in 16..256 }?.let { config.copy(droneDraw = it) }
		"DRONE_EFFECTS" -> value.toBooleanStrictOrNull()?.let { config.copy(droneEffects = it) }
		"DRONE_MOTORS" -> value.toIntOrNull()?.takeIf { it in 0..100 }?.let { config.copy(droneMotors = it) }
		"DRONE_ALERTS" -> value.toIntOrNull()?.takeIf { it in 0..100 }?.let { config.copy(droneAlerts = it) }
		"DRONE_STATIC" -> value.toIntOrNull()?.takeIf { it in 0..100 }?.let { config.copy(droneStatic = it) }
		"DRONE_ECHO" -> value.toBooleanStrictOrNull()?.let { config.copy(droneEcho = it) }
		"DRONE_WEATHER" -> value.toBooleanStrictOrNull()?.let { config.copy(droneWeather = it) }
		"DRONE_HINTS" -> value.toBooleanStrictOrNull()?.let { config.copy(droneHints = it) }
		"DRONE_LIMIT" -> value.toIntOrNull()?.takeIf { it in 1..64 }?.let { config.copy(droneLimit = it) }
		"DRONE_ACCESS" -> value.toIntOrNull()?.takeIf { it in 0..2 }?.let { config.copy(droneAccess = it) }
		"DRONE_SHARING" -> value.toBooleanStrictOrNull()?.let { config.copy(droneSharing = it) }
		"DRONE_TOTAL" -> value.toIntOrNull()?.takeIf { it in 1..512 }?.let { config.copy(droneTotal = it) }
		"DRONE_DAMAGE" -> value.toBooleanStrictOrNull()?.let { config.copy(droneDamage = it) }
		"DRONE_RACES" -> value.toBooleanStrictOrNull()?.let { config.copy(droneRaces = it) }
		"DRONES" -> value.toBooleanStrictOrNull()?.let { config.copy(drones = it) }
		"DRONE_BATTERY_SECONDS" -> value.toIntOrNull()?.takeIf { it in 5..1800 }?.let { config.copy(droneBattery = it) }
		"DRONE_RANGE" -> value.toIntOrNull()?.takeIf { it in 8..256 }?.let { config.copy(droneRange = it) }
		"DRONE_NOISE" -> value.toFloatOrNull()?.takeIf { it in 0f..1f }?.let { config.copy(droneNoise = it) }
		"ANTHEM" -> value.toBooleanStrictOrNull()?.let { config.copy(anthem = it) }
		"FALLOUT" -> value.toBooleanStrictOrNull()?.let { config.copy(fallout = it) }
		"RADIATION_SICKNESS" -> value.toBooleanStrictOrNull()?.let { config.copy(radiationSickness = it) }
		"REALISTIC_FIRE" -> value.toBooleanStrictOrNull()?.let { config.copy(realisticFire = it) }
		"STRIKE_OPS_ONLY" -> value.toBooleanStrictOrNull()?.let { config.copy(strikeOpsOnly = it) }
		"STRIKE_COOLDOWN_SECS" -> value.toIntOrNull()?.takeIf { it in 0..3600 }?.let { config.copy(strikeCooldownSecs = it) }
		"CRATER_MAX_RADIUS" -> value.toIntOrNull()?.takeIf { it in 16..512 }?.let { config.copy(craterMaxRadius = it) }
		"DESTRUCTION_MAX_RADIUS" -> value.toIntOrNull()?.takeIf { it in 64..1024 }?.let { config.copy(destructionMaxRadius = it) }
		"VISUAL_MAX_RADIUS" -> value.toIntOrNull()?.takeIf { it in 256..4000 }?.let { config.copy(visualMaxRadius = it) }
		// Claude M18: the volumetric weather clouds were removed; old config files keep loading quietly.
		"VOLUMETRIC_CLOUDS", "CLOUD_PUSH_MIN_YIELD" -> config
		else -> null
	}
}
