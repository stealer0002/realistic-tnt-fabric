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
}
