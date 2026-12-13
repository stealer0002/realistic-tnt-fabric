package dev.realistictnt.port.client

import org.joml.Matrix4f
import org.joml.Vector4f
import org.junit.jupiter.api.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ShockwaveRendererTest {
	@Test
	fun uboLayoutMatchesShockwaveUniformsBlock() {
		assertEquals(4, ShockwaveRenderer.UBO_MAT4S)
		assertEquals(39, ShockwaveRenderer.UBO_VEC4S)
		assertEquals(880, ShockwaveRenderer.UBO_SIZE)

		val buf = ByteBuffer.allocate(ShockwaveRenderer.UBO_SIZE).order(ByteOrder.nativeOrder())
		val id = Matrix4f().identity()
		repeat(ShockwaveRenderer.UBO_MAT4S) { ShockwaveRenderer.putMat4(buf, id) }
		repeat(ShockwaveRenderer.UBO_VEC4S) { i -> ShockwaveRenderer.putVec4(buf, i.toFloat(), 1f, 2f, 3f) }
		assertEquals(ShockwaveRenderer.UBO_SIZE, buf.position())
	}

	@Test
	fun shaderResourcesPresentAndAdaptedForStandardOpenGlDepth() {
		val vsh = ShockwaveRenderer::class.java.getResourceAsStream("/assets/realistic_tnt/shaders/post/shockwave.vsh")
			?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
		val fsh = ShockwaveRenderer::class.java.getResourceAsStream("/assets/realistic_tnt/shaders/post/shockwave.fsh")
			?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
		assertNotNull(vsh, "shockwave.vsh must be packaged in client assets")
		assertNotNull(fsh, "shockwave.fsh must be packaged in client assets")

		assertTrue(vsh.contains("#version 330 core"))
		assertTrue(vsh.contains("out vec2 texCoord;"))
		assertTrue(fsh.contains("#version 330 core"))
		assertTrue(fsh.contains("in vec2 texCoord;"))
		assertTrue(fsh.contains("layout(std140) uniform ShockwaveUniforms"))
		assertTrue(fsh.contains("uniform sampler2D InSampler;"))
		assertTrue(fsh.contains("uniform sampler2D DepthSampler;"))
		assertTrue(fsh.contains("uniform sampler2D OpaqueDepthSampler;"))
		assertTrue(fsh.contains("bool tnt_is_geometry(float d)"))
		assertTrue(fsh.contains("bool tnt_is_closer(float a, float b)"))
		assertFalse(fsh.contains("rawDepth > TNT_SKY_DEPTH"), "Reverse-Z-only sky test must not remain")
		assertFalse(fsh.contains("rawDepth > opaqueDepth + 0.000001"), "Reverse-Z-only translucent test must not remain")
	}

	@Test
	fun standardOpenGlProjectionReconstructsExactEyeAndViewDistance() {
		val near = 0.05f
		val far = 512.0f
		val proj = Matrix4f().setPerspective(Math.toRadians(70.0).toFloat(), 16f / 9f, near, far)
		val invProj = Matrix4f(proj).invert()

		// tnt_eye(): InvProjMat * vec4(0, 0, 1, 0) -> (0, 0, 0) in standard OpenGL perspective
		val e = Vector4f(0f, 0f, 1f, 0f).mul(invProj)
		assertTrue(abs(e.w) > 1e-6f)
		assertEquals(0f, e.x / e.w, 1e-5f)
		assertEquals(0f, e.y / e.w, 1e-5f)
		assertEquals(0f, e.z / e.w, 1e-5f)

		// Project a point 25 blocks directly ahead (0, 0, -25) to standard OpenGL depth [0, 1], then reconstruct
		val clip = Vector4f(0f, 0f, -25f, 1f).mul(proj)
		val zNdc = clip.z / clip.w
		val depth01 = zNdc * 0.5f + 0.5f
		assertTrue(depth01 in 0.0f..0.999999f, "Expected geometry depth < 0.999999, got $depth01")

		val reconstructed = Vector4f(0f, 0f, depth01 * 2f - 1f, 1f).mul(invProj)
		val dist = abs(reconstructed.z / reconstructed.w)
		assertEquals(25.0f, dist, 1e-3f)
	}
}
