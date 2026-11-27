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
import net.minecraft.client.CloudStatus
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

	// 4x mat4 (256 B) + 43x vec4 (688 B) = 944 bytes. The vec4 count, the write order in renderInternal
	// and the ShockwaveUniforms block in shockwave.fsh must change together (a mismatch fails silently:
	// the pipeline just falls back to the Layer 1 effects).
	private const val UBO_VEC4S: Int = 43
	private val UBO_SIZE: Int = Std140SizeCalculator().apply {
		repeat(4) { putMat4f() }
		repeat(UBO_VEC4S) { putVec4() }
	}.get()

	/** Weather-deck noise: 18 cells per 4096 blocks, its x/z period (see TNT_DECK_PERIOD in the shader). */
	private const val DECK_PERIOD_CELLS: Double = 18.0
	private var frameIndex: Int = 0

	private var scratchTex: GpuTexture? = null
	private var scratchView: GpuTextureView? = null
	private var scratchWidth: Int = 0
	private var scratchHeight: Int = 0
	private var scratchFormat: GpuFormat? = null
	private var uboRing: MappableRingBuffer? = null

	private var failedLogged = false
	private var compiledLogged = false

	@Volatile
	private var compiledReady = false

	@Volatile
	private var lastSkyboxOverworld = true

	private val invViewRot = Matrix4f()
	private val invProj = Matrix4f()

	@JvmStatic
	fun shouldHideVanillaClouds(): Boolean {
		if (!compiledReady || !BlastConfig.get().volumetricClouds) return false
		val client = Minecraft.getInstance()
		val level = client.level ?: return false
		if (client.options.getCloudStatus() == CloudStatus.OFF) return false
		if (!lastSkyboxOverworld && level.dimension().identifier().path != "overworld") return false
		return lastSkyboxOverworld
	}

	@JvmStatic
	fun onShadersReloaded() {
		failedLogged = false
		compiledLogged = false
		compiledReady = false
		try {
			val compiled = RenderSystem.getCompiledPipelineNullable(PIPELINE)
			if (compiled != null) {
				compiledReady = true
				if (!compiledLogged) {
					compiledLogged = true
					RealisticTnt.LOGGER.info("Realistic TNT shockwave post-processing shader compiled successfully")
				}
			} else if (!failedLogged) {
				failedLogged = true
				RealisticTnt.LOGGER.warn("Shockwave post-processing shader unavailable; falling back to Layer 1 effects")
			}
		} catch (t: Throwable) {
			compiledReady = false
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
		val tuning = BlastConfig.get()
		val skyState = levelState.skyRenderState
		val isOverworldSky = skyState.skybox == DimensionType.Skybox.OVERWORLD
		lastSkyboxOverworld = isOverworldSky
		val cloudsEnabled = tuning.volumetricClouds &&
			isOverworldSky &&
			client.options.getCloudStatus() != CloudStatus.OFF

		val hasBlasts = ClientBlastManager.hasActiveBlasts(dimension)
		val hasTsunamis = tuning.tsunamiShader && ClientBlastManager.hasActiveTsunamis(dimension)
		if (!hasBlasts && !hasTsunamis && !cloudsEnabled) return

		val compiled: CompiledRenderPipeline = try {
			RenderSystem.getCompiledPipelineNullable(PIPELINE)
		} catch (t: Throwable) {
			compiledReady = false
			if (!failedLogged) {
				failedLogged = true
				RealisticTnt.LOGGER.warn("Shockwave pipeline compilation threw exception; falling back to Layer 1 effects: {}", t.message)
			}
			return
		} ?: run {
			compiledReady = false
			if (!failedLogged) {
				failedLogged = true
				RealisticTnt.LOGGER.warn("Shockwave pipeline failed to compile; falling back to Layer 1 effects")
			}
			return
		}

		compiledReady = true
		if (!compiledLogged) {
			compiledLogged = true
			RealisticTnt.LOGGER.info("Realistic TNT shockwave post-processing shader active")
		}

		try {
			renderInternal(gameRenderer, levelState, effectiveProj, dimension, compiled, cloudsEnabled)
		} catch (t: Throwable) {
			if (!failedLogged) {
				failedLogged = true
				RealisticTnt.LOGGER.warn("Shockwave post-processing error; falling back to Layer 1 effects", t)
			}
		}
	}

	private fun wrapCoord(v: Double): Float {
		val mod = v % 4096.0
		return (if (mod < 0.0) mod + 4096.0 else mod).toFloat()
	}

	private fun renderInternal(
		gameRenderer: GameRenderer,
		levelState: LevelRenderState,
		effectiveProj: Matrix4f,
		dimension: String,
		compiled: CompiledRenderPipeline,
		cloudsEnabled: Boolean,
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
		val activeWaves = if (tuning.tsunamiShader) {
			ClientBlastManager.activeTsunamis(dimension, maxSlots = 2)
		} else {
			emptyList()
		}

		val worldTimeSecs = (((levelState.gameTime % 720000L).toFloat() + levelState.worldPartialTicks) / 20.0f)
		val cloudStrength = if (cloudsEnabled) 1.0f else 0.0f
		val rainLevel = (1.0f - skyState.rainBrightness).coerceIn(0.0f, 1.0f)
		val rawCloudY = levelState.cloudHeight
		val cloudBaseY = if (rawCloudY.isFinite() && rawCloudY > 0.0f) rawCloudY else 192.0f
		val activeCloudWaves = if (cloudsEnabled) {
			ClientBlastManager.activeCloudWaves(dimension, maxSlots = 4)
		} else {
			emptyList()
		}

		val ubo = ring.currentBuffer()
		ubo.map(false, true).use { mapped ->
			val builder = Std140Builder.intoBuffer(mapped.data())
			builder.putMat4f(viewRot)
			builder.putMat4f(invViewRot)
			builder.putMat4f(effectiveProj)
			builder.putMat4f(invProj)
			builder.putVec4(wrapCoord(camPos.x), camPos.y.toFloat(), wrapCoord(camPos.z), zZeroToOne)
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
			// CloudParams (vec4 #12)
			builder.putVec4(worldTimeSecs, cloudStrength, rainLevel, cloudBaseY)
			// Tsunami slots (vec4 #13..#34, 11 vec4 per slot)
			for (slot in 0 until 2) {
				val entry = activeWaves.getOrNull(slot)
				if (entry == null) {
					repeat(11) { builder.putVec4(0.0f, 0.0f, 0.0f, 0.0f) }
				} else {
					val (wave, ageSecs, fade) = entry
					builder.putVec4(
						(wave.cx - camPos.x).toFloat(),
						(wave.seaLevel - camPos.y).toFloat(),
						(wave.cz - camPos.z).toFloat(),
						ageSecs,
					)
					builder.putVec4(
						wave.peakHeight,
						wave.speedBlocksPerSec,
						wave.startRadius,
						wave.travelDist,
					)
					builder.putVec4(
						wave.thickness,
						wave.seed,
						if (tuning.tsunamiShader) 1.0f else 0.0f,
						fade,
					)
					for (chunk in 0 until 4) {
						val o = chunk * 4
						builder.putVec4(
							wave.sectorScales.getOrElse(o) { 0.0f },
							wave.sectorScales.getOrElse(o + 1) { 0.0f },
							wave.sectorScales.getOrElse(o + 2) { 0.0f },
							wave.sectorScales.getOrElse(o + 3) { 0.0f },
						)
					}
					for (chunk in 0 until 4) {
						val o = chunk * 4
						builder.putVec4(
							wave.sectorStartR.getOrElse(o) { 0.0f },
							wave.sectorStartR.getOrElse(o + 1) { 0.0f },
							wave.sectorStartR.getOrElse(o + 2) { 0.0f },
							wave.sectorStartR.getOrElse(o + 3) { 0.0f },
						)
					}
				}
			}
			// Persistent cloud waves (vec4 #35..#42, 2 vec4 per slot)
			for (slot in 0 until 4) {
				val entry = activeCloudWaves.getOrNull(slot)
				if (entry == null) {
					builder.putVec4(0.0f, 0.0f, 0.0f, 0.0f)
					builder.putVec4(0.0f, 0.0f, 0.0f, 0.0f)
				} else {
					val (cw, ageSecs) = entry
					builder.putVec4(
						(cw.origin[0] - camPos.x).toFloat(),
						(cw.origin[1] - camPos.y).toFloat(),
						(cw.origin[2] - camPos.z).toFloat(),
						ageSecs,
					)
					builder.putVec4(cw.size, cw.seed, cw.holdSecs, cw.totalSecs)
				}
			}
			// CloudDrift (vec4 #43): drift of the weather deck in noise cells, wrapped here in double
			// precision on the noise period so the deck never jumps; w = frame index for the jitter.
			val gameSecs = (levelState.gameTime.toDouble() + levelState.worldPartialTicks.toDouble()) / 20.0
			val driftX = (gameSecs * 0.0085) % DECK_PERIOD_CELLS
			val driftZ = (gameSecs * 0.0022) % DECK_PERIOD_CELLS
			frameIndex = (frameIndex + 1) and 1023
			builder.putVec4(driftX.toFloat(), driftZ.toFloat(), 0.0f, frameIndex.toFloat())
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
		compiledReady = false
	}
}
