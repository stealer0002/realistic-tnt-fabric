package dev.realistictnt.core

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ShockShadowTest {
	private val groundY = 64

	/** Flat ground at y=64 with an optional ridge across the +x axis (x in [ridgeFrom, ridgeTo]). */
	private fun terrain(ridgeFrom: Int = Int.MAX_VALUE, ridgeTo: Int = Int.MAX_VALUE, ridgeTop: Int = groundY): (Int, Int) -> Int =
		{ x, _ -> if (x in ridgeFrom..ridgeTo) ridgeTop else groundY }

	private fun field(heights: (Int, Int) -> Int, cy: Double = groundY.toDouble(), maxR: Int = 200) =
		ShockShadowField(0.5, cy, 0.5, 8, maxR, heights)

	@Test
	fun `flat ground is fully exposed`() {
		val f = field(terrain())
		for (x in listOf(12, 40, 120, 190)) {
			assertEquals(1.0, f.factor(x, groundY, 0), 1e-9, "x=$x")
		}
	}

	@Test
	fun `a ridge shields the ground behind it and the shadow fades with distance`() {
		val f = field(terrain(ridgeFrom = 50, ridgeTo = 54, ridgeTop = groundY + 20))
		val inFront = f.factor(40, groundY, 0)
		val rightBehind = f.factor(57, groundY, 0)
		val further = f.factor(75, groundY, 0)
		val farAway = f.factor(140, groundY, 0)
		assertEquals(1.0, inFront, 1e-9)
		assertTrue(rightBehind < 0.25, "right behind the ridge: $rightBehind")
		assertTrue(further > rightBehind && further < 1.0, "further back: $further")
		assertEquals(1.0, farAway, 1e-9)
		// The other side of the blast has no ridge.
		assertEquals(1.0, f.factor(-57, groundY, 0), 1e-9)
	}

	@Test
	fun `the top of a ridge and the face toward the blast are exposed`() {
		val f = field(terrain(ridgeFrom = 50, ridgeTo = 54, ridgeTop = groundY + 20))
		assertEquals(1.0, f.factor(50, groundY + 10, 0), 1e-9, "front face")
		assertEquals(1.0, f.factor(54, groundY + 19, 0), 1e-9, "crest")
	}

	@Test
	fun `a tall block behind a low wall still feels the shock above the wall`() {
		val f = field(terrain(ridgeFrom = 60, ridgeTo = 60, ridgeTop = groundY + 6))
		assertTrue(f.factor(63, groundY, 0) < 1.0)
		assertEquals(1.0, f.factor(63, groundY + 5, 0), 1e-9)
	}

	@Test
	fun `one block terrain noise never casts a shadow`() {
		val noisy: (Int, Int) -> Int = { x, z -> groundY + ((x * 31 + z * 17) and 1) }
		val f = field(noisy)
		for (x in 12..150 step 7) for (z in -30..30 step 11) {
			assertEquals(1.0, f.factor(x, groundY, z), 1e-9, "x=$x z=$z")
		}
	}

	@Test
	fun `an airburst sees over a ridge that would hide a ground blast`() {
		val ridge = terrain(ridgeFrom = 50, ridgeTo = 54, ridgeTop = groundY + 12)
		val ground = field(ridge)
		val air = field(ridge, cy = groundY + 400.0)
		val atGround = ground.factor(62, groundY, 0)
		val atAir = air.factor(62, groundY, 0)
		assertTrue(atAir > atGround, "air=$atAir ground=$atGround")
		assertEquals(1.0, atAir, 1e-9)
	}

	@Test
	fun `answers do not depend on the order the rays are asked`() {
		val heights = terrain(ridgeFrom = 30, ridgeTo = 33, ridgeTop = groundY + 15)
		val a = field(heights)
		val b = field(heights)
		val far = b.factor(90, groundY, 0)
		val near = b.factor(40, groundY, 0)
		assertEquals(a.factor(40, groundY, 0), near, 1e-12)
		assertEquals(a.factor(90, groundY, 0), far, 1e-12)
	}

	@Test
	fun `unloaded columns cast no shadow and prewarm resumes after the deadline`() {
		val f = field({ _, _ -> ShockShadowField.UNKNOWN })
		assertEquals(1.0, f.factor(100, groundY, 0), 1e-9)
		val g = field(terrain(ridgeFrom = 50, ridgeTo = 54, ridgeTop = groundY + 20))
		var calls = 0L
		val done = g.prewarm(100, deadlineNs = 0L) { calls++ }
		assertTrue(!done)
		assertTrue(g.prewarm(100))
		for (bin in 0 until g.bins) assertTrue(g.marchedTo(bin) >= 100)
	}

	@Test
	fun `attenuation is bounded`() {
		assertEquals(1.0, ShockShadowField.attenuation(-5.0))
		assertEquals(1.0, ShockShadowField.attenuation(ShockShadowField.TOLERANCE))
		assertEquals(ShockShadowField.FLOOR, ShockShadowField.attenuation(1000.0))
		assertTrue(ShockShadowField.binsFor(10) == 256 && ShockShadowField.binsFor(100000) == 2048)
	}
}
