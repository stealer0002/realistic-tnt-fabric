package dev.realistictnt.port.client.compat

/** Cloud-layer mapping for Sildur's Vibrant shaders in run/shaderpacks. */
object SildurClouds : PackCloudProfile {
	override fun matches(name: String): Boolean {
		val normalized = name.lowercase()
			.replace(Regex("§."), "")
			.replace(Regex("[^a-z0-9]+"), " ")
			.trim()

		// Match the Vibrant family independent of release/version suffix, while avoiding
		// Sildur's other shader families (Enhanced, Fabulous, etc.).
		return Regex("(?:^| )sildur(?:$| )").containsMatchIn(normalized) &&
			Regex("(?:^| )vibrant(?:$| )").containsMatchIn(normalized)
	}

	override fun layer(options: Map<String, String>, vanillaHeight: Float): Float? {
		val normalized = options.entries.associate { (key, value) -> key.lowercase() to value.trim() }
		val mode = normalized["clouds"]?.toIntOrNull() ?: DEFAULT_CLOUD_MODE

		// shaders.settings defines Clouds as 3 by default, with 0=off, 1=vanilla,
		// 2=2D, 3=volumetric lighting clouds, and 4=2D+volumetric.
		return when (mode) {
			0 -> null
			1, 2 -> vanillaHeight.takeIf(Float::isFinite)
			3, 4 -> normalized["cloud_height"]?.toFloatOrNull()
				?.takeIf(Float::isFinite)
				?: DEFAULT_VOLUMETRIC_CLOUD_HEIGHT
			else -> null
		}
	}

	private const val DEFAULT_CLOUD_MODE = 3
	private const val DEFAULT_VOLUMETRIC_CLOUD_HEIGHT = 256f
}
