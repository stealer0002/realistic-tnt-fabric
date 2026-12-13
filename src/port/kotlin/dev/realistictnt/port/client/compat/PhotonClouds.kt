package dev.realistictnt.port.client.compat

/** Cloud-layer profile for Photon shader packs. */
object PhotonClouds : PackCloudProfile {
	private val photonName = Regex("(?:^|[^a-z0-9])photon(?:$|[^a-z0-9])")

	override fun matches(name: String): Boolean = photonName.containsMatchIn(name)

	override fun layer(options: Map<String, String>, vanillaHeight: Float): Float? {
		val normalized = options.entries.associate { (key, value) -> key.uppercase() to value.trim() }

		fun enabled(key: String, default: Boolean): Boolean = normalized[key]?.let { value ->
			when (value.lowercase()) {
				"true", "1", "on", "yes" -> true
				"false", "0", "off", "no" -> false
				else -> default
			}
		} ?: default

		// Photon v1.4's BLOCKY_CLOUDS_ALTITUDE is already Minecraft world Y (default 192).
		// Its second layer is a separate, higher volume, so choose the lower enabled one.
		val blockyCloudsEnabled = enabled("BLOCKY_CLOUDS", false)
		if (blockyCloudsEnabled) {
			val first = normalized["BLOCKY_CLOUDS_ALTITUDE"]?.toFloatOrNull() ?: 192f
			val layers = mutableListOf(first)
			if (enabled("BLOCKY_CLOUDS_LAYER_2", false)) {
				layers += normalized["BLOCKY_CLOUDS_ALTITUDE_2"]?.toFloatOrNull() ?: 280f
			}
			return layers.filter(Float::isFinite).minOrNull() ?: vanillaHeight
		}

		// Photon volumetric/planar CLOUDS_*_ALTITUDE values are atmospheric radii in
		// meters (e.g. cumulus 1200, altocumulus 3200, cirrus 6000); the GLSL does not
		// expose a direct Minecraft block-Y mapping for these camera-relative layers.
		// Retain the game's vanilla cloud height when those shader cloud layers are active.
		val atmosphericClouds = listOf(
			"CLOUDS_CUMULUS",
			"CLOUDS_CUMULUS_CONGESTUS",
			"CLOUDS_ALTOCUMULUS",
			"CLOUDS_CIRRUS",
			"CLOUDS_NOCTILUCENT",
		).any { enabled(it, default = true) }

		return if (atmosphericClouds) vanillaHeight else null
	}
}
