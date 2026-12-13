package dev.realistictnt.port.client

import net.fabricmc.loader.api.FabricLoader
import org.slf4j.LoggerFactory

/** Iris is optional. Only the public v0 API is queried, never shaderpack internals. */
object IrisCloudCompat {
    private val log = LoggerFactory.getLogger("realistic_tnt")
    private val iris by lazy { FabricLoader.getInstance().isModLoaded("iris") }
    private val probe: (() -> Boolean)? by lazy {
        try {
            val type = Class.forName("net.irisshaders.iris.api.v0.IrisApi")
            val api = type.getMethod("getInstance").invoke(null)
            val inUse = type.getMethod("isShaderPackInUse")
            val check: () -> Boolean = { inUse.invoke(api) as Boolean }
            check
        } catch (e: ReflectiveOperationException) {
            log.warn("Iris API unavailable, using particle effects", e)
            null
        } catch (e: LinkageError) {
            log.warn("Incompatible Iris API, using particle effects", e)
            null
        }
    }
    private var failed = false

    fun active(): Boolean {
        if (!iris) return false
        if (failed) return true
        return try {
            probe?.invoke() ?: true
        } catch (e: ReflectiveOperationException) {
            failed = true
            log.warn("Iris status unavailable, using particle effects", e)
            true
        }
    }
}
