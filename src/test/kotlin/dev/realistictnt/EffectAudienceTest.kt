package dev.realistictnt

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class EffectAudienceTest {
	private data class Viewer(val id: Int)

	@Test
	fun sendsOnceUntilLeavingThenReentering() {
		val audience = EffectAudience<Viewer>()
		val first = Viewer(1)
		val second = Viewer(2)
		assertTrue(audience.entering(first))
		assertFalse(audience.entering(first))
		audience.endTick()
		assertFalse(audience.entering(first))
		assertTrue(audience.entering(second))
		audience.endTick()
		assertFalse(audience.entering(second))
		audience.endTick()
		assertTrue(audience.entering(first))
		assertFalse(audience.entering(second))
		audience.endTick()
		audience.endTick()
		assertTrue(audience.entering(second))
	}

	@Test
	fun reconnectAndSeparateEffectsHaveIndependentSnapshots() {
		val a = EffectAudience<Viewer>()
		val b = EffectAudience<Viewer>()
		val player = Viewer(42)
		assertTrue(a.entering(player))
		a.endTick()
		assertTrue(b.entering(player))
		assertTrue(a.entering(Viewer(42)))
	}
}
