package dev.realistictnt.client

import dev.realistictnt.core.BlastConfig
import dev.realistictnt.core.BlastConstants
import net.minecraft.client.Minecraft
import net.minecraft.client.renderer.ShaderInstance
import org.joml.Matrix4f

/**
 * Feeds active shockwave cloud-push uniforms into 1.21.1's vanilla rendertype_clouds shader.
 */
object CloudWaveUniforms {
	private val invFrustum = Matrix4f()
	private val localToCam = Matrix4f()

	private val posNames = arrayOf("Wave0Pos", "Wave1Pos", "Wave2Pos")
	private val metaNames = arrayOf("Wave0Meta", "Wave1Meta", "Wave2Meta")

	@JvmStatic
	fun apply(
		shader: ShaderInstance?,
		frustumMatrix: Matrix4f,
		modelViewMatrix: Matrix4f,
		camX: Double,
		camY: Double,
		camZ: Double,
	) {
		if (shader == null) return
		val uMeta0 = shader.getUniform(metaNames[0]) ?: return
		val dimension = Minecraft.getInstance().level?.dimension()?.location()?.toString()
		val distortion = BlastConfig.get().tntDistortion
		val snapshot = if (dimension != null && !IrisCloudCompat.active() && distortion.isFinite() && distortion > 0.0f) {
			ClientBlastManager.resolveCloudWaves(dimension, camX, camY, camZ, distortion)
		} else {
			null
		}
		var anyActive = false
		if (snapshot != null) {
			for (k in 0 until BlastConstants.WAVE_SLOTS) {
				if (snapshot.slot(k).active) {
					anyActive = true
					break
				}
			}
		}
		if (anyActive) {
			invFrustum.set(frustumMatrix).invert()
			localToCam.set(invFrustum).mul(modelViewMatrix)
			if (!invFrustum.isFinite || !localToCam.isFinite) {
				anyActive = false
			}
		}
		for (k in 0 until BlastConstants.WAVE_SLOTS) {
			val slot = if (anyActive) snapshot?.slot(k) else null
			val uPos = shader.getUniform(posNames[k])
			val uMeta = if (k == 0) uMeta0 else shader.getUniform(metaNames[k])
			if (slot == null || !slot.active) {
				uPos?.set(0f, 0f, 0f, 0f)
				uMeta?.set(0f, 0f, 0f, 0f)
			} else {
				uPos?.set(slot.posX, slot.posY, slot.posZ, slot.front)
				uMeta?.set(slot.size, slot.recovery, slot.ageSecs, slot.distortion)
			}
		}
		if (anyActive) {
			shader.getUniform("CloudFrustumMat")?.set(frustumMatrix)
			shader.getUniform("CloudLocalToCam")?.set(localToCam)
		}
	}
}
