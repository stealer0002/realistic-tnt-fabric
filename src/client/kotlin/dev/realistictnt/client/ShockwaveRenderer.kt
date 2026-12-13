package dev.realistictnt.client

import com.mojang.blaze3d.buffers.Std140Builder
import com.mojang.blaze3d.buffers.Std140SizeCalculator
import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.renderpearl.api.GpuFormat
import com.mojang.renderpearl.api.buffers.GpuBuffer
import com.mojang.renderpearl.api.pipeline.BindGroupLayout
import com.mojang.renderpearl.api.pipeline.ColorTargetState
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology
import com.mojang.renderpearl.api.pipeline.CompiledRenderPipeline
import com.mojang.blaze3d.pipeline.RenderPipeline
import com.mojang.renderpearl.api.pipeline.UniformType
import com.mojang.renderpearl.api.textures.FilterMode
import com.mojang.renderpearl.api.textures.GpuTexture
import com.mojang.renderpearl.api.textures.GpuTextureView
import dev.realistictnt.RealisticTnt
import dev.realistictnt.core.BlastConfig
import dev.realistictnt.core.BlastMath
import dev.realistictnt.core.NuclearWinterMath
import net.minecraft.client.CloudStatus
import net.minecraft.client.Minecraft
import net.minecraft.client.renderer.GameRenderer
import net.minecraft.client.renderer.MappableRingBuffer
import net.minecraft.client.renderer.RenderPassLayouts
import net.minecraft.client.renderer.pipeline.RenderPipelines
import net.minecraft.client.renderer.state.level.LevelRenderState
import net.minecraft.resources.Identifier
import net.minecraft.world.level.dimension.DimensionType
import org.joml.Matrix4f
import java.util.Optional
import kotlin.math.cos
import kotlin.math.sin

object ShockwaveRenderer {
	// 26.4: a pipeline must name its primitive topology (no POST_PROCESSING_SNIPPET to inherit it from), or
	// compiling it on shader reload throws "Missing primitive topology" and the whole pass (heat haze, winter) is lost.
	private val PIPELINE: RenderPipeline = RenderPipeline.builder(RenderPipelines.GLOBALS_SNIPPET)
		.withLocation(Identifier.fromNamespaceAndPath(RealisticTnt.MOD_ID, "pipeline/shockwave"))
		.withVertexShader(Identifier.withDefaultNamespace("core/screentriangle"))
		.withFragmentShader(Identifier.fromNamespaceAndPath(RealisticTnt.MOD_ID, "post/shockwave"))
		.withColorTargetState(ColorTargetState.DEFAULT)
		.withDepthStencilState(Optional.empty())
		.withCull(false)
		.withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
		.withBindGroupLayout(
			BindGroupLayout.builder()
				.withUniform("InSampler", UniformType.COMBINED_IMAGE_SAMPLER)
				.withUniform("DepthSampler", UniformType.COMBINED_IMAGE_SAMPLER)
				.withUniform("OpaqueDepthSampler", UniformType.COMBINED_IMAGE_SAMPLER)
				.withUniform("ShockwaveUniforms", UniformType.UNIFORM_BUFFER)
				.build()
		)
		.build()

	// 4x mat4 (256 B) + 39x vec4 (624 B) = 880 bytes. The vec4 count, the write order in renderInternal
	// and the ShockwaveUniforms block in shockwave.fsh must change together (a mismatch fails silently:
	// the pipeline just falls back to the Layer 1 effects).
	private const val UBO_VEC4S: Int = 39
	private val UBO_SIZE: Int = Std140SizeCalculator().apply {
		repeat(4) { putMat4f() }
		repeat(UBO_VEC4S) { putVec4() }
	}.get()

	private var frameIndex: Int = 0

	private var scratchTex: GpuTexture? = null
	private var scratchView: GpuTextureView? = null
	private var scratchWidth: Int = 0
	private var scratchHeight: Int = 0
	private var scratchFormat: GpuFormat? = null
	private var uboRing: MappableRingBuffer? = null

	private var opaqueDepth: GpuTexture? = null
	private var opaqueView: GpuTextureView? = null
	private var depthSource: GpuTexture? = null
	private var depthCaptureFailed = false
	private var capturedThisFrame = false
	private var irisOpaqueSource: GpuTexture? = null
	private var irisOpaqueView: GpuTextureView? = null

	@JvmStatic
	fun beginFrame() { capturedThisFrame = false }

