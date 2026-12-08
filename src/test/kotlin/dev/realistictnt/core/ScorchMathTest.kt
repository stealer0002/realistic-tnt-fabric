package dev.realistictnt.core

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ScorchMathTest {
	@Test
	fun fireIsFullNearGroundZeroAndThinsToTheEdge() {
		val reach = 100.0
		assertEquals(BlastConstants.FIRE_CHANCE, ScorchMath.fireChance(0.0, reach), 1e-12)
		assertEquals(BlastConstants.FIRE_CHANCE, ScorchMath.fireChance(40.0, reach), 1e-12)
		assertEquals(BlastConstants.FIRE_CHANCE * ScorchMath.FIRE_EDGE_SHARE, ScorchMath.fireChance(100.0, reach), 1e-12)
		assertEquals(0.0, ScorchMath.fireChance(100.5, reach))
		var last = Double.MAX_VALUE
		for (r in 0..100) {
			val c = ScorchMath.fireChance(r.toDouble(), reach)
			assertTrue(c <= last + 1e-15, "fire chance must not grow with distance (r=$r)")
			last = c
		}
	}

	@Test
	fun magmaPoolsAtTheCentreOfTheCore() {
		val radius = 50.0
		assertEquals(ScorchMath.MAGMA_CENTER, ScorchMath.magmaChance(0.0, radius), 1e-12)
		assertTrue(ScorchMath.magmaChance(10.0, radius) < ScorchMath.magmaChance(2.0, radius))
		assertEquals(0.0, ScorchMath.magmaChance(radius * 0.3, radius))
		assertEquals(0.0, ScorchMath.magmaChance(radius, radius))
		assertEquals(0.0, ScorchMath.magmaChance(1.0, 0.0))
	}

	@Test
	fun bigFireDiscsLightAtMostMaxFires() {
		for (reach in listOf(100.0, 250.0, 512.0)) {
			var sum = 0.0
			for (r in 0 until reach.toInt()) sum += 2.0 * Math.PI * (r + 0.5) * ScorchMath.fireChance(r + 0.5, reach)
			assertTrue(sum <= ScorchMath.MAX_FIRES * 1.02, "reach $reach lights $sum")
		}
	}
}
