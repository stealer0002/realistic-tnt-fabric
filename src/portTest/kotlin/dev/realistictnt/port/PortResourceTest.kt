package dev.realistictnt.port

import com.google.gson.JsonParser
import dev.realistictnt.core.BlastConstants
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Read the processed classpath, so Gradle packaging omissions fail the test. */
class PortResourceTest {
    private val assets = "/assets/realistic_tnt"
    private val data = "/data/realistic_tnt"
    private val tiers = BlastConstants.VALUED_TNT.map { it.first.substringAfter(':') }
    private val recipes = tiers + listOf("detonator", "bomb_assembly_table", "geiger_counter",
        "dosimeter", "potassium_iodide", "prussian_blue")

    private fun resource(path: String) = assertNotNull(javaClass.getResource(path), path)
    private fun json(path: String) = JsonParser.parseString(resource(path).readText()).asJsonObject

    @Test
    fun gpsOverridesUseClampedPredicatesAndAnimatedTextures() {
        val item = json("$assets/models/item/detonator.json")
        val overrides = item.getAsJsonArray("overrides").map { it.asJsonObject }
        val expected = listOf("idle", "nosignal", "gps_here") + (0..15).map { "gps_" + it.toString().padStart(2, '0') }
        assertEquals(18, overrides.size)
        for ((state, suffix) in expected.withIndex()) {
            val match = overrides.lastOrNull {
                it.getAsJsonObject("predicate")["realistic_tnt:detonator_gps"].asFloat <= state / 18f
            }
            val model = if (match == null) item else {
                val id = match["model"].asString.substringAfter(':')
                json("$assets/models/$id.json")
            }
            val texture = model.getAsJsonObject("textures")["layer0"].asString
            assertEquals("realistic_tnt:item/detonator_$suffix", texture)
            val png = "$assets/textures/" + texture.substringAfter(':') + ".png"
            resource(png)
            assertTrue(json("$png.mcmeta").getAsJsonObject("animation")["frametime"].asInt > 0)
        }
    }

    @Test
    fun craftingUnlocksMatchAnActualIngredientAndRecipe() {
        for (name in recipes) {
            val recipe = json("$data/recipe/$name.json")
            val id = "realistic_tnt:$name"
            assertEquals(id, recipe.getAsJsonObject("result")["id"].asString)
            val ingredients = if (recipe.has("ingredients")) recipe.getAsJsonArray("ingredients").toList()
                else recipe.getAsJsonObject("key").entrySet().map { it.value }
            assertTrue(ingredients.size in 1..9)
            val unlock = json("$data/advancement/recipes/$name.json")
            val criteria = unlock.getAsJsonObject("criteria")
            val item = criteria.getAsJsonObject("has_ingredient").getAsJsonObject("conditions")
                .getAsJsonArray("items")[0].asJsonObject["items"].asString
            assertTrue(ingredients.any { it.asJsonObject["item"].asString == item }, name)
            assertEquals(id, criteria.getAsJsonObject("has_the_recipe").getAsJsonObject("conditions")["recipe"].asString)
            assertEquals(id, unlock.getAsJsonObject("rewards").getAsJsonArray("recipes")[0].asString)
        }
    }

    @Test
    fun blockModelsLootAndToolTagsAreAvailable() {
        val charred = listOf("charred_log", "charred_planks")
        val axe = json("/data/minecraft/tags/block/mineable/axe.json")
        assertEquals(false, axe["replace"].asBoolean)
        assertTrue(axe.getAsJsonArray("values").map { it.asString }.containsAll(charred.map { "realistic_tnt:$it" }))
        for (name in tiers + charred + "bomb_assembly_table") {
            resource("$assets/blockstates/$name.json")
            resource("$data/loot_table/blocks/$name.json")
            assertNull(javaClass.getResource("$assets/items/$name.json"))
            val model = json("$assets/models/item/$name.json")["parent"].asString.substringAfter(':')
            for ((_, value) in json("$assets/models/$model.json").getAsJsonObject("textures").entrySet()) {
                resource("$assets/textures/" + value.asString.substringAfter(':') + ".png")
            }
        }
    }

    @Test
    fun soundParticleAndNotebookResourcesResolve() {
        for ((_, event) in json("$assets/sounds.json").entrySet()) {
            for (sound in event.asJsonObject.getAsJsonArray("sounds")) {
                val id = if (sound.isJsonPrimitive) sound.asString else sound.asJsonObject["name"].asString
                if (id.startsWith("realistic_tnt:")) resource("$assets/sounds/" + id.substringAfter(':') + ".ogg")
            }
        }
        for (name in listOf("black_rain", "fallout_ash", "sooty_snow", "contrail")) {
            for (sprite in json("$assets/particles/$name.json").getAsJsonArray("textures")) {
                resource("$assets/textures/particle/" + sprite.asString.substringAfter(':') + ".png")
            }
        }
        for (locale in listOf("en_us", "pt_br")) {
            val lang = json("$assets/lang/$locale.json")
            assertTrue(lang.has("key.realistic_tnt.tactical_menu"))
            assertTrue(lang.has("key.category.realistic_tnt.tactical"))
        }
    }
}
