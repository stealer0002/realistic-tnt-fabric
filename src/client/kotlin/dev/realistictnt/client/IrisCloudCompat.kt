package dev.realistictnt.client

import dev.realistictnt.RealisticTnt
import dev.realistictnt.client.compat.AstraLexClouds
import dev.realistictnt.client.compat.BlissClouds
import dev.realistictnt.client.compat.ChocapicClouds
import dev.realistictnt.client.compat.ComplementaryReimaginedClouds
import dev.realistictnt.client.compat.ComplementaryUnboundClouds
import dev.realistictnt.client.compat.PackCloudProfile
import dev.realistictnt.client.compat.PhotonClouds
import dev.realistictnt.client.compat.SildurClouds
import dev.realistictnt.client.compat.SolasClouds
import net.fabricmc.loader.api.FabricLoader
import java.lang.reflect.Method
import java.util.Optional

/** Optional Iris 1.11.7 access. Reflection uses its named public API, so Iris remains an optional dependency. */
internal object IrisCloudCompat {
	data class Snapshot(
		val packName: String?,
		val profileName: String,
		val layer: Float?,
		val options: Map<String, String>,
	)

	private data class CachedPack(
		val instance: Any,
		val name: String,
		val options: Map<String, String>,
		val profileName: String,
		val profile: PackCloudProfile?,
		var layerHeightInput: Float = Float.NaN,
		var layerOverworld: Boolean = false,
		var layerResolved: Boolean = false,
		var layer: Float? = null,
		var snapshot: Snapshot? = null,
	)

	private val profiles: List<Pair<String, PackCloudProfile>> = listOf(
		"BlissClouds" to BlissClouds,
		"PhotonClouds" to PhotonClouds,
		"ChocapicClouds" to ChocapicClouds,
		"ComplementaryReimaginedClouds" to ComplementaryReimaginedClouds,
		"ComplementaryUnboundClouds" to ComplementaryUnboundClouds,
		"SolasClouds" to SolasClouds,
		"SildurClouds" to SildurClouds,
		"AstraLexClouds" to AstraLexClouds,
	)

	private val irisClass: Class<*>? by lazy {
		if (!FabricLoader.getInstance().isModLoaded("iris")) null
		else try { Class.forName("net.irisshaders.iris.Iris") }
		catch (e: ReflectiveOperationException) {
			RealisticTnt.LOGGER.warn("Iris cloud integration unavailable", e)
			null
		}
	}
	private val api: Any? by lazy {
		if (!FabricLoader.getInstance().isModLoaded("iris")) null
		else try {
			val apiClass = Class.forName("net.irisshaders.iris.api.v0.IrisApi")
			apiClass.getMethod("getInstance").invoke(null)
		} catch (e: ReflectiveOperationException) {
			RealisticTnt.LOGGER.warn("Iris API unavailable", e)
			null
		}
	}
	private val shaderPackInUse: Method? by lazy {
		api?.javaClass?.getMethod("isShaderPackInUse")
	}
	private val currentPackName: Method? by lazy {
		irisClass?.getMethod("getCurrentPackName")
	}
	private val currentPack: Method? by lazy {
		irisClass?.getMethod("getCurrentPack")
	}

	private val vanillaSnapshot = Snapshot(null, "Vanilla", null, emptyMap())
	@Volatile private var cachedPack: CachedPack? = null
	@Volatile private var lastSnapshot = vanillaSnapshot

	/** Cheap active-pack check used by the vanilla cloud route. */
	fun active(): Boolean = try {
		shaderPackInUse?.invoke(api) == true
	} catch (e: ReflectiveOperationException) {
		warnOnce("Iris active-pack check failed", e)
		false
	}

	@Synchronized
	fun snapshot(vanillaHeight: Float, overworldSky: Boolean): Snapshot {
		if (!active()) return vanillaSnapshot.also { lastSnapshot = it }
		val handle = try {
			(currentPack?.invoke(null) as? Optional<*>)?.orElse(null)
		} catch (e: ReflectiveOperationException) {
			warnOnce("Iris current-pack lookup failed", e)
			null
		} ?: return Snapshot("Unknown Iris pack", "Generic", vanillaHeight.takeIf { overworldSky && it.isFinite() }, emptyMap())
			.also { lastSnapshot = it }

		var selected = cachedPack
		if (selected?.instance !== handle) {
			val name = stripFormatting(runCatching { currentPackName?.invoke(null) as? String }.getOrNull().orEmpty())
			val activeName = name.ifBlank { "Unknown Iris pack" }
			val options = readEffectiveOptions(handle)
			val matched = profiles.firstOrNull { (_, profile) -> profile.matches(activeName.lowercase()) }
			selected = CachedPack(
				instance = handle,
				name = activeName,
				options = options,
				profileName = matched?.first ?: "Generic",
				profile = matched?.second,
			)
			cachedPack = selected
			RealisticTnt.LOGGER.info("Iris cloud pack detected: '{}'; profile={}", activeName, selected.profileName)
		}

		val resolved = selected ?: return lastSnapshot
		if (!resolved.layerResolved || resolved.layerHeightInput != vanillaHeight || resolved.layerOverworld != overworldSky) {
			resolved.layerHeightInput = vanillaHeight
			resolved.layerOverworld = overworldSky
			resolved.layer = if (!overworldSky || !vanillaHeight.isFinite()) null else if (resolved.profile == null) {
				vanillaHeight
			} else {
				try { resolved.profile.layer(resolved.options, vanillaHeight) }
				catch (e: RuntimeException) {
					warnOnce("Cloud layer lookup failed for ${resolved.name}", e)
					null
				}
			}
			resolved.layerResolved = true
			resolved.snapshot = Snapshot(resolved.name, resolved.profileName, resolved.layer, resolved.options)
		}
		return (resolved.snapshot ?: lastSnapshot).also { lastSnapshot = it }
	}

	/** Cheap last-result access for the QA harness; call snapshot from the render path first. */
	@JvmStatic
	fun qaSnapshot(): Map<String, Any?> = mapOf(
		"shaderPackInUse" to active(),
		"detectedPack" to lastSnapshot.packName,
		"profile" to lastSnapshot.profileName,
		"activeLayerY" to lastSnapshot.layer,
		"effectiveOptions" to lastSnapshot.options,
	)

	private fun readEffectiveOptions(pack: Any): Map<String, String> {
		return try {
			val packOptions = pack.javaClass.getMethod("getShaderPackOptions").invoke(pack)
			val optionValues = packOptions.javaClass.getMethod("getOptionValues").invoke(packOptions)
			val mutableValues = optionValues.javaClass.getMethod("mutableCopy").invoke(optionValues)
			val strings = mutableValues.javaClass.getMethod("getStringValues").invoke(mutableValues) as? Map<*, *>
			val booleans = mutableValues.javaClass.getMethod("getBooleanValues").invoke(mutableValues) as? Map<*, *>
			buildMap {
				strings.orEmpty().forEach { (key, value) -> if (key is String && value != null) put(key, value.toString()) }
				booleans.orEmpty().forEach { (key, value) -> if (key is String && value != null) put(key, value.toString()) }
			}
		} catch (e: ReflectiveOperationException) {
			warnOnce("Could not read effective Iris shader-pack options", e)
			emptyMap()
		}
	}

	private fun stripFormatting(value: String): String = value.replace(Regex("§[0-9A-FK-ORa-fk-or]"), "").trim()

	private val warned = mutableSetOf<String>()
	@Synchronized private fun warnOnce(message: String, error: Throwable) {
		if (warned.add(message)) RealisticTnt.LOGGER.warn(message, error)
	}
}
