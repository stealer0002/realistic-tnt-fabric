package dev.realistictnt.client

import dev.realistictnt.client.holo.HoloPanelRenderer
import org.joml.Matrix4f
import org.joml.Vector3f
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class NotebookProjectionTest {
	@Test
	fun hudPassPreservesAimAndLayerOrderAcrossFovs() {
		for (fov in listOf(55.0, 90.0, 110.0)) {
			val world = Matrix4f().perspective(Math.toRadians(fov).toFloat(), 16f / 9f, 0.05f, 512f)
			val original = Matrix4f(world)
			val hud = HoloPanelRenderer.notebookProjection(world)
			assertEquals(original, world)
			var previous = -1f
			for (z in listOf(-0.3f, -1.999f, -2f, -5f)) {
				val point = Vector3f(0.12f, -0.08f, z)
				val expected = world.transformProject(Vector3f(point))
				val actual = hud.transformProject(Vector3f(point))
				assertEquals(expected.x, actual.x, 0.00001f)
				assertEquals(expected.y, actual.y, 0.00001f)
				assertTrue(actual.z > previous && actual.z <= -0.75f)
				previous = actual.z
			}
		}
	}
}
