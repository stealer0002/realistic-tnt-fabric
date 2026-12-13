package dev.realistictnt.port.client.compat

/** Cloud-layer mapping for Complementary Unbound r5.x. */
object ComplementaryUnboundClouds : PackCloudProfile {
	private const val DEFAULT_STYLE_DEFINE = -1
	private const val UNBOUND_STYLE = 3
	private const val REIMAGINED_STYLE = 1
	private const val VANILLA_STYLE = 50
	private const val DEFAULT_SHADER_STYLE = 4
	private const val DEFAULT_CLOUD_ALT1 = 192f
	private const val DEFAULT_CLOUD_ALT2 = 288f
	private const val VANILLA_REFERENCE_HEIGHT = 192f

	private val packName = Regex("(?:^|[^a-z0-9])complementary[ _-]*unbound(?:$|[^a-z0-9])")

	override fun matches(name: String): Boolean {
		val normalized = name.lowercase().replace(Regex("§."), "")
		return packName.containsMatchIn(normalized)
	}

	override fun layer(options: Map<String, String>, vanillaHeight: Float): Float? {
		val normalized = options.entries.associate { (key, value) -> key.uppercase() to value.trim() }
		fun int(key: String, default: Int): Int = normalized[key]?.toIntOrNull() ?: default
		fun float(key: String, default: Float): Float = normalized[key]?.toFloatOrNull() ?: default
		fun enabled(key: String, default: Boolean): Boolean = normalized[key]?.lowercase()?.let {
			when (it) {
				"true", "1", "on", "yes" -> true
				"false", "0", "off", "no" -> false
				else -> default
			}
		} ?: default

		val styleDefine = int("CLOUD_STYLE_DEFINE", DEFAULT_STYLE_DEFINE)
		val effectiveStyle = if (styleDefine == DEFAULT_STYLE_DEFINE) {
			// common.glsl maps Visual Style 4 to Unbound and 1 to Reimagined.
			if (int("SHADER_STYLE", DEFAULT_SHADER_STYLE) == 1) REIMAGINED_STYLE else UNBOUND_STYLE
		} else styleDefine
		if (effectiveStyle == 0) return null

		if (effectiveStyle == VANILLA_STYLE) return vanillaHeight.takeIf(Float::isFinite)
		if (effectiveStyle != UNBOUND_STYLE && effectiveStyle != REIMAGINED_STYLE) return null
		if (int("CLOUD_QUALITY", 2) <= 0) return null

		// common.glsl uses Minecraft cloudHeight (192 by default) as its reference,
		// adding cloudHeight - 192 to both configured altitudes. These are therefore
		// world Y values in blocks, unlike atmospheric/camera-relative cloud distances.
		val cloudHeightOffset = vanillaHeight - VANILLA_REFERENCE_HEIGHT
		val layer1 = float("CLOUD_ALT1", DEFAULT_CLOUD_ALT1) + cloudHeightOffset
		if (!layer1.isFinite()) return null
		if (effectiveStyle == UNBOUND_STYLE) return layer1

		if (!enabled("DOUBLE_REIM_CLOUDS", false)) return layer1
		val layer2 = float("CLOUD_ALT2", DEFAULT_CLOUD_ALT2) + cloudHeightOffset
		val layers = listOf(layer1, layer2).filter(Float::isFinite)
		if (layers.isEmpty()) return null

		// The lower layer beneath the vanilla cloud plane is the relevant first
		// gameplay interaction; if both are above it, use the nearer (lower) one.
		return layers.filter { it <= vanillaHeight }.maxOrNull() ?: layers.minOrNull()
	}
}
