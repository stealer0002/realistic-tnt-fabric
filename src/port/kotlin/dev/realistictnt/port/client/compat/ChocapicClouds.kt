package dev.realistictnt.port.client.compat

/** Cloud layer mapping for the Chocapic13 V9.1 shader pack. */
object ChocapicClouds : PackCloudProfile {
	private const val CHOCAPIC_V9_CLOUD_Y = 1500f

	override fun matches(name: String): Boolean {
		val normalized = name.lowercase()
		return "chocapic13" in normalized && "v9.1" in normalized && "bliss" !in normalized
	}

	override fun layer(options: Map<String, String>, vanillaHeight: Float): Float? {
		// In this pack the shader declares VOLUMETRIC_CLOUDS on by default, and
		// shaders.properties exposes that exact switch on its Clouds screen.
		val cloudOption = options.entries.firstOrNull { it.key.equals("VOLUMETRIC_CLOUDS", ignoreCase = true) }?.value
		if (cloudOption != null && cloudOption.isDisabledOption()) return null

		// lib/volumetricClouds.glsl places the base volume at world Y=1500 and
		// caps it at 3200. The separate cirrus band at 5500 is higher, so the
		// gameplay interaction layer is the nearest (lower) base-cloud volume.
		// These coordinates use cameraPosition/world coordinates in block units,
		// so they map directly to Minecraft world Y rather than vanillaHeight.
		return CHOCAPIC_V9_CLOUD_Y
	}

	private fun String.isDisabledOption(): Boolean = when (trim().lowercase()) {
		"false", "off", "0", "no", "disabled" -> true
		else -> false
	}
}
