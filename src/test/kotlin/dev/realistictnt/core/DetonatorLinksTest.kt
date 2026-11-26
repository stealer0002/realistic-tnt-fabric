package dev.realistictnt.core

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DetonatorLinksTest {
	@Test
	fun toggleLinksUnlinksAndSeparatesDimensions() {
		val links = DetonatorLinks()
		assertTrue(links.isEmpty())
		assertEquals(ToggleResult.Linked(1), links.toggle("minecraft:overworld", Int3(1, 64, 2)))
		assertEquals(ToggleResult.Linked(2), links.toggle("minecraft:the_nether", Int3(1, 64, 2)))
		assertTrue(links.contains("minecraft:overworld", Int3(1, 64, 2)))
		assertTrue(links.contains("minecraft:the_nether", Int3(1, 64, 2)))
		assertEquals(ToggleResult.Unlinked(1), links.toggle("minecraft:overworld", Int3(1, 64, 2)))
		assertFalse(links.contains("minecraft:overworld", Int3(1, 64, 2)))
		assertTrue(links.contains("minecraft:the_nether", Int3(1, 64, 2)))
		assertEquals(ToggleResult.Unlinked(0), links.toggle("minecraft:the_nether", Int3(1, 64, 2)))
		assertTrue(links.isEmpty())
	}

	@Test
	fun capEnforcesMaxLinksAndAllowsReaddAfterUnlink() {
		val links = DetonatorLinks()
		for (i in 0 until BlastConstants.MAX_LINKS) {
			assertEquals(ToggleResult.Linked(i + 1), links.toggle("minecraft:overworld", Int3(i, 64, 0)))
		}
		assertEquals(BlastConstants.MAX_LINKS, links.total())
		assertEquals(ToggleResult.Full(BlastConstants.MAX_LINKS), links.toggle("minecraft:overworld", Int3(999, 64, 0)))
		assertEquals(BlastConstants.MAX_LINKS, links.total())
		assertEquals(ToggleResult.Unlinked(BlastConstants.MAX_LINKS - 1), links.toggle("minecraft:overworld", Int3(0, 64, 0)))
		assertEquals(ToggleResult.Linked(BlastConstants.MAX_LINKS), links.toggle("minecraft:overworld", Int3(999, 64, 0)))
	}

	@Test
	fun rawMapRoundTripCapsOversizedAndIgnoresTrailingPartialTriple() {
		val links = DetonatorLinks()
		links.toggle("minecraft:overworld", Int3(10, 100, -20))
		links.toggle("minecraft:overworld", Int3(11, 100, -20))
		links.toggle("minecraft:the_end", Int3(0, 65, 0))

		val decoded = DetonatorLinks.fromRawMap(links.byDimension())
		assertEquals(links, decoded)
		assertEquals(0, DetonatorLinks.fromRawMap(null).total())

		val coords = IntArray((BlastConstants.MAX_LINKS + 10) * 3 + 2)
		for (i in 0 until BlastConstants.MAX_LINKS + 10) {
			coords[i * 3] = i
			coords[i * 3 + 1] = 64
			coords[i * 3 + 2] = 0
		}
		coords[coords.size - 2] = 999
		coords[coords.size - 1] = 999
		val clamped = DetonatorLinks.fromRawMap(mapOf("minecraft:overworld" to coords))
		assertEquals(BlastConstants.MAX_LINKS, clamped.total())
		assertNull(clamped.entries().firstOrNull { it.second == Int3(999, 999, 0) })
	}

	@Test
	fun fireSummaryFormatsLitAndSkippedCounts() {
		assertEquals("Detonator: lit 4 TNT (5 s fuse)", DetonatorLinks.fireSummary(4, 0, 0))
		assertEquals(
			"Detonator: lit 3 TNT (5 s fuse; 1 missing, 2 in unloaded chunks)",
			DetonatorLinks.fireSummary(3, 1, 2)
		)
		assertEquals("Detonator: no TNT lit (1 missing)", DetonatorLinks.fireSummary(0, 1, 0))
		assertEquals("Detonator: no TNT lit (2 in unloaded chunks)", DetonatorLinks.fireSummary(0, 0, 2))
		assertEquals("Detonator: no TNT linked", DetonatorLinks.fireSummary(0, 0, 0))
	}
}