	@JvmStatic
	fun needsOpaqueDepth(): Boolean {
		val level = Minecraft.getInstance().level ?: return false
		val dim = level.dimension().identifier().toString()
		// With a shaderpack the active pass is Iris' gbuffer pass; splitting it would draw the rest of the world into
		// the vanilla target. Iris keeps its own pre-translucent depth (resolveIrisOpaqueView), so skip the copy.
		return !depthCaptureFailed && compiledReady && !IrisCloudCompat.active() &&
			(ClientBlastManager.hasActiveBlasts(dim) || (BlastConfig.get().tsunamiShader && ClientBlastManager.hasActiveTsunamis(dim)))
	}

	@JvmStatic
	fun captureOpaqueDepth(target: com.mojang.blaze3d.pipeline.RenderTarget) {
		try {
			copyOpaqueDepth(target)
		} catch (e: RuntimeException) {
			releaseOpaqueDepth()
			depthCaptureFailed = true
			RealisticTnt.LOGGER.warn("Opaque depth capture unavailable; using final world depth until shader reload", e)
		}
	}

	private fun copyOpaqueDepth(target: com.mojang.blaze3d.pipeline.RenderTarget) {
		val source = target.getDepthTexture() ?: return
		val device = RenderSystem.getDevice()
		if (source !== depthSource) {
			releaseOpaqueDepth()
			opaqueDepth = device.createTexture("realistic_tnt:opaque_depth",
				GpuTexture.USAGE_COPY_DST or GpuTexture.USAGE_TEXTURE_BINDING, source.format, target.width, target.height, 1, 1)
			opaqueView = device.createTextureView(opaqueDepth!!)
			depthSource = source
		}
		device.createCommandEncoder().copyTextureToTexture(source, opaqueDepth!!, 0, 0, 0, 0, 0, target.width, target.height)
		capturedThisFrame = true
	}

	private fun releaseOpaqueDepth() {
		opaqueView?.close()
		opaqueDepth?.close()
		opaqueView = null
		opaqueDepth = null
		depthSource = null
		capturedThisFrame = false
		releaseIrisOpaqueDepth()
	}

	private fun releaseIrisOpaqueDepth() {
		irisOpaqueView?.close()
		irisOpaqueView = null
		irisOpaqueSource = null
	}

	private fun resolveIrisOpaqueView(device: com.mojang.renderpearl.api.device.GpuDevice, w: Int, h: Int): GpuTextureView? {
		return try {
			val tex = IrisCloudCompat.opaqueDepthTexture() ?: run {
				releaseIrisOpaqueDepth()
				return null
			}
			if (tex.isClosed || tex.getWidth(0) != w || tex.getHeight(0) != h) {
				releaseIrisOpaqueDepth()
				return null
			}
			if (tex !== irisOpaqueSource || irisOpaqueView == null) {
				irisOpaqueView?.close()
				irisOpaqueView = device.createTextureView(tex)
				irisOpaqueSource = tex
			}
			irisOpaqueView
		} catch (_: RuntimeException) {
			releaseIrisOpaqueDepth()
			null
		}
	}

	private var failedLogged = false
	private var compiledLogged = false

	@Volatile
	private var compiledReady = false

	@Volatile
	private var lastSkyboxOverworld = true

	@JvmStatic
	fun isShaderActive(): Boolean = compiledReady

	private val invViewRot = Matrix4f()
	private val invProj = Matrix4f()
	private val FALLBACK_SKY = org.joml.Vector3f(0.47f, 0.65f, 1.0f)

