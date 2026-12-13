package dev.realistictnt.port.client.compat

/** Cloud layer mapping for Solas Shader V3.9. */
object SolasClouds : PackCloudProfile {
	private val solasName = Regex("(?:^|[^a-z0-9])solas(?:$|[^a-z0-9])")

	override fun matches(name: String): Boolean {
		val normalized = name.lowercase().replace(Regex("§."), "")
		return solasName.containsMatchIn(normalized) && "shader" in normalized &&
			Regex("(?:^|[^a-z0-9])v?3[._-]9(?:$|[^a-z0-9])").containsMatchIn(normalized)
	}

	override fun layer(options: Map<String, String>, vanillaHeight: Float): Float? {
		val normalized = options.entries.associate { (key, value) -> key.uppercase() to value.trim() }

		fun enabled(key: String, default: Boolean): Boolean = normalized[key]?.let { value ->
			when (value.lowercase()) {
				"true", "1", "on", "yes", "enabled" -> true
				"false", "0", "off", "no", "disabled" -> false
				else -> default
			}
		} ?: default

		fun number(key: String, default: Float): Float =
			normalized[key]?.toFloatOrNull()?.takeIf(Float::isFinite) ?: default

		// common.glsl enables these two shader layers by default. VANILLA_CLOUDS is
		// explicitly commented out there, so the game's vanilla cloud plane is absent.
		val volumeOn = enabled("VOLUMETRIC_CLOUDS", true)
		val planarOn = enabled("PLANAR_CLOUDS", true)
		val vanillaOn = enabled("VANILLA_CLOUDS", false)
		if (!volumeOn && !planarOn) return if (vanillaOn) vanillaHeight else null

		// VC_HEIGHT (default 190) is fed directly into planes against cameraPosition.y
		// and rayPos.y, so it is Minecraft world Y in blocks. PLANAR_CLOUDS_HEIGHT
		// (default 700) scales normalized world-ray projection for atmospheric sampling;
		// it is not a plane altitude in block coordinates, so it has no direct Y mapping.
		val volumeBase = number("VC_HEIGHT", 190f)
		return if (volumeOn) volumeBase else vanillaHeight
	}
}
