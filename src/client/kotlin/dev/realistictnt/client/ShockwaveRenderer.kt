package dev.realistictnt.client

import com.mojang.blaze3d.pipeline.RenderTarget
import com.mojang.blaze3d.systems.RenderSystem
import dev.realistictnt.RealisticTnt
import dev.realistictnt.core.BlastConfig
import dev.realistictnt.core.BlastMath
import dev.realistictnt.core.NuclearWinterMath
import net.minecraft.client.Camera
import net.minecraft.client.DeltaTracker
import net.minecraft.client.Minecraft
import net.minecraft.client.renderer.DimensionSpecialEffects
import net.minecraft.client.renderer.GameRenderer
import net.minecraft.resources.ResourceLocation
import org.joml.Matrix4f
import org.lwjgl.BufferUtils
import org.lwjgl.opengl.GL11
import org.lwjgl.opengl.GL12
import org.lwjgl.opengl.GL13
import org.lwjgl.opengl.GL14
import org.lwjgl.opengl.GL15
import org.lwjgl.opengl.GL20
import org.lwjgl.opengl.GL21
import org.lwjgl.opengl.GL30
import org.lwjgl.opengl.GL31
import org.lwjgl.opengl.GL32
import org.lwjgl.opengl.GL33
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.cos
import kotlin.math.sin

/**
 * OpenGL 3.3 post-processing shockwave, fireball, mushroom cloud, tsunami and nuclear-winter
 * sky renderer for Minecraft 1.21.1, with dual-depth capture (opaque + final), Fabulous
 * translucent-target depth support, and Iris shaderpack compatibility.
 */
object ShockwaveRenderer {
	private val VERT_ID = ResourceLocation.fromNamespaceAndPath(RealisticTnt.MOD_ID, "shaders/post/shockwave.vsh")
	private val FRAG_ID = ResourceLocation.fromNamespaceAndPath(RealisticTnt.MOD_ID, "shaders/post/shockwave.fsh")

	// 4x mat4 (256 B) + 39x vec4 (624 B) = 880 bytes, std140 layout matching ShockwaveUniforms in shockwave.fsh.
	const val UBO_MAT4S: Int = 4
	const val UBO_VEC4S: Int = 39
	const val UBO_SIZE: Int = UBO_MAT4S * 64 + UBO_VEC4S * 16

	private const val UBO_BINDING_POINT: Int = 0
	private const val DEFAULT_CLOUD_HEIGHT: Float = 192.33f

	private var frameIndex: Int = 0
	private var programId: Int = 0
	private var vaoId: Int = 0
	private var uboId: Int = 0
	private val uboBuffer: ByteBuffer = ByteBuffer.allocateDirect(UBO_SIZE).order(ByteOrder.nativeOrder())

	private var scratchTexId: Int = 0
	private var scratchFboId: Int = 0
	private var scratchWidth: Int = 0
	private var scratchHeight: Int = 0
	private var scratchInternalFormat: Int = 0
	private var outputFboId: Int = 0
	private var validatedOutputColorTexId: Int = 0
	private var validatedOutputWidth: Int = 0
	private var validatedOutputHeight: Int = 0

	private var opaqueDepthTexId: Int = 0
	private var opaqueDepthFboId: Int = 0
	private var opaqueDepthWidth: Int = 0
	private var opaqueDepthHeight: Int = 0
	private var opaqueDepthFormat: Int = 0
	private var depthCaptureFailed: Boolean = false
	private var capturedThisFrame: Boolean = false

	private var compileAttempted: Boolean = false
	private var failedLogged: Boolean = false
	private var compiledLogged: Boolean = false

	@Volatile
	private var compiledReady: Boolean = false

	private val invViewRot = Matrix4f()
	private val invProj = Matrix4f()
	private val viewportBuf = BufferUtils.createIntBuffer(4)
	private val colorMaskBuf = BufferUtils.createByteBuffer(4)

	@JvmStatic
	fun beginFrame() {
		capturedThisFrame = false
	}

	@JvmStatic
	fun isShaderActive(): Boolean = compiledReady

	@JvmStatic
	fun needsOpaqueDepth(): Boolean {
		val level = Minecraft.getInstance().level ?: return false
		val dim = level.dimension().location().toString()
		// With a shaderpack Iris keeps its own pre-translucent depth (IrisCloudCompat.opaqueDepthTextureId).
		return !depthCaptureFailed && !capturedThisFrame && compiledReady && !IrisCloudCompat.active() &&
			(ClientBlastManager.hasActiveBlasts(dim) || (BlastConfig.get().tsunamiShader && ClientBlastManager.hasActiveTsunamis(dim)))
	}

