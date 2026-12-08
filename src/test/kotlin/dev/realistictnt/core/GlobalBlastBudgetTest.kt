package dev.realistictnt.core

import org.junit.jupiter.api.Test
import kotlin.math.PI
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GlobalBlastBudgetTest {
	@Test
	fun deepCraterRespondsToAnOverBudgetTick() {
		val full = GlobalBlastBudget.carveColumnsCap(600.0, 1200.0, 1.0)
		val reduced = GlobalBlastBudget.carveColumnsCap(600.0, 1200.0, BlastConstants.MIN_WORK_SCALE)
		assertTrue(reduced > 0.0)
		assertEquals(full * BlastConstants.MIN_WORK_SCALE, reduced, 1e-9)
	}

	@Test
	fun roundRobinDistributesProgressFairlyAcrossManyBlasts() {
		GlobalBlastBudget.clear()
		val dim = "minecraft:overworld"
		val blastCount = 24
		val workCount = IntArray(blastCount)

		// With 1,200 ring columns/tick and 24 blasts, 24 ticks distribute 1 slice fairly to every blast.
		for (tick in 0 until 24) {
			val startNs = 1_000_000_000L
			val deadlineNs = GlobalBlastBudget.deadlineNs(startNs, Tuning(tickBudgetMs = 15))
			val budget = GlobalBlastBudget.beginTick(deadlineNs)
			val offset = GlobalBlastBudget.nextOffset(dim, blastCount)
			var processed = 0
			for (i in 0 until blastCount) {
				if (budget.ringColumnsRemaining <= 0.0) break
				val idx = (offset + i) % blastCount
				val cap = GlobalBlastBudget.passColumnsCap(budget.ringColumnsRemaining, 1.0)
				val from = 0.0
				val to = BlastMath.cappedRing(from, 50.0, cap.coerceAtMost(1200.0))
				budget.consumeRingColumns(from, to)
				workCount[idx]++
				processed++
			}
			GlobalBlastBudget.advanceOffset(dim, processed, blastCount)
		}

		// Every single one of the 24 blasts must have received fair progress.
		assertTrue(workCount.all { it >= 1 }, "Starved blast in ${workCount.toList()}")
		assertTrue(workCount.max() - workCount.min() <= 1, "Unfair distribution: ${workCount.toList()}")
	}

	@Test
	fun globalBudgetStrictlyCapsColumnsSlumpEjectaAndDeadline() {
		val budget = GlobalBlastBudget.beginTick(deadlineNs = 1_000L)
		assertFalse(budget.hasTime(nowNs = 1_000L))
		assertFalse(budget.hasTime(nowNs = 2_000L))
		assertTrue(budget.hasTime(nowNs = 999L))

		// Carve cap scales down for deep craters (64_000 / depthEst, max 1200) and never exceeds remainingCols
		val deepCap = GlobalBlastBudget.carveColumnsCap(radius = 250.0, remainingCols = 1200.0, workScale = 1.0)
		assertTrue(deepCap in 300.0..400.0, "deepCap=$deepCap")
		val shallowCap = GlobalBlastBudget.carveColumnsCap(radius = 16.0, remainingCols = 1200.0, workScale = 1.0)
		assertTrue(shallowCap <= 1200.0, "shallowCap=$shallowCap")
		assertEquals(2, GlobalBlastBudget.DEFAULT_IMPACTS_PER_TICK)
		val tinyRemain = GlobalBlastBudget.carveColumnsCap(radius = 27.0, remainingCols = 50.0, workScale = 1.0)
		assertEquals(50.0, tinyRemain, 1e-9)

		// Fire cap strictly bounds fire columns and consumes area
		val fireCap = GlobalBlastBudget.fireColumnsCap(remainingCols = 400.0, workScale = 1.0)
		assertEquals(GlobalBlastBudget.DEFAULT_FIRE_COLUMNS_PER_TICK, fireCap, 1e-9)

		// Consuming ring, lift & fire columns clamps at 0 and never goes negative
		budget.consumeRingColumns(0.0, 100.0)
		assertEquals(0.0, budget.ringColumnsRemaining, 1e-9)
		budget.consumeLiftColumns(0.0, 100.0)
		assertEquals(0.0, budget.liftColumnsRemaining, 1e-9)
		budget.consumeFireColumns(0.0, 100.0)
		assertEquals(0.0, budget.fireColumnsRemaining, 1e-9)

		// Column area consumed matches PI * (r2^2 - r1^2)
		val fresh = GlobalBlastBudget.beginTick(deadlineNs = Long.MAX_VALUE)
		fresh.consumeRingColumns(10.0, 20.0)
		assertEquals(
			GlobalBlastBudget.DEFAULT_RING_COLUMNS_PER_TICK - PI * (400.0 - 100.0),
			fresh.ringColumnsRemaining,
			1e-6,
		)
		fresh.consumeFireColumns(10.0, 15.0)
		assertEquals(
			GlobalBlastBudget.DEFAULT_FIRE_COLUMNS_PER_TICK - PI * (225.0 - 100.0),
			fresh.fireColumnsRemaining,
			1e-6,
		)
	}

	@Test
	fun tickBudgetMsConfigClampsAndSerializes() {
		val low = BlastConfig.parse("TICK_BUDGET_MS = 2")
		assertEquals(2, low.tickBudgetMs)
		val high = BlastConfig.parse("TICK_BUDGET_MS = 100")
		assertEquals(100, high.tickBudgetMs)
		val tooLow = BlastConfig.parse("TICK_BUDGET_MS = 1")
		assertEquals(BlastConstants.DEFAULT_TICK_BUDGET_MS, tooLow.tickBudgetMs)
		val tooHigh = BlastConfig.parse("TICK_BUDGET_MS = 101")
		assertEquals(BlastConstants.DEFAULT_TICK_BUDGET_MS, tooHigh.tickBudgetMs)

		val serialized = BlastConfig.defaultFileText()
		assertTrue(serialized.contains("TICK_BUDGET_MS = ${BlastConstants.DEFAULT_TICK_BUDGET_MS}"))
	}

	@Test
	fun loadScaleShrinksTheBlastSliceOnlyWhenTheServerIsBehind() {
		kotlin.test.assertEquals(1.0, GlobalBlastBudget.loadScale(30.0))
		kotlin.test.assertEquals(1.0, GlobalBlastBudget.loadScale(GlobalBlastBudget.BUSY_TICK_MS))
		kotlin.test.assertEquals(0.5, GlobalBlastBudget.loadScale(80.0), 1e-9)
		kotlin.test.assertEquals(GlobalBlastBudget.MIN_LOAD_SCALE, GlobalBlastBudget.loadScale(10_000.0))
		kotlin.test.assertEquals(1.0, GlobalBlastBudget.loadScale(Double.NaN))
	}
}
