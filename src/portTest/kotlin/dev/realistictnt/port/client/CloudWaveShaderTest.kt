package dev.realistictnt.port.client

import org.junit.jupiter.api.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class CloudWaveShaderTest {
	@Test
	fun vanillaCloudShaderOverrideDeclaresAllWaveUniforms() {
		val json = CloudWaveUniforms::class.java.getResourceAsStream("/assets/minecraft/shaders/core/rendertype_clouds.json")
			?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
		val vsh = CloudWaveUniforms::class.java.getResourceAsStream("/assets/minecraft/shaders/core/rendertype_clouds.vsh")
			?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
		assertNotNull(json, "rendertype_clouds.json must exist")
		assertNotNull(vsh, "rendertype_clouds.vsh must exist")

		for (name in listOf("CloudFrustumMat", "CloudLocalToCam", "Wave0Pos", "Wave0Meta", "Wave1Pos", "Wave1Meta", "Wave2Pos", "Wave2Meta")) {
			assertTrue(json.contains("\"$name\""), "Missing uniform $name in rendertype_clouds.json")
			assertTrue(vsh.contains(name), "Missing uniform $name in rendertype_clouds.vsh")
		}
		assertTrue(vsh.contains("wavePush("))
	}
}
