package dev.realistictnt.port.client.compat

/** Describes how one shader pack positions its cloud layer. */
interface PackCloudProfile {
	fun matches(name: String): Boolean

	/** World-space cloud altitude, or null when this pack has no safe layer to warp. */
	fun layer(options: Map<String, String>, vanillaHeight: Float): Float?
}
