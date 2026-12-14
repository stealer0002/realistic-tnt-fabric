package dev.realistictnt.client

import dev.realistictnt.RealisticTnt
import dev.realistictnt.client.compat.AstraLexClouds
import dev.realistictnt.client.compat.BlissClouds
import dev.realistictnt.client.compat.ChocapicClouds
import dev.realistictnt.client.compat.ComplementaryReimaginedClouds
import dev.realistictnt.client.compat.ComplementaryUnboundClouds
import dev.realistictnt.client.compat.IrisCloudShaderPatcher
import dev.realistictnt.client.compat.PackCloudProfile
import dev.realistictnt.client.compat.PhotonClouds
import dev.realistictnt.client.compat.SildurClouds
import dev.realistictnt.client.compat.SolasClouds
import net.fabricmc.loader.api.FabricLoader
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.EnumMap
import java.util.Optional

/** Optional Iris 1.11.7 access. Reflection uses its named public API, so Iris remains an optional dependency. */
internal object IrisCloudCompat {
	data class Snapshot(
		val packName: String?,
		val profileName: String,
		val layer: Float?,
		val options: Map<String, String>,
		val nativePatched: Boolean = false,
		val patchedRules: List<String> = emptyList(),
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
		var nativePatched: Boolean = false,
		var patchedRules: List<String> = emptyList(),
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
	private val irisApiClass: Class<*>? by lazy {
		if (!FabricLoader.getInstance().isModLoaded("iris")) null
		else try { Class.forName("net.irisshaders.iris.api.v0.IrisApi") }
		catch (e: ReflectiveOperationException) {
			RealisticTnt.LOGGER.warn("Iris API unavailable", e)
			null
		}
	}
	private val api: Any? by lazy {
		try {
			irisApiClass?.getMethod("getInstance")?.invoke(null)
		} catch (e: ReflectiveOperationException) {
			RealisticTnt.LOGGER.warn("Iris API unavailable", e)
			null
		}
	}
	private val shaderPackInUse: Method? by lazy {
		try { irisApiClass?.getMethod("isShaderPackInUse") }
		catch (e: ReflectiveOperationException) { warnOnce("Iris isShaderPackInUse lookup failed", e); null }
	}
	private val currentPackName: Method? by lazy {
		try { irisClass?.getMethod("getCurrentPackName") }
		catch (e: ReflectiveOperationException) { warnOnce("Iris getCurrentPackName lookup failed", e); null }
	}
	private val currentPack: Method? by lazy {
		try { irisClass?.getMethod("getCurrentPack") }
		catch (e: ReflectiveOperationException) { warnOnce("Iris getCurrentPack lookup failed", e); null }
	}
	private val patchShaderTypeFragment: Any? by lazy(LazyThreadSafetyMode.PUBLICATION) {
		if (!FabricLoader.getInstance().isModLoaded("iris")) null
		else try {
			Class.forName("net.irisshaders.iris.pipeline.transform.PatchShaderType").getField("FRAGMENT").get(null)
		} catch (e: ReflectiveOperationException) {
			warnOnce("Iris PatchShaderType.FRAGMENT lookup failed", e)
			null
		}
	}
	private val getPipelineManager: Method? by lazy {
		try {
			irisClass?.getMethod("getPipelineManager")
		} catch (e: ReflectiveOperationException) {
			warnOnce("Iris.getPipelineManager lookup failed", e)
			null
		}
	}
	private val getPipelineNullable: Method? by lazy {
		if (!FabricLoader.getInstance().isModLoaded("iris")) null
		else try {
			Class.forName("net.irisshaders.iris.pipeline.PipelineManager").getMethod("getPipelineNullable")
		} catch (e: ReflectiveOperationException) {
			warnOnce("Iris PipelineManager.getPipelineNullable lookup failed", e)
			null
		}
	}
	private val irisRenderingPipelineClass: Class<*>? by lazy {
		if (!FabricLoader.getInstance().isModLoaded("iris")) null
		else try {
			Class.forName("net.irisshaders.iris.pipeline.IrisRenderingPipeline")
		} catch (e: ReflectiveOperationException) {
			warnOnce("IrisRenderingPipeline lookup failed", e)
			null
		}
	}
	private val renderTargetsField: Field? by lazy {
		try {
			irisRenderingPipelineClass?.getDeclaredField("renderTargets")?.apply { isAccessible = true }
		} catch (e: ReflectiveOperationException) {
			warnOnce("Iris renderTargets field lookup failed", e)
			null
		}
	}
	private val getDepthNoTranslucents: Method? by lazy {
		if (!FabricLoader.getInstance().isModLoaded("iris")) null
		else try {
			Class.forName("net.irisshaders.iris.targets.RenderTargets").getMethod("getDepthTextureNoTranslucents")
		} catch (e: ReflectiveOperationException) {
			warnOnce("Iris RenderTargets.getDepthTextureNoTranslucents lookup failed", e)
			null
		}
	}

	private val vanillaSnapshot = Snapshot(null, "Vanilla", null, emptyMap(), false, emptyList())
	@Volatile private var cachedPack: CachedPack? = null
	@Volatile private var lastSnapshot = vanillaSnapshot
	@Volatile private var lastCompilingPackInstance: Any? = null
	@Volatile private var lastCompilingPackName: String? = null
	private val rememberedPackRules = HashMap<String, MutableSet<String>>()

	/** Cheap active-pack check used by the vanilla cloud route. */
	fun active(): Boolean = try {
		val instance = api ?: return false
		shaderPackInUse?.invoke(instance) == true
	} catch (e: ReflectiveOperationException) {
		warnOnce("Iris active-pack check failed", e)
		false
	}

	private val getSunPathRotation: Method? by lazy {
		try { irisApiClass?.getMethod("getSunPathRotation") }
		catch (e: ReflectiveOperationException) { warnOnce("Iris getSunPathRotation lookup failed", e); null }
	}

	/** Active pack's sunPathRotation in degrees, 0 with no pack (vanilla sun path). */
	fun sunPathRotation(): Float = try {
		val instance = api ?: return 0f
		if (!active()) 0f else (getSunPathRotation?.invoke(instance) as? Float) ?: 0f
	} catch (e: ReflectiveOperationException) {
		warnOnce("Iris sunPathRotation lookup failed", e)
		0f
	}

	@Volatile private var depthTexIdClass: Class<*>? = null
	@Volatile private var depthTexIdGetter: Method? = null

	/**
	 * Iris pre-translucency depth GL texture ID from the active rendering pipeline
	 * (handles both raw int and Iris 1.8 DepthTexture.getTextureId()), or 0 if unavailable.
	 */
	fun opaqueDepthTextureId(): Int = try {
		if (!active()) 0
		else {
			val pm = getPipelineManager?.invoke(null)
			val pipeline = if (pm != null) getPipelineNullable?.invoke(pm) else null
			if (pipeline != null && irisRenderingPipelineClass?.isInstance(pipeline) == true) {
				val rt = renderTargetsField?.get(pipeline)
				val depthObj = if (rt != null) getDepthNoTranslucents?.invoke(rt) else null
				when (depthObj) {
					null -> 0
					is Int -> depthObj
					else -> {
						val cls = depthObj.javaClass
						val getter = if (cls === depthTexIdClass) {
							depthTexIdGetter
						} else {
							runCatching { cls.getMethod("getTextureId") }.getOrNull().also {
								depthTexIdClass = cls
								depthTexIdGetter = it
							}
						}
						(getter?.invoke(depthObj) as? Int) ?: 0
					}
				}
			} else {
				0
			}
		}
	} catch (t: Throwable) {
		warnOnce("Iris opaque depth lookup failed", t)
		0
	}

	@JvmStatic
	@Synchronized
	fun onTransformInternal(programName: String, result: Map<*, *>?): Map<*, *>? {
		if (result == null) return null
		val packName = activePackNameOrNull()
		beginCompileIfPackChanged(packName)
		val fragmentKey = patchShaderTypeFragment ?: return result
		val frag = result[fragmentKey] as? String ?: return result
		val patchResult = IrisCloudShaderPatcher.patchFragment(programName, frag)
		if (!patchResult.patched) return result
		if (packName != null) {
			rememberedPackRules.getOrPut(packName) { LinkedHashSet() }.addAll(patchResult.matchedRules)
			IrisCloudShaderPatcher.markPackPatched(packName, patchResult.matchedRules)
		}
		@Suppress("UNCHECKED_CAST")
		return try {
			(result as MutableMap<Any?, Any?>)[fragmentKey] = patchResult.source
			result
		} catch (_: UnsupportedOperationException) {
			val copy = EnumMap(result as Map<out Enum<*>, Any?>) as MutableMap<Any?, Any?>
			copy[fragmentKey] = patchResult.source
			copy
		}
	}

	@JvmStatic
	@Synchronized
	fun onTransformReturn(programName: String, result: Map<*, *>?) {
		if (result == null) return
		val packName = activePackNameOrNull() ?: return
		beginCompileIfPackChanged(packName)
		val fragmentKey = patchShaderTypeFragment ?: return
		val frag = result[fragmentKey] as? String ?: return
		if (!IrisCloudShaderPatcher.containsPatchedMarker(frag)) return
		if (!IrisCloudShaderPatcher.isPackNativelyPatched(packName)) {
			val rules = rememberedPackRules[packName]?.takeIf { it.isNotEmpty() } ?: setOf("cached:$programName")
			IrisCloudShaderPatcher.markPackPatched(packName, rules)
		}
	}

	@Synchronized
	fun snapshot(vanillaHeight: Float, overworldSky: Boolean): Snapshot {
		if (!active()) {
			cachedPack?.let { IrisCloudShaderPatcher.clearPackState(it.name) }
			lastCompilingPackName?.let { IrisCloudShaderPatcher.clearPackState(it) }
			cachedPack = null
			lastCompilingPackInstance = null
			lastCompilingPackName = null
			return vanillaSnapshot.also { lastSnapshot = it }
		}
		val handle = currentPackHandle()
			?: return Snapshot("Unknown Iris pack", "Generic", vanillaHeight.takeIf { overworldSky && it.isFinite() }, emptyMap(), false, emptyList())
				.also { lastSnapshot = it }

		var selected = cachedPack
		if (selected?.instance !== handle) {
			val name = stripFormatting(runCatching { currentPackName?.invoke(null) as? String }.getOrNull().orEmpty())
			val activeName = name.ifBlank { "Unknown Iris pack" }
			if (selected != null && selected.name != activeName) {
				IrisCloudShaderPatcher.clearPackState(selected.name)
			}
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
		val livePatched = IrisCloudShaderPatcher.isPackNativelyPatched(resolved.name)
		val liveRules = IrisCloudShaderPatcher.patchedRulesFor(resolved.name)
		val layerDirty = !resolved.layerResolved || resolved.layerHeightInput != vanillaHeight || resolved.layerOverworld != overworldSky
		val patchDirty = livePatched != resolved.nativePatched || liveRules.size != resolved.patchedRules.size ||
			(liveRules.isNotEmpty() && !resolved.patchedRules.containsAll(liveRules))
		if (layerDirty || patchDirty || resolved.snapshot == null) {
			if (layerDirty) {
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
			}
			resolved.nativePatched = livePatched
			resolved.patchedRules = liveRules.sorted()
			resolved.snapshot = Snapshot(
				resolved.name,
				resolved.profileName,
				resolved.layer,
				resolved.options,
				resolved.nativePatched,
				resolved.patchedRules,
			)
		}
		return (resolved.snapshot ?: lastSnapshot).also { lastSnapshot = it }
	}

	private fun currentPackHandle(): Any? = try {
		(currentPack?.invoke(null) as? Optional<*>)?.orElse(null)
	} catch (e: ReflectiveOperationException) {
		warnOnce("Iris current-pack lookup failed", e)
		null
	}

	private fun activePackNameOrNull(): String? {
		val raw = runCatching { currentPackName?.invoke(null) as? String }.getOrNull() ?: return null
		val cleaned = stripFormatting(raw)
		if (cleaned.isBlank() || cleaned == "(off)") return null
		return cleaned
	}

	private fun beginCompileIfPackChanged(packName: String?) {
		val handle = currentPackHandle() ?: return
		if (handle !== lastCompilingPackInstance) {
			lastCompilingPackName?.let { prev ->
				if (prev != packName) IrisCloudShaderPatcher.clearPackState(prev)
			}
			if (packName != null) {
				IrisCloudShaderPatcher.clearPackState(packName)
			}
			lastCompilingPackInstance = handle
			lastCompilingPackName = packName
		}
	}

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
