package dev.realistictnt.client

import dev.realistictnt.RealisticTnt
import dev.realistictnt.core.BlastConfig
import dev.realistictnt.core.BlastMath
import net.fabricmc.loader.api.FabricLoader
import net.minecraft.client.Minecraft
import org.joml.Vector4f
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

	@Volatile
	private var warned = false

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

	@JvmStatic
	fun register(uniforms: Any?) {
		if (uniforms == null) return
		val api = irisApi ?: return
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

	private fun slotPos(slot: Int): Vector4f {
		val client = Minecraft.getInstance()
		val level = client.level ?: return ZERO
		val distortion = BlastConfig.get().tntDistortion
		if (!distortion.isFinite() || distortion <= 0f) return ZERO
		val dimension = level.dimension().identifier().toString()
		if (!ClientBlastManager.hasActiveBlasts(dimension)) return ZERO
		val camPos = client.gameRenderer?.mainCamera()?.position() ?: return ZERO
		val slots = ClientBlastManager.activeSlots(dimension, camPos.x, camPos.y, camPos.z)
		val pos = slots[slot * 2]
		val meta = slots[slot * 2 + 1]
		if (meta[3] < 1f || meta[0] <= 0f) return ZERO
		val size = meta[0]
		val grounded = (meta[2].toInt() and 1) != 0
		val yOffset = if (grounded) 0.5f else 0.45f * size
		val visibleFront = (meta[3] - 1f).coerceAtLeast(0f)
		return Vector4f(pos[0], pos[1] + yOffset, pos[2], visibleFront)
	}

	private fun slotMeta(slot: Int): Vector4f {
		val client = Minecraft.getInstance()
		val level = client.level ?: return ZERO
		val distortion = BlastConfig.get().tntDistortion
		if (!distortion.isFinite() || distortion <= 0f) return ZERO
		val dimension = level.dimension().identifier().toString()
		if (!ClientBlastManager.hasActiveBlasts(dimension)) return ZERO
		val slots = ClientBlastManager.activeSlots(dimension, 0.0, 0.0, 0.0)
		val pos = slots[slot * 2]
		val meta = slots[slot * 2 + 1]
		if (meta[3] < 1f || meta[0] <= 0f) return ZERO
		val size = meta[0]
		val ageSecs = pos[3]
		val life = BlastMath.lifeSecs(size)
		val fade = if (life > 0f) ((life - ageSecs) / (life * 0.25f)).coerceIn(0f, 1f) else 0f
		return Vector4f(size, fade, ageSecs, distortion)
	}

	private fun warnOnce(message: String, error: Throwable) {
		if (!warned) {
			warned = true
			RealisticTnt.LOGGER.warn(message, error)
		}
	}
}
