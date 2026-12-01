package dev.realistictnt.core

/** Pure rules for the facade stage of the existing shock-front block sweep. */
object FacadeMath {
	enum class Material { MASONRY_CRACKABLE, MASONRY_FRAGILE, WOOD_FIXTURE, OTHER }
	enum class Damage { NONE, CRACK, REMOVE }

	fun material(path: String): Material = when {
		path == "stone_bricks" || path == "deepslate_bricks" || path == "nether_bricks" ||
			path == "polished_blackstone_bricks" -> Material.MASONRY_CRACKABLE
		path == "bricks" || path == "mud_bricks" || path == "cobblestone" ||
			path == "mossy_cobblestone" || path == "cobbled_deepslate" || path == "nether_brick_fence" -> Material.MASONRY_FRAGILE
		woodPrefix(path) && (path.endsWith("_door") || path.endsWith("_fence") || path.endsWith("_fence_gate")) ->
			Material.WOOD_FIXTURE
		else -> Material.OTHER
	}

	private fun woodPrefix(path: String): Boolean = listOf(
		"oak_", "spruce_", "birch_", "jungle_", "acacia_", "dark_oak_", "mangrove_",
		"cherry_", "bamboo_", "crimson_", "warped_",
	).any(path::startsWith)

	/** Crackable brickwork scars in the outer front and is removed in the stronger inner front. */
	fun damage(material: Material, dist: Double, range: Double, roll: Double): Damage {
		if (range <= 0.0 || dist < 0.0 || dist > range || material == Material.OTHER) return Damage.NONE
		val normalized = dist / range
		val chance = when (material) {
			Material.MASONRY_CRACKABLE -> if (normalized <= 0.62) 1.0 else (1.0 - (normalized - 0.62) / 0.38) * 0.72
			Material.MASONRY_FRAGILE -> if (normalized <= 0.72) 1.0 else (1.0 - (normalized - 0.72) / 0.28) * 0.62
			Material.WOOD_FIXTURE -> if (normalized <= 0.55) 1.0 else (1.0 - (normalized - 0.55) / 0.45) * 0.58
			Material.OTHER -> 0.0
		}.coerceIn(0.0, 1.0)
		if (roll !in 0.0..1.0 || roll >= chance) return Damage.NONE
		return when (material) {
			Material.MASONRY_CRACKABLE -> if (normalized <= 0.34) Damage.REMOVE else Damage.CRACK
			Material.MASONRY_FRAGILE, Material.WOOD_FIXTURE -> Damage.REMOVE
			Material.OTHER -> Damage.NONE
		}
	}
}
