package dev.realistictnt.port.client.compat

/** Cloud-layer mapping for Complementary Reimagined r5.x. */
object ComplementaryReimaginedClouds : PackCloudProfile {
	private val packName = Regex("(?:^|[^a-z0-9])complementary[ _-]*reimagined(?:$|[^a-z0-9])")

	override fun matches(name: String): Boolean =
		packName.containsMatchIn(name.lowercase().replace(Regex("§."), ""))

	override fun layer(options: Map<String, String>, vanillaHeight: Float): Float? {
		// common.glsl uses style 1 for Reimagined and style 3 for Unbound. This pack
		// defaults SHADER_STYLE to 1; pass that default into the shared resolver only
		// when the options do not already specify the setting (case-insensitively).
		val resolvedOptions = if (options.keys.any { it.equals("SHADER_STYLE", ignoreCase = true) }) {
			options
		} else {
			options + ("SHADER_STYLE" to "1")
		}
		return ComplementaryUnboundClouds.layer(resolvedOptions, vanillaHeight)
	}
}
