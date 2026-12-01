package dev.realistictnt.core

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

class FacadeMathTest {
	@Test
	fun `stone brick facade scars before it collapses and stays intact outside shock radius`() {
		val material = FacadeMath.material("stone_bricks")
		assertEquals(FacadeMath.Material.MASONRY_CRACKABLE, material)
		assertEquals(FacadeMath.Damage.REMOVE, FacadeMath.damage(material, 20.0, 100.0, 0.0))
		assertEquals(FacadeMath.Damage.CRACK, FacadeMath.damage(material, 50.0, 100.0, 0.0))
		assertEquals(FacadeMath.Damage.NONE, FacadeMath.damage(material, 101.0, 100.0, 0.0))
		assertEquals(FacadeMath.Damage.NONE, FacadeMath.damage(material, 50.0, 0.0, 0.0))
	}

	@Test
	fun `fragile brick and wooden facade fixtures break while unrelated materials are ignored`() {
		assertEquals(FacadeMath.Material.MASONRY_FRAGILE, FacadeMath.material("bricks"))
		assertEquals(FacadeMath.Damage.REMOVE, FacadeMath.damage(FacadeMath.material("bricks"), 70.0, 100.0, 0.0))
		assertEquals(FacadeMath.Material.WOOD_FIXTURE, FacadeMath.material("oak_fence"))
		assertEquals(FacadeMath.Damage.REMOVE, FacadeMath.damage(FacadeMath.material("oak_fence"), 40.0, 100.0, 0.0))
		assertEquals(FacadeMath.Material.WOOD_FIXTURE, FacadeMath.material("oak_fence_gate"))
		assertEquals(FacadeMath.Material.OTHER, FacadeMath.material("iron_door"))
		assertEquals(FacadeMath.Material.MASONRY_FRAGILE, FacadeMath.material("nether_brick_fence"))
		assertEquals(FacadeMath.Damage.NONE, FacadeMath.damage(FacadeMath.material("obsidian"), 1.0, 100.0, 0.0))
	}

	@Test
	fun `outer front damage remains deterministic and probabilistic`() {
		val material = FacadeMath.material("stone_bricks")
		assertEquals(FacadeMath.Damage.NONE, FacadeMath.damage(material, 90.0, 100.0, 0.99))
		assertEquals(FacadeMath.Damage.CRACK, FacadeMath.damage(material, 90.0, 100.0, 0.0))
	}

	@Test
	fun `paired wooden door halves are both removed with each half water state preserved`() {
		for (selected in listOf("lower", "upper")) {
			val mate = if (selected == "lower") "upper" else "lower"
			val states = mutableMapOf(
				"lower" to "lower-waterlogged",
				"upper" to "upper-dry",
			)
			val writes = mutableListOf<String>()
			val edits = FacadeMath.writePair(
				FacadeMath.Edit(selected, states.getValue(selected)),
				FacadeMath.Edit(mate, states.getValue(mate)),
				{ if (it.endsWith("waterlogged")) "water" else "air" },
				{ pos, replacement -> writes.add(pos); states[pos] = replacement; true },
				{ pos, replacement -> states[pos] == replacement },
			)
			assertEquals(2, edits)
			assertEquals(listOf(mate, selected), writes)
			assertEquals("water", states["lower"])
			assertEquals("air", states["upper"])
		}
	}

	@Test
	fun `failed second door write restores its mate instead of leaving an orphan`() {
		val lower = "lower-dry"
		val upper = "upper-dry"
		val states = mutableMapOf<String, Any>("lower" to lower, "upper" to upper)
		var failLowerRemoval = true
		val edits = FacadeMath.writePair(
			FacadeMath.Edit("lower", lower),
			FacadeMath.Edit("upper", upper),
			{ "air" },
			{ pos, replacement ->
				if (pos == "lower" && replacement == "air" && failLowerRemoval) {
					failLowerRemoval = false
					false
				} else {
					states[pos] = replacement
					true
				}
			},
			{ pos, replacement -> states[pos] == replacement },
		)
		assertEquals(null, edits)
		assertEquals(lower, states["lower"])
		assertEquals(upper, states["upper"])
	}

	@Test
	fun `door half already removed by neighbor updates still counts as a complete pair`() {
		val states = mutableMapOf("lower" to "lower-dry", "upper" to "upper-dry")
		val edits = FacadeMath.writePair(
			FacadeMath.Edit("lower", states.getValue("lower")),
			FacadeMath.Edit("upper", states.getValue("upper")),
			{ "air" },
			{ pos, replacement ->
				if (states[pos] == replacement) false
				else {
					states[pos] = replacement
					if (pos == "upper") states["lower"] = "air"
					true
				}
			},
			{ pos, replacement -> states[pos] == replacement },
		)
		assertEquals(2, edits)
		assertEquals("air", states["lower"])
		assertEquals("air", states["upper"])
	}

	@Test
	fun `door pair waits intact when only one sweep slot remains`() {
		assertEquals(true, FacadeMath.fitsSweepBudget(5998, 2, 6000))
		assertEquals(false, FacadeMath.fitsSweepBudget(5999, 2, 6000))
		assertEquals(true, FacadeMath.fitsSweepBudget(5999, 1, 6000))
	}
}
