package dev.realistictnt.port.client.compat

/** Cloud world-height profile for Bliss v2.1.2 (the Chocapic13 edit in run/shaderpacks). */
object BlissClouds : PackCloudProfile {
	override fun matches(name: String): Boolean {
		// Match the distinctive edit name, so unrelated Bliss packs and Chocapic packs do not collide.
		val normalized = name.lowercase()
			.replace(Regex("§."), "")
			.replace(Regex("[^a-z0-9]+"), "_")
			.trim('_')
		return normalized.contains("bliss") &&
			normalized.contains("chocapic13") &&
			normalized.contains("shaders_edit")
	}

	override fun layer(options: Map<String, String>, vanillaHeight: Float): Float? {
		if (!options.enabled("VOLUMETRIC_CLOUDS", default = true)) return null

		val layer0Enabled = options.enabled("CloudLayer0", default = true)
		val layer1Enabled = options.enabled("CloudLayer1", default = true)
		val layer2Enabled = options.enabled("CloudLayer2", default = true)

		// Bliss raymarches against absolute world positions; these height options are block Y values,
		// not camera-relative offsets. vanillaHeight is therefore intentionally not added to them.
		val layer0Min = options.float("CloudLayer0_height", 250f)
		val layer0Max = layer0Min + CLOUD_LAYER_WIDTH
		val layer1Min = maxOf(options.float("CloudLayer1_height", 500f), layer0Max)
		val layer1Max = layer1Min + CLOUD_LAYER_WIDTH
		val layer2Min = maxOf(options.float("CloudLayer2_height", 2000f), layer1Max)

		// The first enabled layer is the nearest lower cloud layer in the pack's stacked sky.
		return when {
			layer0Enabled -> layer0Min
			layer1Enabled -> layer1Min
			layer2Enabled -> layer2Min
			else -> null
		}
	}

	private fun Map<String, String>.enabled(key: String, default: Boolean): Boolean =
		this[key]?.trim()?.lowercase()?.let { value ->
			when (value) {
				"true", "on", "1", "yes" -> true
				"false", "off", "0", "no" -> false
				else -> default
			}
		} ?: default

	private fun Map<String, String>.float(key: String, default: Float): Float =
		this[key]?.trim()?.toFloatOrNull()?.takeIf(Float::isFinite) ?: default

	private const val CLOUD_LAYER_WIDTH = 100f
}
