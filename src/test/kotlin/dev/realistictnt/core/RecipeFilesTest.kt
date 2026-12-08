package dev.realistictnt.core

import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Test
import kotlin.test.assertTrue

/**
 * A recipe with a bad value fails the whole recipe registry and the world never loads
 * (stuck on "Preparing for world creation"). Checks the fields vanilla parses strictly.
 */
class RecipeFilesTest {
	private val dir = Path.of("src/main/resources/data/realistic_tnt/recipe")

	// RecipeCategory names for crafting_shaped / crafting_shapeless.
	private val craftingCategories = setOf("building", "redstone", "equipment", "misc")

	@Test
	fun craftingRecipesUseKnownCategories() {
		val files = Files.list(dir).use { s -> s.filter { it.toString().endsWith(".json") }.toList() }
		assertTrue(files.isNotEmpty(), "no recipes found in $dir")
		val bad = files.mapNotNull { f ->
			val text = Files.readString(f)
			val type = Regex("\"type\"\\s*:\\s*\"([^\"]+)\"").find(text)?.groupValues?.get(1)
			if (type != "minecraft:crafting_shaped" && type != "minecraft:crafting_shapeless") return@mapNotNull null
			val category = Regex("\"category\"\\s*:\\s*\"([^\"]+)\"").find(text)?.groupValues?.get(1) ?: return@mapNotNull null
			if (category in craftingCategories) null else "${f.fileName}: category \"$category\""
		}
		assertTrue(bad.isEmpty(), "invalid recipe categories: $bad")
	}
}
