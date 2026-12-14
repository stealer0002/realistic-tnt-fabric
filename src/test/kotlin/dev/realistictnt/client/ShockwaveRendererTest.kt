package dev.realistictnt.client

import dev.realistictnt.core.BlastMath
import dev.realistictnt.core.SyncClock
import org.joml.Matrix4f
import org.junit.jupiter.api.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ShockwaveRendererTest {
	@Test
	fun uboLayoutMatchesShockwaveUniformsBlock() {
		assertEquals(4, ShockwaveRenderer.UBO_MAT4S)
		assertEquals(39, ShockwaveRenderer.UBO_VEC4S)
		assertEquals(880, ShockwaveRenderer.UBO_SIZE)

		val m = Matrix4f(
			1f, 2f, 3f, 4f,
			5f, 6f, 7f, 8f,
			9f, 10f, 11f, 12f,
			13f, 14f, 15f, 16f,
		)
		// Heap ByteBuffer verifies putMat4 never invokes JOML MemUtilUnsafe on a non-direct buffer.
		val buf = ByteBuffer.allocate(ShockwaveRenderer.UBO_SIZE).order(ByteOrder.nativeOrder())
		repeat(ShockwaveRenderer.UBO_MAT4S) { ShockwaveRenderer.putMat4(buf, m) }
		repeat(ShockwaveRenderer.UBO_VEC4S) { i -> ShockwaveRenderer.putVec4(buf, i.toFloat(), 1f, 2f, 3f) }
		assertEquals(ShockwaveRenderer.UBO_SIZE, buf.position())
		buf.flip()
		for (expected in 1..16) {
			assertEquals(expected.toFloat(), buf.getFloat(), "column-major float #$expected")
		}
	}

	@Test
	fun shockwaveShaderUsesGlsl330CoreAndStandardZHelpers() {
		val vsh = Files.readString(Path.of("src/client/resources/assets/realistic_tnt/shaders/post/shockwave.vsh"))
		val fsh = Files.readString(Path.of("src/client/resources/assets/realistic_tnt/shaders/post/shockwave.fsh"))
		assertTrue(vsh.startsWith("#version 330 core"))
		assertTrue(fsh.startsWith("#version 330 core"))
		assertFalse(fsh.contains("GL_ARB_separate_shader_objects"))
		assertTrue(fsh.contains("bool tnt_is_geometry(float d)"))
		assertTrue(fsh.contains("bool tnt_is_closer(float a, float b)"))
		assertFalse(fsh.contains("TNT_SKY_DEPTH"))

		val blockStart = fsh.indexOf("layout(std140) uniform ShockwaveUniforms {")
		val blockEnd = fsh.indexOf("};", blockStart)
		assertTrue(blockStart >= 0 && blockEnd > blockStart)
		val block = fsh.substring(blockStart, blockEnd)
		val mat4Count = Regex("""\bmat4\s+\w+\s*;""").findAll(block).count()
		val vec4Count = Regex("""\bvec4\s+\w+\s*;""").findAll(block).count()
		assertEquals(ShockwaveRenderer.UBO_MAT4S, mat4Count)
		assertEquals(ShockwaveRenderer.UBO_VEC4S, vec4Count)
	}

	@Test
	fun opaqueDepthFboDoesNotMutateMainReadBufferToNone() {
		val src = Files.readString(Path.of("src/client/kotlin/dev/realistictnt/client/ShockwaveRenderer.kt"))
		val copyStart = src.indexOf("private fun copyOpaqueDepth")
		val copyEnd = src.indexOf("private fun depthFormatSpec", copyStart)
		assertTrue(copyStart >= 0 && copyEnd > copyStart)
		val copyBody = src.substring(copyStart, copyEnd)

		// Regression guard: glReadBuffer(GL_NONE) affects GL_READ_FRAMEBUFFER, so opaqueDepthFboId
		// must be bound to GL_FRAMEBUFFER (not only GL_DRAW_FRAMEBUFFER) beforehand or it permanently
		// sets mainRenderTarget's GL_READ_BUFFER to GL_NONE and turns the screen black on color blit.
		val bindBothIdx = copyBody.indexOf("GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, fbo)")
		val readNoneIdx = copyBody.indexOf("GL11.glReadBuffer(GL11.GL_NONE)")
		assertTrue(bindBothIdx >= 0 && readNoneIdx > bindBothIdx, "opaque FBO must bind GL_FRAMEBUFFER before glReadBuffer(GL_NONE)")
		assertFalse(copyBody.contains("GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, fbo)"))

		// Color blit in renderInternal must also explicitly ensure GL_READ_BUFFER = GL_COLOR_ATTACHMENT0,
		// scissor disabled, and color writemask enabled before glBlitFramebuffer.
		val renderStart = src.indexOf("private fun renderInternal")
		val blitIdx = src.indexOf("GL30.glBlitFramebuffer(0, 0, w, h, 0, 0, w, h, GL11.GL_COLOR_BUFFER_BIT", renderStart)
		assertTrue(blitIdx > renderStart)
		val beforeBlit = src.substring(renderStart, blitIdx)
		assertTrue(beforeBlit.contains("GL11.glDisable(GL11.GL_SCISSOR_TEST)"))
		assertTrue(beforeBlit.contains("GL11.glColorMask(true, true, true, true)"))
		assertTrue(beforeBlit.contains("GL11.glReadBuffer(GL30.GL_COLOR_ATTACHMENT0)"))
	}

	@Test
	fun shockwaveRendererGuardsSamplersPboIrisFabulousAndSingularMatrices() {
		val src = Files.readString(Path.of("src/client/kotlin/dev/realistictnt/client/ShockwaveRenderer.kt"))
		// Fabulous translucentTarget must not be used when Iris owns rendering.
		assertTrue(src.contains("if (!irisActive && Minecraft.useShaderTransparency())"))
		// Singular matrices during window resize/F11 must bail out before GL blit / UBO upload.
		assertTrue(src.contains("if (!invViewRot.isFinite || !invProj.isFinite) return"))
		// Sampler objects on units 0..2 must be saved (GL 3.3 Core per-active-unit), unbound, and restored.
		assertTrue(src.contains("GL11.glGetInteger(GL33.GL_SAMPLER_BINDING)"))
		assertTrue(src.contains("GL33.glBindSampler(0, 0)"))
		assertTrue(src.contains("GL33.glBindSampler(1, 0)"))
		assertTrue(src.contains("GL33.glBindSampler(2, 0)"))
		assertTrue(src.contains("GL33.glBindSampler(0, prevSampler0)"))
		assertTrue(src.contains("GL33.glBindSampler(1, prevSampler1)"))
		assertTrue(src.contains("GL33.glBindSampler(2, prevSampler2)"))
		// GL_PIXEL_UNPACK_BUFFER must be unbound before glTexImage2D(..., null) in both depth & scratch setup.
		assertEquals(2, Regex("""GL21\.GL_PIXEL_UNPACK_BUFFER_BINDING""").findAll(src).count())
		assertEquals(2, Regex("""GL15\.glBindBuffer\(GL21\.GL_PIXEL_UNPACK_BUFFER, 0\)""").findAll(src).count())
	}

	@Test
	fun mushroomMarchUsesScaleInvariantExtinctionAndPerFragmentCloudClearing() {
		val fsh = Files.readString(Path.of("src/client/resources/assets/realistic_tnt/shaders/post/shockwave.fsh"))
		assertTrue(fsh.contains("float sizeNorm = pow(min(1.0, 24.0 / max(b.s, 1.0)), 0.88);"))
		assertTrue(fsh.contains("float blastFrontDist = min(length(b.c), cloudHitT);"))
		assertTrue(fsh.contains("if (translucent && blastFrontDist > scene_dist)"))

		val cloudJson = Files.readString(Path.of("src/client/resources/assets/minecraft/shaders/core/rendertype_clouds.json"))
		val cloudVsh = Files.readString(Path.of("src/client/resources/assets/minecraft/shaders/core/rendertype_clouds.vsh"))
		val cloudFsh = Files.readString(Path.of("src/client/resources/assets/minecraft/shaders/core/rendertype_clouds.fsh"))
		assertTrue(cloudVsh.contains("out vec3 cloudCamRel;"))
		assertTrue(cloudFsh.contains("in vec3 cloudCamRel;"))
		assertTrue(cloudFsh.contains("_rtntWavePush"))
		assertTrue(cloudFsh.contains("if (color.a < 0.1)"))
		assertFalse(cloudJson.contains("CloudFrustumMat"))
	}

	@Test
	fun postPassUsesColorOnlyOutputFboToAvoidDepthFeedbackLoop() {
		val src = Files.readString(Path.of("src/client/kotlin/dev/realistictnt/client/ShockwaveRenderer.kt"))
		val renderStart = src.indexOf("private fun renderInternal")
		val ensureStart = src.indexOf("private fun ensureResources", renderStart)
		assertTrue(renderStart >= 0 && ensureStart > renderStart)
		val renderBody = src.substring(renderStart, ensureStart)

		// Regression guard: drawing back into target.frameBufferId while sampling DepthSampler =
		// target.depthTextureId violates OpenGL 3.3 §4.4.3 and races with renderItemInHand's
		// subsequent glClear(GL_DEPTH_BUFFER_BIT), leaking the explosion cloud across the top strip.
		assertFalse(renderBody.contains("GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, target.frameBufferId)"))
		val bindOutIdx = renderBody.indexOf("GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, outputFboId)")
		val attachIdx = renderBody.indexOf("GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, colorTexId, 0)")
		val drawIdx = renderBody.indexOf("GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3)")
		val detachIdx = renderBody.indexOf("GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, 0, 0)")
		assertTrue(bindOutIdx >= 0 && attachIdx > bindOutIdx && drawIdx > attachIdx && detachIdx > drawIdx)
		assertFalse(renderBody.contains("GL30.GL_DEPTH_ATTACHMENT"))

		// Cleanup and MainTarget depth upload type match.
		assertTrue(src.contains("GL30.glDeleteFramebuffers(outputFboId)"))
		assertTrue(src.contains("GL30.GL_DEPTH_COMPONENT32F, GL11.GL_DEPTH_COMPONENT -> Triple(GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT, GL30.GL_DEPTH_ATTACHMENT)"))
	}

	@Test
	fun uboIndexedRangeStateIsSavedAndRestoredBeforeGenericBinding() {
		val src = Files.readString(Path.of("src/client/kotlin/dev/realistictnt/client/ShockwaveRenderer.kt"))
		val renderStart = src.indexOf("private fun renderInternal")
		val ensureStart = src.indexOf("private fun ensureResources", renderStart)
		assertTrue(renderStart >= 0 && ensureStart > renderStart)
		val renderBody = src.substring(renderStart, ensureStart)

		// Must save indexed binding, start offset, and size for UBO slot 0.
		assertTrue(renderBody.contains("GL30.glGetIntegeri(GL31.GL_UNIFORM_BUFFER_BINDING, UBO_BINDING_POINT)"))
		assertTrue(renderBody.contains("GL32.glGetInteger64i(GL31.GL_UNIFORM_BUFFER_START, UBO_BINDING_POINT)"))
		assertTrue(renderBody.contains("GL32.glGetInteger64i(GL31.GL_UNIFORM_BUFFER_SIZE, UBO_BINDING_POINT)"))

		// In finally, restore range when size > 0, base otherwise, strictly BEFORE restoring generic GL_UNIFORM_BUFFER.
		val finallyStart = renderBody.indexOf("} finally {")
		assertTrue(finallyStart > 0)
		val finallyBody = renderBody.substring(finallyStart)
		val rangeIdx = finallyBody.indexOf("GL30.glBindBufferRange(GL31.GL_UNIFORM_BUFFER, UBO_BINDING_POINT, prevUboBinding0, prevUboStart0, prevUboSize0)")
		val baseIdx = finallyBody.indexOf("GL30.glBindBufferBase(GL31.GL_UNIFORM_BUFFER, UBO_BINDING_POINT, prevUboBinding0)")
		val genericIdx = finallyBody.indexOf("GL15.glBindBuffer(GL31.GL_UNIFORM_BUFFER, prevUbo)")
		assertTrue(rangeIdx >= 0 && baseIdx > rangeIdx && genericIdx > baseIdx)
	}

	@Test
	fun lateJoinBlastAndTsunamiSyncPreserveAgeWithoutStaleDropOrSpike() {
		val now = 1_000_000_000_000L
		val ageTicks = 1300 // 65s old (> LOST_NANOS = 60s), e.g. huge nuke seen on late join / dimension change
		val size = 180.0f
		val blast = ClientBlastManager.ClientBlast(
			id = 42L,
			dimension = "minecraft:overworld",
			center = doubleArrayOf(100.0, 70.0, 200.0),
			ground = 64.0,
			power = 200.0f,
			yieldTnt = 50_000.0f,
			size = size,
			seed = 0.5f,
			bornNanos = now - ageTicks.toLong() * 50_000_000L,
			ticks = ageTicks,
			lateTicks = ageTicks,
			clock = SyncClock(ageTicks, now),
			lastSyncNanos = now,
		)
		assertFalse(blast.isStale(now), "Late-joined blast must anchor lastSyncNanos to receipt time, not bornNanos")
		assertTrue(blast.isStillActive(now), "Late-joined active nuke must stay active on arrival")
		assertEquals(65.0f, blast.ageSecs(now), 0.001f, "Late-joined SyncClock must start at exact ageTicks without +2.5t jump")
		val expectedFront = BlastMath.shockSpeed(size).toDouble() * (ageTicks - 2.0) / 20.0
		assertEquals(expectedFront, blast.visibleFront(now), 1e-3)

		val mgrSrc = Files.readString(Path.of("src/client/kotlin/dev/realistictnt/client/ClientBlastManager.kt"))
		assertTrue(mgrSrc.contains("clock = SyncClock(ageTicks, now)"))
		assertTrue(mgrSrc.contains("lastSyncNanos = now"))
		assertTrue(mgrSrc.contains("if (!payload.isUpdate && ageTicks == 0)"))

		val wave = ClientBlastManager.ClientTsunami(
			id = 7,
			dimension = "minecraft:overworld",
			cx = 0.0,
			seaLevel = 62.0,
			cz = 0.0,
			peakHeight = 14.0f,
			speedBlocksPerSec = 18.0f,
			startRadius = 20.0f,
			travelDist = 300.0f,
			thickness = 24.0f,
			seed = 1.0f,
			sectorScales = FloatArray(16) { 1.0f },
			sectorStartR = FloatArray(16) { 20.0f },
			bornNanos = now,
		)
		val liveScales = FloatArray(16) { 0.75f }
		ClientBlastManager.applyTsunamiSync(wave, 140.0f, liveScales, finished = false, now = now + 50_000_000L)
		assertEquals(140.0f, wave.crestRadius, 1e-4f)
		assertEquals(140.0f, wave.shownCrest, 1e-4f)
		assertEquals(18.0f, wave.measuredSpeed, 1e-4f)
		assertEquals(0.75f, wave.sectorScales[0], 1e-4f)
	}
}
