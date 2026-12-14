package dev.realistictnt.client

import dev.realistictnt.RealisticTnt
import dev.realistictnt.core.BlastConfig
import net.fabricmc.loader.api.FabricLoader
import net.minecraft.client.Minecraft
import org.joml.Vector4f
import java.lang.ref.WeakReference
import java.lang.reflect.Method
import java.util.function.Supplier

/**
 * Registers per-frame blast-wave uniforms into Iris' dynamic uniform holder via cached reflection
 * so Iris remains an optional dependency with zero per-frame reflective calls.
 */
object IrisCloudUniforms {
	private data class IrisUniformApi(
		val perFrame: Any,
		val uniform4f: Method,
	)

	private val ZERO = Vector4f(0f, 0f, 0f, 0f)
	private const val FRAME_CACHE_TTL_NANOS: Long = 50_000_000L

	@Volatile
	private var warned = false

	private val snapshotLock = Any()
	private var cachedSnapshot: CloudWaveSnapshot = CloudWaveSnapshot.EMPTY
	private var cachedRealNanos: Long = 0L
	private var consumedMask: Int = 0
	private var cachedCamY: Double = 0.0
	private var cachedCloudY: Double = DEFAULT_CLOUD_HEIGHT

	private val irisApi: IrisUniformApi? by lazy(LazyThreadSafetyMode.PUBLICATION) {
		if (!FabricLoader.getInstance().isModLoaded("iris")) {
			null
		} else {
			try {
				val holderClass = Class.forName("net.irisshaders.iris.gl.uniform.UniformHolder")
				val freqClass = Class.forName("net.irisshaders.iris.gl.uniform.UniformUpdateFrequency")
				val perFrame = freqClass.getField("PER_FRAME").get(null)
				val uniform4f = holderClass.getMethod("uniform4f", freqClass, String::class.java, Supplier::class.java)
				IrisUniformApi(perFrame, uniform4f)
			} catch (e: ReflectiveOperationException) {
				warnOnce("Iris cloud uniform API unavailable", e)
				null
			}
		}
	}

	private val posSuppliers: Array<Supplier<Vector4f>> = Array(3) { slot ->
		Supplier { slotPos(slot) }
	}

	private val metaSuppliers: Array<Supplier<Vector4f>> = Array(3) { slot ->
		Supplier { slotMeta(slot) }
	}

	private val registerLock = Any()
	private var lastRegisteredHolder: WeakReference<Any>? = null

	@JvmStatic
	fun register(uniforms: Any?) {
		if (uniforms == null) return
		val api = irisApi ?: return
		synchronized(registerLock) {
			if (lastRegisteredHolder?.get() === uniforms) return
			lastRegisteredHolder = WeakReference(uniforms)
		}
		try {
			for (slot in 0 until 3) {
				api.uniform4f.invoke(uniforms, api.perFrame, "realisticTntWave${slot}Pos", posSuppliers[slot])
				api.uniform4f.invoke(uniforms, api.perFrame, "realisticTntWave${slot}Meta", metaSuppliers[slot])
			}
		} catch (e: ReflectiveOperationException) {
			warnOnce("Failed to register Iris cloud wave uniforms", e)
		} catch (e: RuntimeException) {
			warnOnce("Failed to register Iris cloud wave uniforms", e)
		}
	}

	private fun snapshotFor(supplierBit: Int): CloudWaveSnapshot {
		synchronized(snapshotLock) {
			val realNow = System.nanoTime()
			val bit = 1 shl supplierBit
			if (cachedRealNanos != 0L &&
				(consumedMask and bit) == 0 &&
				(realNow - cachedRealNanos) in 0L..FRAME_CACHE_TTL_NANOS
			) {
				consumedMask = consumedMask or bit
				return cachedSnapshot
			}
			val client = Minecraft.getInstance()
			val level = client.level
			val distortion = BlastConfig.get().tntDistortion
			val camPos = client.gameRenderer?.mainCamera?.position
			cachedCamY = camPos?.y ?: 0.0
			cachedCloudY = level?.effects()?.cloudHeight?.toDouble()?.takeIf { it.isFinite() } ?: DEFAULT_CLOUD_HEIGHT
			val next = if (level != null && camPos != null && distortion.isFinite() && distortion > 0f) {
				val dimension = level.dimension().location().toString()
				ClientBlastManager.resolveCloudWaves(dimension, camPos.x, camPos.y, camPos.z, distortion)
			} else {
				CloudWaveSnapshot.EMPTY
			}
			cachedSnapshot = next
			cachedRealNanos = realNow
			consumedMask = bit
			return next
		}
	}

	private fun slotPos(slot: Int): Vector4f {
		val s = snapshotFor(slot * 2).slot(slot)
		if (!s.active) return ZERO
		// y = gap from the blast center to the vanilla cloud height. The pack patch measures every
		// pack against this deck, so a given yield opens the same hole whatever the pack's cloud altitude.
		val gap = synchronized(snapshotLock) { deckGap(cachedCloudY, cachedCamY, s.posY) }
		return Vector4f(s.posX, gap, s.posZ, s.front)
	}

	private fun slotMeta(slot: Int): Vector4f {
		val s = snapshotFor(slot * 2 + 1).slot(slot)
		if (!s.active) return ZERO
		return Vector4f(s.size, s.recovery, s.ageSecs, s.distortion)
	}

	/** Vertical distance from a blast center (camera-relative [posY]) to the cloud deck at world [cloudY]. */
	internal fun deckGap(cloudY: Double, camY: Double, posY: Float): Float =
		kotlin.math.abs(cloudY - (camY + posY)).toFloat()

	private const val DEFAULT_CLOUD_HEIGHT: Double = 192.33

	private fun warnOnce(message: String, error: Throwable) {
		if (!warned) {
			warned = true
			RealisticTnt.LOGGER.warn(message, error)
		}
	}
}
