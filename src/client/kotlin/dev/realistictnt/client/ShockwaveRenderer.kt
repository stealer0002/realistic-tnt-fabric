package dev.realistictnt.client

import com.mojang.blaze3d.buffers.Std140Builder
import com.mojang.blaze3d.buffers.Std140SizeCalculator
import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.renderpearl.api.GpuFormat
import com.mojang.renderpearl.api.buffers.GpuBuffer
import com.mojang.renderpearl.api.pipeline.BindGroupLayout
import com.mojang.renderpearl.api.pipeline.ColorTargetState
import com.mojang.renderpearl.api.pipeline.CompiledRenderPipeline
import com.mojang.renderpearl.api.pipeline.RenderPipeline
import com.mojang.renderpearl.api.pipeline.UniformType
import com.mojang.renderpearl.api.textures.FilterMode
import com.mojang.renderpearl.api.textures.GpuTexture
import com.mojang.renderpearl.api.textures.GpuTextureView
import dev.realistictnt.RealisticTnt
import dev.realistictnt.core.BlastConfig
import dev.realistictnt.core.BlastMath
import net.minecraft.client.Minecraft
import net.minecraft.client.renderer.GameRenderer
import net.minecraft.client.renderer.MappableRingBuffer
import net.minecraft.client.renderer.RenderPipelines
import net.minecraft.client.renderer.state.level.LevelRenderState
import net.minecraft.resources.Identifier
import net.minecraft.world.level.dimension.DimensionType
import org.joml.Matrix4f
import java.util.Optional
import kotlin.math.cos
import kotlin.math.sin

object ShockwaveRenderer {
	private val PIPELINE: RenderPipeline = RenderPipeline.builder(RenderPipelines.POST_PROCESSING_SNIPPET)
		.withLocation(Identifier.fromNamespaceAndPath(RealisticTnt.MOD_ID, "pipeline/shockwave"))
		.withVertexShader(Identifier.withDefaultNamespace("core/screenquad"))
		.withFragmentShader(Identifier.fromNamespaceAndPath(RealisticTnt.MOD_ID, "post/shockwave"))
		.withColorTargetState(ColorTargetState.DEFAULT)
		.withDepthStencilState(Optional.empty())
		.withCull(false)
		.withBindGroupLayout(
			BindGroupLayout.builder()
				.withUniform("InSampler", UniformType.COMBINED_IMAGE_SAMPLER)
				.withUniform("DepthSampler", UniformType.COMBINED_IMAGE_SAMPLER)
				.withUniform("ShockwaveUniforms", UniformType.UNIFORM_BUFFER)
				.build()
		)
		.build()

	// 4x mat4 (64 bytes each = 256) + 11x vec4 (16 bytes each = 176) = 432 bytes
	private val UBO_SIZE: Int = Std140SizeCalculator().apply {
		repeat(4) { putMat4f() }
		repeat(11) { putVec4() }
	}.get()

	private var scratchTex: GpuTexture? = null
	private var scratchView: GpuTextureView? = null
	private var scratchWidth: Int = 0
	private var scratchHeight: Int = 0
	private var scratchFormat: GpuFormat? = null
	private var uboRing: MappableRingBuffer? = null

	private var failedLogged = false
	private var compiledLogged = false

	private val invViewRot = Matrix4f()
	private val invProj = Matrix4f()

	@JvmStatic
	fun onShadersReloaded() {
		failedLogged = false
		compiledLogged = false
		try {
			val compiled = RenderSystem.getCompiledPipelineNullable(PIPELINE)
			if (compiled != null && !compiledLogged) {
				compiledLogged = true
				RealisticTnt.LOGGER.info("Realistic TNT shockwave post-processing shader compiled successfully")
			} else if (compiled == null && !failedLogged) {
				failedLogged = true
				RealisticTnt.LOGGER.warn("Shockwave post-processing shader unavailable; falling back to Layer 1 effects")
			}
		} catch (t: Throwable) {
			if (!failedLogged) {
				failedLogged = true
				RealisticTnt.LOGGER.warn("Shockwave shader warmup failed; falling back to Layer 1 effects: {}", t.message)
			}
		}
	}

	@JvmStatic
	fun render(gameRenderer: GameRenderer, levelState: LevelRenderState, effectiveProj: Matrix4f) {
		val client = Minecraft.getInstance()
		val level = client.level ?: return
		val dimension = level.dimension().identifier().toString()
		if (!ClientBlastManager.hasActiveBlasts(dimension)) return

		val compiled: CompiledRenderPipeline = try {
			RenderSystem.getCompiledPipelineNullable(PIPELINE)
		} catch (t: Throwable) {
			if (!failedLogged) {
				failedLogged = true
				RealisticTnt.LOGGER.warn("Shockwave pipeline compilation threw exception; falling back to Layer 1 effects: {}", t.message)
			}
			return
		} ?: run {
			if (!failedLogged) {
				failedLogged = true
				RealisticTnt.LOGGER.warn("Shockwave pipeline failed to compile; falling back to Layer 1 effects")
			}
			return
		}

		if (!compiledLogged) {
			compiledLogged = true
			RealisticTnt.LOGGER.info("Realistic TNT shockwave post-processing shader active")
		}

		try {
			renderInternal(gameRenderer, levelState, effectiveProj, dimension, compiled)
		} catch (t: Throwable) {
			if (!failedLogged) {
				failedLogged = true
				RealisticTnt.LOGGER.warn("Shockwave post-processing error; falling back to Layer 1 effects", t)
			}
		}
	}

