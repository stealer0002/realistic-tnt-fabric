package dev.realistictnt.port.client.compat

/** Cloud-height profile for the AstraLex v93 pack bundled in run/shaderpacks. */
object AstraLexClouds : PackCloudProfile {
	private val astraLexName = Regex("(?:^|[^a-z0-9])astralex(?:$|[^a-z0-9])")

	override fun matches(name: String): Boolean {
		val normalized = name.lowercase().replace(Regex("§."), "")
		return astraLexName.containsMatchIn(normalized)
	}

	override fun layer(options: Map<String, String>, vanillaHeight: Float): Float? {
		val normalized = options.entries.associate { (key, value) -> key.uppercase() to value.trim() }
		val mode = normalized["REALISTIC_CLOUDS"]?.toIntOrNull() ?: 1 // globalSettings.glsl default

		return when (mode) {
			0 -> vanillaHeight // Vanilla geometry; Minecraft supplies its configured world Y.
			1 -> {
				// ovclouds.glsl builds a ray-marched plane relative to the camera. CLOUD_HEIGHT
				// scales that camera-altitude-dependent offset; it is not an absolute block Y.
				// There is no stable world-height conversion, so use the game's cloud plane.
				vanillaHeight
			}
			else -> null // Mode 2 is not implemented as a cloud renderer in this pack's GLSL.
		}
	}
}
