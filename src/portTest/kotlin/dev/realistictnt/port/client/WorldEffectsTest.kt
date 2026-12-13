package dev.realistictnt.port.client

import com.google.gson.JsonParser
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WorldEffectsTest {
    private val root = "/assets/realistic_tnt/shaders/core/world_effects"
    private fun resource(path: String) = requireNotNull(javaClass.getResource(path)) { path }.readText()

    @Test
    fun shaderResourcesAgreeWithTheProgram() {
        val spec = JsonParser.parseString(resource("$root.json")).asJsonObject
        for (key in listOf("vertex", "fragment")) {
            assertEquals("realistic_tnt:world_effects", spec[key].asString)
        }
        assertTrue(resource("$root.vsh").contains("in vec3 Position;"))
        val source = resource("$root.fsh")
        val declarations = Regex("""uniform (\w+) (\w+);""").findAll(source)
            .associate { it.groupValues[2] to it.groupValues[1] }
        val defined = mutableMapOf<String, String>()
        for (entry in spec.getAsJsonArray("uniforms")) {
            val u = entry.asJsonObject
            val count = u["count"].asInt
            assertEquals(count, u["values"].asJsonArray.size())
            defined[u["name"].asString] = when (u["type"].asString) {
                "matrix4x4" -> "mat4"
                "float" -> "vec$count"
                else -> error("Invalid uniform $entry")
            }
        }
        for (s in spec.getAsJsonArray("samplers")) defined[s.asJsonObject["name"].asString] = "sampler2D"
        assertEquals(declarations, defined)
        assertEquals("sampler2D", defined["Depth"])
        assertEquals("sampler2D", defined["Scene"])
    }

    @Test
    fun noLegacyWorldInjectionsOrRawProgram() {
        val mixins = resource("/realistic_tnt.port.client.mixins.json")
        for (name in listOf("GameRendererMixin", "OpaqueDepthMixin", "CloudWaveMixin", "IrisTransformPatcherMixin")) {
            assertFalse(name in mixins)
        }
        assertNull(javaClass.getResource("/assets/realistic_tnt/shaders/post/shockwave.fsh"))
    }
}