	@JvmStatic
	fun onShadersReloaded() {
		depthCaptureFailed = false
		failedLogged = false
		compiledLogged = false
		compiledReady = false
		try {
			val compiled = RenderSystem.getCompiledPipelineNullable(PIPELINE, RenderPassLayouts.COLOR_ONLY.subpass(0))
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
		// Claude M18: the volumetric weather clouds are gone, so with no blast and no tsunami the pass
		// (and its full-screen colour copy) is skipped entirely and vanilla clouds draw as usual.
		val hasBlasts = ClientBlastManager.hasActiveBlasts(dimension)
		val hasTsunamis = tuning.tsunamiShader && ClientBlastManager.hasActiveTsunamis(dimension)
		// Claude M32: a nuclear winter keeps the pass on to darken the sky, even with nothing exploding.
		val hasWinter = isOverworldSky && NuclearWinterClient.isVisible(dimension)
		if (!hasBlasts && !hasTsunamis && !hasWinter && ClientBlastManager.impactIntensity() * tuning.tntDistortion <= 0.001f) return

		val compiled: CompiledRenderPipeline = try {
			RenderSystem.getCompiledPipelineNullable(PIPELINE, RenderPassLayouts.COLOR_ONLY.subpass(0))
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
			renderInternal(gameRenderer, levelState, effectiveProj, dimension, compiled)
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
		val isOverworld = skyState.skybox == DimensionType.Skybox.OVERWORLD
		val cloudProfile = IrisCloudCompat.snapshot(levelState.cloudHeight, isOverworld)
		val sunX: Float
		val sunY: Float
		val sunZ: Float
		if (isOverworld) {
			val a = skyState.sunAngle.toDouble()
			// Shaderpacks tilt the sun path (sunPathRotation, Iris: Y(-90)·Z(rot)·X(angle)); match it so the cloud is lit from the pack's sun.
			val tilt = Math.toRadians(IrisCloudCompat.sunPathRotation().toDouble())
			sunX = (-sin(a)).toFloat()
			sunY = (cos(tilt) * cos(a)).toFloat()
			sunZ = (-sin(tilt) * cos(a)).toFloat()
		} else {
			sunX = 0.0f
			sunY = 0.35f
			sunZ = 0.0f
		}
		val lightX = if (sunY >= 0.0f) sunX else -sunX
		val lightY = if (sunY >= 0.0f) sunY else -sunY
		val lightZ = if (sunY >= 0.0f) sunZ else -sunZ
		// Iris shaderpacks (Complementary, Bliss) can leave skyColor unset on the frame we render.
		val skyColor: org.joml.Vector3fc = (skyState.skyColor as org.joml.Vector3fc?) ?: FALLBACK_SKY
		val slots = ClientBlastManager.activeSlots(dimension, camPos.x, camPos.y, camPos.z)
		val activeWaves = if (tuning.tsunamiShader) {
			ClientBlastManager.activeTsunamis(dimension, maxSlots = 2)
		} else {
			emptyList()
		}


		val opaque = if (capturedThisFrame && target.getDepthTexture() === depthSource) {
			opaqueView
		} else if (IrisCloudCompat.active()) {
			resolveIrisOpaqueView(device, w, h)
		} else {
			null
		}
		val opaqueFlag = if (opaque != null) 1.0f else 0.0f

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
				builder.putVec4(v[0], v[1], v[2], v[3])
			}
			// Shaderpack cloud displacement only runs when a profile can identify a safe layer and the pack is not natively patched.
			val packSky = cloudProfile.layer?.isFinite() == true
			builder.putVec4(ClientBlastManager.impactIntensity(), if (packSky && !cloudProfile.nativePatched) 1f else 0f,
				if (packSky) cloudProfile.layer!! - camPos.y.toFloat() else 0f, opaqueFlag)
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
			// CloudDrift (vec4 #35): w = frame index for the per-frame jitter of the marches.
			frameIndex = (frameIndex + 1) and 1023
			builder.putVec4(levelState.cloudHeight - camPos.y.toFloat(), if (IrisCloudCompat.active()) 1.0f else 0.0f, 0.0f, frameIndex.toFloat())
			// Claude M32: Blast0Drift..Blast2Drift (vec4 #36..#38): xz = wind drift of the cap, w = cloud life secs.
			for (i in 6 until 9) {
				val v = slots[i]
				builder.putVec4(v[0], v[1], v[2], v[3])
			}
			// WinterParams (vec4 #39): x = nuclear winter intensity, y = sunlight let through, z = dry lightning flash.
			val winter = if (isOverworld && NuclearWinterClient.isVisible(dimension)) NuclearWinterClient.intensity(dimension) else 0.0f
			builder.putVec4(winter, NuclearWinterMath.sunlight(winter), if (isOverworld) NuclearWinterClient.skyFlash() else 0.0f, 0.0f)
			builder.get()
		}

		val samplers = RenderSystem.getSamplerCache()
		encoder.createRenderPass({ "realistic_tnt:shockwave" }, RenderPassLayouts.COLOR_ONLY, colorView, Optional.empty()).use { pass ->
			pass.setPipeline(compiled)
			RenderSystem.bindDefaultUniforms(pass)
			pass.setUniform("InSampler", dstView, samplers.getClampToEdge(FilterMode.LINEAR))
			pass.setUniform("DepthSampler", depthView, samplers.getClampToEdge(FilterMode.NEAREST))
			pass.setUniform("OpaqueDepthSampler", opaque ?: depthView, samplers.getClampToEdge(FilterMode.NEAREST))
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
		releaseOpaqueDepth()
		releaseIrisOpaqueDepth()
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
