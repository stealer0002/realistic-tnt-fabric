package dev.realistictnt.core

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class BlastPerfProfilerTest {
	@Test
	fun recordsWorstTickBreakdownAndResetsWindow() {
		BlastPerfProfiler.resetWindow()

		// Tick 1: light tick (5 ms carve)
		BlastPerfProfiler.recordStageNs(BlastPerfProfiler.Stage.CARVE, 5_000_000L)
		BlastPerfProfiler.endLevelTick("minecraft:overworld", 6_000_000L)
		BlastPerfProfiler.recordServerTickMs(8.5)

		// Tick 2: heavy tick (40 ms detonate + 12 ms rim)
		BlastPerfProfiler.recordStageNs(BlastPerfProfiler.Stage.DETONATE, 40_000_000L, preEndLevel = true)
		BlastPerfProfiler.recordStageNs(BlastPerfProfiler.Stage.RIM, 12_000_000L)
		BlastPerfProfiler.endLevelTick("minecraft:overworld", 15_000_000L)
		BlastPerfProfiler.recordServerTickMs(60.0)

		val snap = BlastPerfProfiler.snapshot()
		assertEquals(2L, snap.ticks)
		assertEquals(2L, snap.serverTicks)
		assertEquals(55.0, snap.worstModTickMs, 1e-6)
		assertEquals(60.0, snap.worstServerTickMs, 1e-6)
		assertEquals(40.0, snap.worstTickMs("detonate"), 1e-6)
		assertEquals(12.0, snap.worstTickMs("rim"), 1e-6)
		assertEquals(5.0, snap.cumulativeMs("carve"), 1e-6)
		assertTrue(snap.formatWorstBreakdown().contains("detonate=40.00"))

		BlastPerfProfiler.resetWindow()
		val empty = BlastPerfProfiler.snapshot()
		assertEquals(0L, empty.ticks)
		assertEquals(0.0, empty.worstModTickMs, 1e-6)
		assertEquals(0.0, empty.worstServerTickMs, 1e-6)
	}
}
