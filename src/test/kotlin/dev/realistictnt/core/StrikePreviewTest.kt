package dev.realistictnt.core

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StrikePreviewTest {
	private val tuning = BlastConfig.DEFAULTS

	@Test
	fun everyOrdnanceGetsSortedRings() {
		for (entry in OrdnanceRegistry.ALL) {
			val p = StrikePreview.of(entry, OrdnanceSpec.effectiveYield(entry, 1.0f), tuning)
			assertTrue(p.rings.isNotEmpty(), "${entry.id} has no rings")
			assertEquals(p.rings.sortedBy { it.radius }, p.rings)
			assertTrue(p.dangerRadius > 0.0, "${entry.id} danger radius")
		}
	}

	@Test
	fun ringsMatchTheBlastFormulas() {
		val entry = OrdnanceRegistry.MOAB
		val y = OrdnanceSpec.effectiveYield(entry, 1.0f)
		val p = StrikePreview.of(entry, y, tuning)
		val blast = p.rings.first { it.zone == StrikePreview.Zone.BLAST }.radius
		assertEquals(BlastMath.destructionShockRange(y, BlastMath.visualSize(y, tuning), entry.shockProfile, tuning), blast, 1e-9)
	}

	@Test
	fun morePowerNeverShrinksTheRings() {
		for (entry in OrdnanceRegistry.ALL) {
			val lo = StrikePreview.of(entry, OrdnanceSpec.effectiveYield(entry, entry.minPowerMult), tuning)
			val hi = StrikePreview.of(entry, OrdnanceSpec.effectiveYield(entry, entry.maxPowerMult), tuning)
			assertTrue(hi.dangerRadius >= lo.dangerRadius, entry.id)
		}
	}

	@Test
	fun onlyNuclearDevicesLeaveAPlume() {
		for (entry in OrdnanceRegistry.ALL) {
			val p = StrikePreview.of(entry, OrdnanceSpec.effectiveYield(entry, 1.0f), tuning)
			assertEquals(entry.shockProfile === OrdnanceSpec.MOAB_SHOCK, p.plumeLength > 0.0, entry.id)
		}
		val off = StrikePreview.of(OrdnanceRegistry.MOAB, 1.0e7f, tuning.copy(fallout = false))
		assertEquals(0.0, off.plumeLength)
	}

	@Test
	fun zoneLookupPicksTheInnermostRing() {
		val p = StrikePreview.of(OrdnanceRegistry.MOAB, OrdnanceSpec.effectiveYield(OrdnanceRegistry.MOAB, 1.0f), tuning)
		assertEquals(p.rings.first().zone, StrikePreview.zoneAt(p, 0.0))
		assertNull(StrikePreview.zoneAt(p, p.rings.last().radius + 1.0))
	}

	@Test
	fun plumeFollowsTheWind() {
		val p = StrikePreview.of(OrdnanceRegistry.MOAB, 1.0e9f, tuning)
		// Wind towards the east (+X): downwind is under the plume, upwind is not.
		assertTrue(StrikePreview.underPlume(p, 0.0, 0.0, 90.0, p.plumeLength * 0.8, 0.0))
		assertFalse(StrikePreview.underPlume(p, 0.0, 0.0, 90.0, -p.plumeLength * 0.8, 0.0))
		assertFalse(StrikePreview.underPlume(p, 0.0, 0.0, 90.0, 0.0, p.plumeLength * 0.8))
		val (wx, wz) = StrikePreview.windVector(0.0)
		assertTrue(abs(wx) < 1e-9 && abs(wz + 1.0) < 1e-9, "north is -Z")
	}
}