	private fun renderInternal(
		gameRenderer: GameRenderer,
		levelState: LevelRenderState,
		effectiveProj: Matrix4f,
		dimension: String,
		compiled: CompiledRenderPipeline,
	) {
		val target = gameRenderer.mainRenderTarget()
		val colorTex = target.getColorTexture() ?: return
		val colorView = target.getColorTextureView() ?: return
		val depthView = target.getDepthTextureView() ?: return

		val w = target.width
		val h = target.height
		if (w <= 0 || h <= 0) return

		val device = RenderSystem.getDevice()
		ensureResources(device, w, h, colorTex.format)
		val dstTex = scratchTex ?: return
		val dstView = scratchView ?: return
		val ring = uboRing ?: return

		val encoder = device.createCommandEncoder()
		encoder.copyTextureToTexture(colorTex, dstTex, 0, 0, 0, 0, 0, w, h)

		val camState = levelState.cameraRenderState
		val camPos = camState.pos
		val viewRot = camState.viewRotationMatrix
		invViewRot.set(viewRot).invert()
		invProj.set(effectiveProj).invert()

		val zZeroToOne = if (device.deviceInfo.isZZeroToOne) 1.0f else 0.0f
		val tuning = BlastConfig.get()
		val skyState = levelState.skyRenderState
		val (sunX, sunY, sunZ) = if (skyState.skybox == DimensionType.Skybox.OVERWORLD) {
			val a = skyState.sunAngle.toDouble()
			Triple(-sin(a).toFloat(), cos(a).toFloat(), 0.0f)
		} else {
			Triple(0.0f, 0.35f, 0.0f)
		}
		val (lightX, lightY, lightZ) = if (sunY >= 0.0f) {
			Triple(sunX, sunY, sunZ)
		} else {
			Triple(-sunX, -sunY, -sunZ)
		}
		val skyColor = skyState.skyColor
		val slots = ClientBlastManager.activeSlots(dimension)

		val ubo = ring.currentBuffer()
		ubo.map(false, true).use { mapped ->
			val builder = Std140Builder.intoBuffer(mapped.data())
			builder.putMat4f(viewRot)
			builder.putMat4f(invViewRot)
			builder.putMat4f(effectiveProj)
			builder.putMat4f(invProj)
			builder.putVec4(camPos.x.toFloat(), camPos.y.toFloat(), camPos.z.toFloat(), zZeroToOne)
			builder.putVec4(w.toFloat(), h.toFloat(), tuning.tntFlash, tuning.tntDistortion)
			builder.putVec4(sunX, sunY, sunZ, tuning.tntDetail.toFloat())
			val mushroomMinSize = BlastMath.visualSize(tuning.mushroomMinYield)
			val mushroomFullSize = BlastMath.visualSize(tuning.mushroomFullYield)
			builder.putVec4(lightX, lightY, lightZ, mushroomMinSize)
			builder.putVec4(skyColor.x(), skyColor.y(), skyColor.z(), mushroomFullSize)
			for (i in 0 until 6) {
				val v = slots[i]
				if (i % 2 == 0) {
					// Send origin - cameraPos directly to keep float precision far from world origin
					builder.putVec4(
						(v[0].toDouble() - camPos.x).toFloat(),
						(v[1].toDouble() - camPos.y).toFloat(),
						(v[2].toDouble() - camPos.z).toFloat(),
						v[3],
					)
				} else {
					builder.putVec4(v[0], v[1], v[2], v[3])
				}
			}
			builder.get()
		}

		val samplers = RenderSystem.getSamplerCache()
		encoder.createRenderPass({ "realistic_tnt:shockwave" }, colorView, Optional.empty()).use { pass ->
			pass.setPipeline(compiled)
			RenderSystem.bindDefaultUniforms(pass)
			pass.setUniform("InSampler", dstView, samplers.getClampToEdge(FilterMode.LINEAR))
			pass.setUniform("DepthSampler", depthView, samplers.getClampToEdge(FilterMode.NEAREST))
			pass.setUniform("ShockwaveUniforms", ubo)
			pass.draw(3, 1, 0, 0)
		}
		ring.rotate()
	}

	private fun ensureResources(device: com.mojang.renderpearl.api.device.GpuDevice, w: Int, h: Int, format: GpuFormat) {
		if (scratchTex == null || scratchWidth != w || scratchHeight != h || scratchFormat != format) {
			scratchView?.close()
			scratchTex?.close()
			val usage = GpuTexture.USAGE_COPY_DST or GpuTexture.USAGE_TEXTURE_BINDING
			val tex = device.createTexture("realistic_tnt:shockwave_src", usage, format, w, h, 1, 1)
			scratchTex = tex
			scratchView = device.createTextureView(tex)
			scratchWidth = w
			scratchHeight = h
			scratchFormat = format
		}
		if (uboRing == null) {
			val usage = GpuBuffer.USAGE_UNIFORM or GpuBuffer.USAGE_MAP_WRITE
			uboRing = MappableRingBuffer({ "realistic_tnt:shockwave_ubo" }, usage, UBO_SIZE)
		}
	}

	@JvmStatic
	fun close() {
		scratchView?.close()
		scratchView = null
		scratchTex?.close()
		scratchTex = null
		scratchWidth = 0
		scratchHeight = 0
		scratchFormat = null
		uboRing?.close()
		uboRing = null
	}
}
