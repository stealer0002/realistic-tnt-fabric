package dev.realistictnt.core

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RateGateTest {
	@Test
	fun letsOneThroughPerInterval() {
		val gate = RateGate<String>(20)
		assertTrue(gate.tryPass("a", 100))
		assertFalse(gate.tryPass("a", 119))
		assertEquals(1, gate.waitLeft("a", 119))
		assertTrue(gate.tryPass("b", 119))
		assertTrue(gate.tryPass("a", 120))
		gate.forget("a")
		assertTrue(gate.tryPass("a", 121))
	}

	@Test
	fun clockRestartLetsThrough() {
		val gate = RateGate<String>(20)
		assertTrue(gate.tryPass("a", 72_000))
		// A new integrated server starts its tick count at 0 again.
		assertEquals(0, gate.waitLeft("a", 5))
		assertTrue(gate.tryPass("a", 5))
		assertFalse(gate.tryPass("a", 10))
	}
}
