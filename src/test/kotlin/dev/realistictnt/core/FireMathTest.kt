package dev.realistictnt.core

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FireMathTest {
	@Test
	fun calmWindThrowsNoEmbers() {
		assertEquals(0.0, FireMath.spotChance(WindMath.MIN_SPEED))
		assertEquals(FireMath.SPOT_MAX_CHANCE, FireMath.spotChance(WindMath.MAX_SPEED), 1e-12)
		assertTrue(FireMath.spotChance(6.0) > FireMath.spotChance(4.0))
	}

	@Test
	fun embersFlyFartherInStrongerWind() {
		for (roll in listOf(0.0, 0.5, 0.999)) {
			val d = FireMath.spotDistance(WindMath.MAX_SPEED, roll)
			assertTrue(d in 2..FireMath.SPOT_MAX_DISTANCE)
		}
		assertEquals(2, FireMath.spotDistance(0.0, 0.999))
		assertEquals(FireMath.SPOT_MAX_DISTANCE, FireMath.spotDistance(WindMath.MAX_SPEED, 1.0))
	}

	@Test
	fun embersLandDownwind() {
		val east = Wind(1.0, 0.0, 8.0)
		val off = FireMath.downwind(east, 4, 0.0)
		assertEquals(4, off[0])
		assertEquals(0, off[1])
		for (j in listOf(-1.0, 1.0)) assertTrue(FireMath.downwind(east, 4, j)[0] > 0)
	}

	@Test
	fun heatDecaysAndBuildsFirestorms() {
		val map = FireHeatMap()
		for (i in 0 until 10) map.add(0, 0, 0L)
		assertFalse(map.isFirestorm(0, 0, 0L))
		for (dx in -1..1) for (dz in -1..1) repeat(10) { map.add(dx, dz, 0L) }
		assertTrue(map.isFirestorm(0, 0, 0L))
		assertEquals(listOf(0 to 0), map.firestorms(0L).map { it[0] to it[1] })
		assertFalse(map.isFirestorm(0, 0, 3_000L))
		map.prune(20_000L)
		assertEquals(0, map.size)
	}

	@Test
	fun negativeChunksKeepTheirOwnHeat() {
		val map = FireHeatMap()
		map.add(-1, -1, 0L, 5.0)
		assertEquals(5.0, map.heatAt(-1, -1, 0L), 1e-12)
		assertEquals(0.0, map.heatAt(-1, 0, 0L))
		assertEquals(0.0, map.heatAt(0, -1, 0L))
	}

	@Test
	fun inflowFadesToTheEdge() {
		assertTrue(FireMath.inflow(0.0, 40.0) > FireMath.inflow(20.0, 40.0))
		assertEquals(0.0, FireMath.inflow(40.0, 40.0))
	}
}
