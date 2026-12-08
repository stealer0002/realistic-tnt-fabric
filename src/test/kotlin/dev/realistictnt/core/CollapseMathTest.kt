package dev.realistictnt.core

import dev.realistictnt.core.CollapseMath.Kind
import dev.realistictnt.core.CollapseMath.Verdict
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CollapseMathTest {
	/** Tiny voxel world: ground (anchor) at y <= 0, built blocks where listed, air elsewhere. */
	private class World {
		val built = HashSet<Long>()
		fun put(x: Int, y: Int, z: Int) { built.add(CollapseMath.pack(x, y, z)) }
		fun remove(x: Int, y: Int, z: Int) { built.remove(CollapseMath.pack(x, y, z)) }
		fun kind(x: Int, y: Int, z: Int): Kind? = when {
			y <= 0 -> Kind.ANCHOR
			CollapseMath.pack(x, y, z) in built -> Kind.STRUCTURE
			else -> Kind.EMPTY
		}
		fun check(x: Int, y: Int, z: Int, span: Int) = CollapseMath.search(x, y, z, span, ::kind)
	}

	@Test
	fun `pack round trips negative coordinates`() {
		for ((x, y, z) in listOf(Triple(0, 0, 0), Triple(-1, -64, -1), Triple(29_999_999, 319, -29_999_999), Triple(-12345, 2000, 54321))) {
			val p = CollapseMath.pack(x, y, z)
			assertEquals(x, CollapseMath.unpackX(p))
			assertEquals(y, CollapseMath.unpackY(p))
			assertEquals(z, CollapseMath.unpackZ(p))
		}
	}

	@Test
	fun `a pillar on the ground stands however tall`() {
		val w = World()
		for (y in 1..40) w.put(0, y, 0)
		assertEquals(Verdict.SUPPORTED, w.check(0, 40, 0, CollapseMath.SPAN_FRAGILE).verdict)
	}

	@Test
	fun `a floor spans its material reach from the wall and no further`() {
		val w = World()
		for (y in 1..4) w.put(0, y, 0)
		for (x in 1..8) w.put(x, 4, 0)
		assertEquals(Verdict.SUPPORTED, w.check(5, 4, 0, CollapseMath.SPAN_WOOD).verdict)
		assertEquals(Verdict.FALLS, w.check(6, 4, 0, CollapseMath.SPAN_WOOD).verdict)
		assertEquals(Verdict.SUPPORTED, w.check(6, 4, 0, CollapseMath.SPAN_MASONRY).verdict)
	}

	@Test
	fun `a roof whose walls were blown out comes down whole`() {
		val w = World()
		for (x in 0..4) for (z in 0..4) w.put(x, 5, z)
		for (y in 1..4) { w.put(0, y, 0); w.put(4, y, 4) }
		assertEquals(Verdict.SUPPORTED, w.check(2, 5, 2, CollapseMath.SPAN_WOOD).verdict)
		for (y in 1..4) { w.remove(0, y, 0); w.remove(4, y, 4) }
		val r = w.check(2, 5, 2, CollapseMath.SPAN_WOOD)
		assertEquals(Verdict.ISLAND, r.verdict)
		assertEquals(25, r.island.size)
	}

	@Test
	fun `a block hanging under a supported beam holds within its span`() {
		val w = World()
		for (y in 1..6) w.put(0, y, 0)
		w.put(1, 6, 0)
		w.put(1, 5, 0)
		assertEquals(Verdict.SUPPORTED, w.check(1, 5, 0, CollapseMath.SPAN_FRAGILE).verdict)
	}

	@Test
	fun `unreadable neighbours and huge structures count as support`() {
		val unknown = CollapseMath.search(0, 5, 0, 3, { _, _, _ -> null })
		assertEquals(Verdict.SUPPORTED, unknown.verdict)
		val slab = World()
		for (x in -30..30) for (z in -30..30) slab.put(x, 10, z)
		assertEquals(Verdict.SUPPORTED, CollapseMath.search(0, 10, 0, 100, slab::kind, maxNodes = 200).verdict)
	}

	@Test
	fun `natural ground and built blocks are told apart`() {
		assertTrue(CollapseMath.isNaturalGround("stone"))
		assertTrue(CollapseMath.isNaturalGround("deepslate_diamond_ore"))
		assertTrue(CollapseMath.isNaturalGround("orange_terracotta"))
		assertTrue(!CollapseMath.isNaturalGround("orange_glazed_terracotta"))
		assertTrue(!CollapseMath.isNaturalGround("stone_bricks"))
		assertTrue(!CollapseMath.isNaturalGround("oak_planks"))
		assertTrue(CollapseMath.isTreeTrunk("oak_log"))
		assertTrue(!CollapseMath.isTreeTrunk("stripped_oak_log"))
	}

	@Test
	fun `break chance ramps around the threshold`() {
		assertEquals(0.0, CollapseMath.breakChance(0.8, 1.0))
		assertEquals(1.0, CollapseMath.breakChance(1.3, 1.0))
		val mid = CollapseMath.breakChance(1.05, 1.0)
		assertTrue(mid > 0.0 && mid < 1.0)
	}
}
