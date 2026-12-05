package dev.realistictnt.core

import java.nio.file.Files
import java.nio.file.Path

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
	val debrisPercent: Int = BlastConstants.DEBRIS_PERCENT.toInt(),
	val liftThrows: Int = BlastConstants.LIFT_THROWS,
	val maxThrowSpeed: Double = BlastConstants.DEFAULT_MAX_THROW_SPEED,
	val mushroomMinYield: Float = BlastConstants.MUSHROOM_MIN_YIELD,
	val mushroomFullYield: Float = BlastConstants.MUSHROOM_FULL_YIELD,
	val tsunami: Boolean = BlastConstants.DEFAULT_TSUNAMI,
	val tsunamiMinYield: Float = BlastConstants.TSUNAMI_MIN_YIELD,
	val tsunamiMaxHeight: Int = BlastConstants.TSUNAMI_MAX_HEIGHT,
	val tsunamiFlood: Boolean = BlastConstants.DEFAULT_TSUNAMI_FLOOD,
	val tsunamiShader: Boolean = BlastConstants.DEFAULT_TSUNAMI_SHADER,
	val craterMaxRadius: Int = BlastConstants.DEFAULT_CRATER_MAX_RADIUS,
	val destructionMaxRadius: Int = BlastConstants.DEFAULT_DESTRUCTION_MAX_RADIUS,
	val visualMaxRadius: Int = BlastConstants.DEFAULT_VISUAL_MAX_RADIUS,
)

object BlastConfig {
	val DEFAULTS = Tuning()

	@Volatile
	private var current: Tuning = DEFAULTS

	fun get(): Tuning = current

	fun setForTest(tuning: Tuning) {
		current = tuning
	}

	fun load(configDir: Path, warn: (String) -> Unit = {}): Tuning {
		val path = configDir.resolve("realistic_tnt.conf")
		if (!Files.exists(path)) {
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
		"DEBRIS_PERCENT" -> value.toIntOrNull()?.takeIf { it in 0..100 }?.let { config.copy(debrisPercent = it) }
		"LIFT_THROWS" -> value.toIntOrNull()?.takeIf { it >= 0 }?.let { config.copy(liftThrows = it) }
		"MAX_THROW_SPEED" -> value.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0.0 && it <= 3.9 }?.let { config.copy(maxThrowSpeed = it) }
		"MUSHROOM_MIN_YIELD" -> value.toFloatOrNull()?.takeIf { it.isFinite() && it > 0.0f }?.let { config.copy(mushroomMinYield = it) }
		"MUSHROOM_FULL_YIELD" -> value.toFloatOrNull()?.takeIf { it.isFinite() && it > 0.0f }?.let { config.copy(mushroomFullYield = it) }
		"TSUNAMI" -> value.toBooleanStrictOrNull()?.let { config.copy(tsunami = it) }
		"TSUNAMI_MIN_YIELD" -> value.toFloatOrNull()?.takeIf { it.isFinite() && it > 0.0f }?.let { config.copy(tsunamiMinYield = it) }
		"TSUNAMI_MAX_HEIGHT" -> value.toIntOrNull()?.takeIf { it in 2..64 }?.let { config.copy(tsunamiMaxHeight = it) }
		"TSUNAMI_FLOOD" -> value.toBooleanStrictOrNull()?.let { config.copy(tsunamiFlood = it) }
		"TSUNAMI_SHADER" -> value.toBooleanStrictOrNull()?.let { config.copy(tsunamiShader = it) }
		"CRATER_MAX_RADIUS" -> value.toIntOrNull()?.takeIf { it in 16..512 }?.let { config.copy(craterMaxRadius = it) }
		"DESTRUCTION_MAX_RADIUS" -> value.toIntOrNull()?.takeIf { it in 64..1024 }?.let { config.copy(destructionMaxRadius = it) }
		"VISUAL_MAX_RADIUS" -> value.toIntOrNull()?.takeIf { it in 256..4000 }?.let { config.copy(visualMaxRadius = it) }
		// Claude M18: the volumetric weather clouds were removed; old config files keep loading quietly.
		"VOLUMETRIC_CLOUDS", "CLOUD_PUSH_MIN_YIELD" -> config
		else -> null
	}
}