	@JvmStatic
	fun captureOpaqueDepth(target: RenderTarget?) {
		if (target == null || capturedThisFrame) return
		try {
			copyOpaqueDepth(target)
		} catch (e: RuntimeException) {
			releaseOpaqueDepth()
			depthCaptureFailed = true
			RealisticTnt.LOGGER.warn("Opaque depth capture unavailable; using final world depth until shader reload", e)
		}
	}

	private fun copyOpaqueDepth(target: RenderTarget) {
		val srcDepthId = target.depthTextureId
		val w = target.width
		val h = target.height
		if (srcDepthId <= 0 || w <= 0 || h <= 0) return

		val prevDrawFbo = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING)
		val prevReadFbo = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING)
		val prevActiveTex = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE)
		val prevScissor = GL11.glIsEnabled(GL11.GL_SCISSOR_TEST)
		GL13.glActiveTexture(GL13.GL_TEXTURE0)
		val prevTex = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D)
		try {
			GL11.glBindTexture(GL11.GL_TEXTURE_2D, srcDepthId)
			val queriedFmt = GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_INTERNAL_FORMAT)
			val internalFmt = if (queriedFmt != 0) queriedFmt else GL14.GL_DEPTH_COMPONENT24

			if (opaqueDepthTexId == 0 || opaqueDepthWidth != w || opaqueDepthHeight != h || opaqueDepthFormat != internalFmt) {
				releaseOpaqueDepth()
				val tex = GL11.glGenTextures()
				GL11.glBindTexture(GL11.GL_TEXTURE_2D, tex)
				val (uploadFmt, uploadType, attachment) = depthFormatSpec(internalFmt)
				val prevUnpackPbo = GL11.glGetInteger(GL21.GL_PIXEL_UNPACK_BUFFER_BINDING)
				try {
					if (prevUnpackPbo != 0) GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, 0)
					GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, internalFmt, w, h, 0, uploadFmt, uploadType, null as ByteBuffer?)
				} finally {
					if (prevUnpackPbo != 0) GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, prevUnpackPbo)
				}
				GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST)
				GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST)
				GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE)
				GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE)
				GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL14.GL_TEXTURE_COMPARE_MODE, GL11.GL_NONE)

				val fbo = GL30.glGenFramebuffers()
				// Must bind GL_FRAMEBUFFER (both READ and DRAW) so glReadBuffer(GL_NONE) configures
				// this depth-only FBO and NEVER mutates mainRenderTarget's GL_READ_BUFFER to GL_NONE!
				GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, fbo)
				GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, attachment, GL11.GL_TEXTURE_2D, tex, 0)
				GL11.glDrawBuffer(GL11.GL_NONE)
				GL11.glReadBuffer(GL11.GL_NONE)
				val status = GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER)
				if (status != GL30.GL_FRAMEBUFFER_COMPLETE) {
					GL30.glDeleteFramebuffers(fbo)
					GL11.glDeleteTextures(tex)
					throw IllegalStateException("Opaque depth FBO incomplete: 0x${status.toString(16)}")
				}
				opaqueDepthTexId = tex
				opaqueDepthFboId = fbo
				opaqueDepthWidth = w
				opaqueDepthHeight = h
				opaqueDepthFormat = internalFmt
			}

			GL11.glDisable(GL11.GL_SCISSOR_TEST)
			GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, target.frameBufferId)
			GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, opaqueDepthFboId)
			GL30.glBlitFramebuffer(0, 0, w, h, 0, 0, w, h, GL11.GL_DEPTH_BUFFER_BIT, GL11.GL_NEAREST)
			capturedThisFrame = true
		} finally {
			if (prevScissor) GL11.glEnable(GL11.GL_SCISSOR_TEST) else GL11.glDisable(GL11.GL_SCISSOR_TEST)
			GL13.glActiveTexture(GL13.GL_TEXTURE0)
			GL11.glBindTexture(GL11.GL_TEXTURE_2D, prevTex)
			GL13.glActiveTexture(prevActiveTex)
			GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, prevReadFbo)
			GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, prevDrawFbo)
		}
	}

	private fun depthFormatSpec(internalFmt: Int): Triple<Int, Int, Int> = when (internalFmt) {
		GL30.GL_DEPTH24_STENCIL8 -> Triple(GL30.GL_DEPTH_STENCIL, GL30.GL_UNSIGNED_INT_24_8, GL30.GL_DEPTH_STENCIL_ATTACHMENT)
		GL30.GL_DEPTH32F_STENCIL8 -> Triple(GL30.GL_DEPTH_STENCIL, GL30.GL_FLOAT_32_UNSIGNED_INT_24_8_REV, GL30.GL_DEPTH_STENCIL_ATTACHMENT)
		GL30.GL_DEPTH_COMPONENT32F, GL11.GL_DEPTH_COMPONENT -> Triple(GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT, GL30.GL_DEPTH_ATTACHMENT)
		else -> Triple(GL11.GL_DEPTH_COMPONENT, GL11.GL_UNSIGNED_INT, GL30.GL_DEPTH_ATTACHMENT)
	}

	private fun releaseOpaqueDepth() {
		if (opaqueDepthFboId != 0) {
			GL30.glDeleteFramebuffers(opaqueDepthFboId)
			opaqueDepthFboId = 0
		}
		if (opaqueDepthTexId != 0) {
			GL11.glDeleteTextures(opaqueDepthTexId)
			opaqueDepthTexId = 0
		}
		opaqueDepthWidth = 0
		opaqueDepthHeight = 0
		opaqueDepthFormat = 0
		capturedThisFrame = false
	}

	@JvmStatic
	fun onShadersReloaded() {
		RenderSystem.assertOnRenderThread()
		deleteProgram()
		releaseOpaqueDepth()
		validatedOutputColorTexId = 0
		validatedOutputWidth = 0
		validatedOutputHeight = 0
		depthCaptureFailed = false
		compileAttempted = false
		failedLogged = false
		compiledLogged = false
		compiledReady = false
		ensureProgram()
	}

	private fun ensureProgram(): Boolean {
		if (programId != 0) return true
		if (compileAttempted) return false
		compileAttempted = true
		try {
			val vertSrc = loadShaderSource(VERT_ID, "/assets/realistic_tnt/shaders/post/shockwave.vsh")
			val fragSrc = loadShaderSource(FRAG_ID, "/assets/realistic_tnt/shaders/post/shockwave.fsh")
			val vert = compileShader(GL20.GL_VERTEX_SHADER, vertSrc, "shockwave.vsh")
			val frag = try {
				compileShader(GL20.GL_FRAGMENT_SHADER, fragSrc, "shockwave.fsh")
			} catch (t: Throwable) {
				GL20.glDeleteShader(vert)
				throw t
			}
			val prog = GL20.glCreateProgram()
			GL20.glAttachShader(prog, vert)
			GL20.glAttachShader(prog, frag)
			GL20.glLinkProgram(prog)
			GL20.glDeleteShader(vert)
			GL20.glDeleteShader(frag)
			if (GL20.glGetProgrami(prog, GL20.GL_LINK_STATUS) == GL11.GL_FALSE) {
				val log = GL20.glGetProgramInfoLog(prog)
				GL20.glDeleteProgram(prog)
				throw IllegalStateException("Shockwave shader link failed: $log")
			}
			val uboIndex = GL31.glGetUniformBlockIndex(prog, "ShockwaveUniforms")
			if (uboIndex == GL31.GL_INVALID_INDEX) {
				GL20.glDeleteProgram(prog)
				throw IllegalStateException("ShockwaveUniforms UBO block not found in linked shader")
			}
			GL31.glUniformBlockBinding(prog, uboIndex, UBO_BINDING_POINT)

			val prevProg = GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM)
			try {
				GL20.glUseProgram(prog)
				GL20.glUniform1i(GL20.glGetUniformLocation(prog, "InSampler"), 0)
				GL20.glUniform1i(GL20.glGetUniformLocation(prog, "DepthSampler"), 1)
				GL20.glUniform1i(GL20.glGetUniformLocation(prog, "OpaqueDepthSampler"), 2)
			} finally {
				GL20.glUseProgram(prevProg)
			}

			programId = prog
			compiledReady = true
			if (!compiledLogged) {
				compiledLogged = true
				RealisticTnt.LOGGER.info("Realistic TNT 1.21.1 shockwave post-processing shader compiled successfully")
			}
			return true
		} catch (t: Throwable) {
			compiledReady = false
			if (!failedLogged) {
				failedLogged = true
				RealisticTnt.LOGGER.warn("Shockwave post-processing shader unavailable; falling back to Layer 1 effects: {}", t.message)
			}
			return false
		}
	}

	private fun loadShaderSource(id: ResourceLocation, classpathFallback: String): String {
		val rm = Minecraft.getInstance().resourceManager
		val res = rm.getResource(id)
		if (res.isPresent) {
			return res.get().open().bufferedReader(Charsets.UTF_8).use { it.readText() }
		}
		val stream = ShockwaveRenderer::class.java.getResourceAsStream(classpathFallback)
			?: throw IllegalStateException("Missing shader resource: $id")
		return stream.bufferedReader(Charsets.UTF_8).use { it.readText() }
	}

	private fun compileShader(type: Int, src: String, label: String): Int {
		val id = GL20.glCreateShader(type)
		GL20.glShaderSource(id, src)
		GL20.glCompileShader(id)
		if (GL20.glGetShaderi(id, GL20.GL_COMPILE_STATUS) == GL11.GL_FALSE) {
			val log = GL20.glGetShaderInfoLog(id)
			GL20.glDeleteShader(id)
			throw IllegalStateException("$label compilation failed: $log")
		}
		return id
	}

	@JvmStatic
	fun render(
		gameRenderer: GameRenderer,
		camera: Camera,
		deltaTracker: DeltaTracker,
		viewRot: Matrix4f,
		effectiveProj: Matrix4f,
	) {
		val client = Minecraft.getInstance()
		val level = client.level ?: return
		val dimension = level.dimension().location().toString()
		val tuning = BlastConfig.get()
		val isOverworldSky = level.effects().skyType() == DimensionSpecialEffects.SkyType.NORMAL
		val hasBlasts = ClientBlastManager.hasActiveBlasts(dimension)
		val hasTsunamis = tuning.tsunamiShader && ClientBlastManager.hasActiveTsunamis(dimension)
		val hasWinter = isOverworldSky && NuclearWinterClient.isVisible(dimension)
		if (!hasBlasts && !hasTsunamis && !hasWinter && ClientBlastManager.impactIntensity() * tuning.tntDistortion <= 0.001f) {
			// Ensure warmup happens once so needsOpaqueDepth() is ready before the first blast frame.
			if (!compileAttempted) ensureProgram()
			return
		}
		if (!ensureProgram()) return

		try {
			renderInternal(client, camera, deltaTracker, viewRot, effectiveProj, dimension, isOverworldSky)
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
		client: Minecraft,
		camera: Camera,
		deltaTracker: DeltaTracker,
		viewRot: Matrix4f,
		effectiveProj: Matrix4f,
		dimension: String,
		isOverworld: Boolean,
	) {
		val level = client.level ?: return
		val target = client.mainRenderTarget
		val colorTexId = target.colorTextureId
		val w = target.width
		val h = target.height
		val irisActive = IrisCloudCompat.active()
		// In Fabulous graphics mode, the transparency chain blits a fullscreen quad into mainRenderTarget,
		// overwriting its depth; read the preserved world depth from LevelRenderer.translucentTarget instead.
		// When Iris is active, Iris renders into mainRenderTarget and translucentTarget may hold stale depth.
		val depthTarget = if (!irisActive && Minecraft.useShaderTransparency()) {
			client.levelRenderer.getTranslucentTarget()?.takeIf { it.width == w && it.height == h && it.depthTextureId > 0 } ?: target
		} else {
			target
		}
		val depthTexId = depthTarget.depthTextureId
		if (colorTexId <= 0 || depthTexId <= 0 || w <= 0 || h <= 0) return

		invViewRot.set(viewRot).invert()
		invProj.set(effectiveProj).invert()
		if (!invViewRot.isFinite || !invProj.isFinite) return

		val prevDrawFbo = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING)
		val prevReadFbo = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING)
		val prevProg = GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM)
		val prevVao = GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING)
		val prevUbo = GL11.glGetInteger(GL31.GL_UNIFORM_BUFFER_BINDING)
		val prevUboBinding0 = GL30.glGetIntegeri(GL31.GL_UNIFORM_BUFFER_BINDING, UBO_BINDING_POINT)
		val prevUboStart0 = GL32.glGetInteger64i(GL31.GL_UNIFORM_BUFFER_START, UBO_BINDING_POINT)
		val prevUboSize0 = GL32.glGetInteger64i(GL31.GL_UNIFORM_BUFFER_SIZE, UBO_BINDING_POINT)
		val prevActiveTex = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE)
		GL13.glActiveTexture(GL13.GL_TEXTURE0)
		val prevTex0 = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D)
		val prevSampler0 = GL11.glGetInteger(GL33.GL_SAMPLER_BINDING)
		GL13.glActiveTexture(GL13.GL_TEXTURE1)
		val prevTex1 = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D)
		val prevSampler1 = GL11.glGetInteger(GL33.GL_SAMPLER_BINDING)
		GL13.glActiveTexture(GL13.GL_TEXTURE2)
		val prevTex2 = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D)
		val prevSampler2 = GL11.glGetInteger(GL33.GL_SAMPLER_BINDING)
		viewportBuf.clear()
		GL11.glGetIntegerv(GL11.GL_VIEWPORT, viewportBuf)
		val prevVpX = viewportBuf.get(0)
		val prevVpY = viewportBuf.get(1)
		val prevVpW = viewportBuf.get(2)
		val prevVpH = viewportBuf.get(3)
		colorMaskBuf.clear()
		GL11.glGetBooleanv(GL11.GL_COLOR_WRITEMASK, colorMaskBuf)
		val prevMaskR = colorMaskBuf.get(0).toInt() != 0
		val prevMaskG = colorMaskBuf.get(1).toInt() != 0
		val prevMaskB = colorMaskBuf.get(2).toInt() != 0
		val prevMaskA = colorMaskBuf.get(3).toInt() != 0
		val prevDepthTest = GL11.glIsEnabled(GL11.GL_DEPTH_TEST)
		val prevDepthMask = GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK)
		val prevStencil = GL11.glIsEnabled(GL11.GL_STENCIL_TEST)
		val prevCull = GL11.glIsEnabled(GL11.GL_CULL_FACE)
		val prevBlend = GL11.glIsEnabled(GL11.GL_BLEND)
		val prevScissor = GL11.glIsEnabled(GL11.GL_SCISSOR_TEST)
		var outputAttached = false

		try {
			ensureResources(colorTexId, w, h)
			if (scratchTexId == 0 || scratchFboId == 0 || outputFboId == 0 || vaoId == 0 || uboId == 0) return

			// 1. Copy current scene color from mainRenderTarget into scratch texture.
			// Scissor test and color writemask affect glBlitFramebuffer, and GL_READ_BUFFER must be COLOR_ATTACHMENT0.
			GL11.glDisable(GL11.GL_SCISSOR_TEST)
			GL11.glColorMask(true, true, true, true)
			GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, target.frameBufferId)
			GL11.glReadBuffer(GL30.GL_COLOR_ATTACHMENT0)
			GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, scratchFboId)
			GL11.glDrawBuffer(GL30.GL_COLOR_ATTACHMENT0)
			GL30.glBlitFramebuffer(0, 0, w, h, 0, 0, w, h, GL11.GL_COLOR_BUFFER_BIT, GL11.GL_NEAREST)

			// 2. Assemble ShockwaveUniforms (exact 880-byte std140 layout).
			val partialTick = deltaTracker.getGameTimeDeltaPartialTick(false)
			val camPos = camera.position

			val tuning = BlastConfig.get()
			val rawCloudH = level.effects().cloudHeight
			val cloudHeight = if (rawCloudH.isFinite()) rawCloudH else DEFAULT_CLOUD_HEIGHT
			val cloudProfile = IrisCloudCompat.snapshot(cloudHeight, isOverworld)

			val sunX: Float
			val sunY: Float
			val sunZ: Float
			if (isOverworld) {
				val a = level.getSunAngle(partialTick).toDouble()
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
			val skyColor = level.getSkyColor(camPos, partialTick)
			val slots = ClientBlastManager.activeSlots(dimension, camPos.x, camPos.y, camPos.z)
			val activeWaves = if (tuning.tsunamiShader) {
				ClientBlastManager.activeTsunamis(dimension, maxSlots = 2)
			} else {
				emptyList()
			}

			val opaqueId = when {
				capturedThisFrame && opaqueDepthTexId != 0 && opaqueDepthWidth == w && opaqueDepthHeight == h -> opaqueDepthTexId
				irisActive -> IrisCloudCompat.opaqueDepthTextureId().takeIf { it > 0 && GL11.glIsTexture(it) } ?: 0
				else -> 0
			}
			val opaqueFlag = if (opaqueId != 0) 1.0f else 0.0f

			uboBuffer.clear()
			putMat4(uboBuffer, viewRot)
			putMat4(uboBuffer, invViewRot)
			putMat4(uboBuffer, effectiveProj)
			putMat4(uboBuffer, invProj)
			// CameraPosAndZMode.w = 0.0f for 1.21.1 standard OpenGL [-1, 1] NDC depth.
			putVec4(uboBuffer, wrapCoord(camPos.x), camPos.y.toFloat(), wrapCoord(camPos.z), 0.0f)
			putVec4(uboBuffer, w.toFloat(), h.toFloat(), tuning.tntFlash, tuning.tntDistortion)
			putVec4(uboBuffer, sunX, sunY, sunZ, tuning.tntDetail.toFloat())
			val mushroomMinSize = BlastMath.visualSize(tuning.mushroomMinYield)
			val mushroomFullSize = BlastMath.visualSize(tuning.mushroomFullYield)
			putVec4(uboBuffer, lightX, lightY, lightZ, mushroomMinSize)
			putVec4(uboBuffer, skyColor.x.toFloat(), skyColor.y.toFloat(), skyColor.z.toFloat(), mushroomFullSize)
			for (i in 0 until 6) {
				val v = slots[i]
				putVec4(uboBuffer, v[0], v[1], v[2], v[3])
			}
			val packCloudLayer = cloudProfile.layer
			val packSky = packCloudLayer != null && packCloudLayer.isFinite()
			putVec4(
				uboBuffer,
				ClientBlastManager.impactIntensity(),
				if (packSky && !cloudProfile.nativePatched) 1.0f else 0.0f,
				if (packSky) packCloudLayer - camPos.y.toFloat() else 0.0f,
				opaqueFlag,
			)
			for (slot in 0 until 2) {
				val entry = activeWaves.getOrNull(slot)
				if (entry == null) {
					repeat(11) { putVec4(uboBuffer, 0.0f, 0.0f, 0.0f, 0.0f) }
				} else {
					val (wave, ageSecs, fade) = entry
					putVec4(
						uboBuffer,
						(wave.cx - camPos.x).toFloat(),
						(wave.seaLevel - camPos.y).toFloat(),
						(wave.cz - camPos.z).toFloat(),
						ageSecs,
					)
					putVec4(uboBuffer, wave.peakHeight, wave.speedBlocksPerSec, wave.startRadius, wave.travelDist)
					putVec4(uboBuffer, wave.thickness, wave.seed, if (tuning.tsunamiShader) 1.0f else 0.0f, fade)
					for (chunk in 0 until 4) {
						val o = chunk * 4
						putVec4(
							uboBuffer,
							wave.sectorScales.getOrElse(o) { 0.0f },
							wave.sectorScales.getOrElse(o + 1) { 0.0f },
							wave.sectorScales.getOrElse(o + 2) { 0.0f },
							wave.sectorScales.getOrElse(o + 3) { 0.0f },
						)
					}
					for (chunk in 0 until 4) {
						val o = chunk * 4
						putVec4(
							uboBuffer,
							wave.sectorStartR.getOrElse(o) { 0.0f },
							wave.sectorStartR.getOrElse(o + 1) { 0.0f },
							wave.sectorStartR.getOrElse(o + 2) { 0.0f },
							wave.sectorStartR.getOrElse(o + 3) { 0.0f },
						)
					}
				}
			}
			frameIndex = (frameIndex + 1) and 1023
			putVec4(uboBuffer, cloudHeight - camPos.y.toFloat(), if (irisActive) 1.0f else 0.0f, 0.0f, frameIndex.toFloat())
			for (i in 6 until 9) {
				val v = slots[i]
				putVec4(uboBuffer, v[0], v[1], v[2], v[3])
			}
			val winter = if (isOverworld && NuclearWinterClient.isVisible(dimension)) NuclearWinterClient.intensity(dimension) else 0.0f
			putVec4(uboBuffer, winter, NuclearWinterMath.sunlight(winter), if (isOverworld) NuclearWinterClient.skyFlash() else 0.0f, 0.0f)
			uboBuffer.flip()

			GL15.glBindBuffer(GL31.GL_UNIFORM_BUFFER, uboId)
			GL15.glBufferSubData(GL31.GL_UNIFORM_BUFFER, 0L, uboBuffer)
			GL30.glBindBufferBase(GL31.GL_UNIFORM_BUFFER, UBO_BINDING_POINT, uboId)

			// 3. Draw fullscreen triangle into mainRenderTarget's color texture via a color-only FBO
			// (no depth attachment). Binding target.frameBufferId while sampling target.depthTextureId
			// is an OpenGL 3.3 §4.4.3 rendering feedback loop (even with depth test/writes disabled):
			// on NVIDIA, the driver omits the WAR barrier before GameRenderer.renderItemInHand's
			// glClear(GL_DEPTH_BUFFER_BIT), letting the fast Z-clear overwrite depth to 1.0 under the
			// last top-of-screen shader warps (leaking the explosion cloud across the top strip).
			GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, outputFboId)
			GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, colorTexId, 0)
			outputAttached = true
			GL11.glDrawBuffer(GL30.GL_COLOR_ATTACHMENT0)
			GL11.glReadBuffer(GL30.GL_COLOR_ATTACHMENT0)
			if (validatedOutputColorTexId != colorTexId || validatedOutputWidth != w || validatedOutputHeight != h) {
				val status = GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER)
				if (status != GL30.GL_FRAMEBUFFER_COMPLETE) {
					throw IllegalStateException("Shockwave output FBO incomplete: 0x${status.toString(16)}")
				}
				validatedOutputColorTexId = colorTexId
				validatedOutputWidth = w
				validatedOutputHeight = h
			}
			GL11.glViewport(0, 0, w, h)
			GL11.glColorMask(true, true, true, true)
			GL11.glDisable(GL11.GL_DEPTH_TEST)
			GL11.glDepthMask(false)
			GL11.glDisable(GL11.GL_STENCIL_TEST)
			GL11.glDisable(GL11.GL_CULL_FACE)
			GL11.glDisable(GL11.GL_BLEND)
			GL11.glDisable(GL11.GL_SCISSOR_TEST)

			GL33.glBindSampler(0, 0)
			GL33.glBindSampler(1, 0)
			GL33.glBindSampler(2, 0)
			GL13.glActiveTexture(GL13.GL_TEXTURE0)
			GL11.glBindTexture(GL11.GL_TEXTURE_2D, scratchTexId)
			GL13.glActiveTexture(GL13.GL_TEXTURE1)
			GL11.glBindTexture(GL11.GL_TEXTURE_2D, depthTexId)
			GL13.glActiveTexture(GL13.GL_TEXTURE2)
			GL11.glBindTexture(GL11.GL_TEXTURE_2D, if (opaqueId != 0) opaqueId else depthTexId)

			GL20.glUseProgram(programId)
			GL30.glBindVertexArray(vaoId)
			GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3)
		} finally {
			// Detach mainRenderTarget's color texture before leaving so outputFboId never retains
			// a zombie reference to old VRAM across window resizes, fullscreen toggles, or Iris reloads.
			if (outputAttached && outputFboId != 0) {
				GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, outputFboId)
				GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, 0, 0)
			}
			GL30.glBindVertexArray(prevVao)
			GL20.glUseProgram(prevProg)
			if (prevUboBinding0 != 0 && prevUboSize0 > 0L && prevUboStart0 >= 0L) {
				GL30.glBindBufferRange(GL31.GL_UNIFORM_BUFFER, UBO_BINDING_POINT, prevUboBinding0, prevUboStart0, prevUboSize0)
			} else {
				GL30.glBindBufferBase(GL31.GL_UNIFORM_BUFFER, UBO_BINDING_POINT, prevUboBinding0)
			}
			GL15.glBindBuffer(GL31.GL_UNIFORM_BUFFER, prevUbo)
			GL33.glBindSampler(2, prevSampler2)
			GL33.glBindSampler(1, prevSampler1)
			GL33.glBindSampler(0, prevSampler0)
			GL13.glActiveTexture(GL13.GL_TEXTURE2)
			GL11.glBindTexture(GL11.GL_TEXTURE_2D, prevTex2)
			GL13.glActiveTexture(GL13.GL_TEXTURE1)
			GL11.glBindTexture(GL11.GL_TEXTURE_2D, prevTex1)
			GL13.glActiveTexture(GL13.GL_TEXTURE0)
			GL11.glBindTexture(GL11.GL_TEXTURE_2D, prevTex0)
			GL13.glActiveTexture(prevActiveTex)
			GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, prevDrawFbo)
			GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, prevReadFbo)
			GL11.glViewport(prevVpX, prevVpY, prevVpW, prevVpH)
			GL11.glColorMask(prevMaskR, prevMaskG, prevMaskB, prevMaskA)
			GL11.glDepthMask(prevDepthMask)
			if (prevDepthTest) GL11.glEnable(GL11.GL_DEPTH_TEST) else GL11.glDisable(GL11.GL_DEPTH_TEST)
			if (prevStencil) GL11.glEnable(GL11.GL_STENCIL_TEST) else GL11.glDisable(GL11.GL_STENCIL_TEST)
			if (prevCull) GL11.glEnable(GL11.GL_CULL_FACE) else GL11.glDisable(GL11.GL_CULL_FACE)
			if (prevBlend) GL11.glEnable(GL11.GL_BLEND) else GL11.glDisable(GL11.GL_BLEND)
			if (prevScissor) GL11.glEnable(GL11.GL_SCISSOR_TEST) else GL11.glDisable(GL11.GL_SCISSOR_TEST)
		}
	}

	private fun ensureResources(srcColorTexId: Int, w: Int, h: Int) {
		GL13.glActiveTexture(GL13.GL_TEXTURE0)
		GL11.glBindTexture(GL11.GL_TEXTURE_2D, srcColorTexId)
		val queried = GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_INTERNAL_FORMAT)
		val internalFmt = if (queried != 0) queried else GL11.GL_RGBA8

		if (scratchTexId == 0 || scratchWidth != w || scratchHeight != h || scratchInternalFormat != internalFmt) {
			if (scratchFboId != 0) {
				GL30.glDeleteFramebuffers(scratchFboId)
				scratchFboId = 0
			}
			if (scratchTexId != 0) {
				GL11.glDeleteTextures(scratchTexId)
				scratchTexId = 0
			}
			val tex = GL11.glGenTextures()
			GL11.glBindTexture(GL11.GL_TEXTURE_2D, tex)
			val pixelType = if (internalFmt == GL30.GL_RGBA16F || internalFmt == GL30.GL_RGBA32F || internalFmt == GL30.GL_R11F_G11F_B10F) {
				GL11.GL_FLOAT
			} else {
				GL11.GL_UNSIGNED_BYTE
			}
			val prevUnpackPbo = GL11.glGetInteger(GL21.GL_PIXEL_UNPACK_BUFFER_BINDING)
			try {
				if (prevUnpackPbo != 0) GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, 0)
				GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, internalFmt, w, h, 0, GL11.GL_RGBA, pixelType, null as ByteBuffer?)
			} finally {
				if (prevUnpackPbo != 0) GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, prevUnpackPbo)
			}
			GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR)
			GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR)
			GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE)
			GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE)

			val fbo = GL30.glGenFramebuffers()
			GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, fbo)
			GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, tex, 0)
			GL11.glDrawBuffer(GL30.GL_COLOR_ATTACHMENT0)
			GL11.glReadBuffer(GL30.GL_COLOR_ATTACHMENT0)
			val status = GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER)
			if (status != GL30.GL_FRAMEBUFFER_COMPLETE) {
				GL30.glDeleteFramebuffers(fbo)
				GL11.glDeleteTextures(tex)
				throw IllegalStateException("Scratch color FBO incomplete: 0x${status.toString(16)}")
			}
			scratchTexId = tex
			scratchFboId = fbo
			scratchWidth = w
			scratchHeight = h
			scratchInternalFormat = internalFmt
		}
		if (outputFboId == 0) {
			outputFboId = GL30.glGenFramebuffers()
		}
		if (vaoId == 0) {
			vaoId = GL30.glGenVertexArrays()
		}
		if (uboId == 0) {
			uboId = GL15.glGenBuffers()
			GL15.glBindBuffer(GL31.GL_UNIFORM_BUFFER, uboId)
			GL15.glBufferData(GL31.GL_UNIFORM_BUFFER, UBO_SIZE.toLong(), GL15.GL_DYNAMIC_DRAW)
		}
	}

	fun putMat4(buf: ByteBuffer, m: Matrix4f) {
		buf.putFloat(m.m00()).putFloat(m.m01()).putFloat(m.m02()).putFloat(m.m03())
		buf.putFloat(m.m10()).putFloat(m.m11()).putFloat(m.m12()).putFloat(m.m13())
		buf.putFloat(m.m20()).putFloat(m.m21()).putFloat(m.m22()).putFloat(m.m23())
		buf.putFloat(m.m30()).putFloat(m.m31()).putFloat(m.m32()).putFloat(m.m33())
	}

	fun putVec4(buf: ByteBuffer, x: Float, y: Float, z: Float, w: Float) {
		buf.putFloat(x)
		buf.putFloat(y)
		buf.putFloat(z)
		buf.putFloat(w)
	}

	private fun deleteProgram() {
		if (programId != 0) {
			GL20.glDeleteProgram(programId)
			programId = 0
		}
	}

	@JvmStatic
	fun close() {
		deleteProgram()
		releaseOpaqueDepth()
		if (outputFboId != 0) {
			GL30.glDeleteFramebuffers(outputFboId)
			outputFboId = 0
		}
		validatedOutputColorTexId = 0
		validatedOutputWidth = 0
		validatedOutputHeight = 0
		if (scratchFboId != 0) {
			GL30.glDeleteFramebuffers(scratchFboId)
			scratchFboId = 0
		}
		if (scratchTexId != 0) {
			GL11.glDeleteTextures(scratchTexId)
			scratchTexId = 0
		}
		scratchWidth = 0
		scratchHeight = 0
		scratchInternalFormat = 0
		if (vaoId != 0) {
			GL30.glDeleteVertexArrays(vaoId)
			vaoId = 0
		}
		if (uboId != 0) {
			GL15.glDeleteBuffers(uboId)
			uboId = 0
		}
		compileAttempted = false
		compiledReady = false
	}
}
