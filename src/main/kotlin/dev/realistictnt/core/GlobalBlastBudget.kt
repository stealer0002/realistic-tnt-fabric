package dev.realistictnt.core

import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min

/**
 * Pure-Kotlin global per-tick budget & round-robin scheduler shared across all active blasts and
 * passes so N simultaneous explosions (e.g. 90 Stukas) share one bounded ms budget instead of
 * multiplying per-blast budgets.
 */
object GlobalBlastBudget {
	const val DEFAULT_RING_COLUMNS_PER_TICK: Double = 1200.0
	const val DEFAULT_LIFT_COLUMNS_PER_TICK: Double = 700.0
	const val DEFAULT_FIRE_COLUMNS_PER_TICK: Double = 400.0
	const val DEFAULT_SLUMP_TRIES_PER_TICK: Int = 6
	const val DEFAULT_EJECTA_PER_TICK: Int = 5
	const val DEFAULT_GLASS_SECTIONS_PER_TICK: Int = 48
	const val DEFAULT_IMPACTS_PER_TICK: Int = 2
	const val DEFAULT_DEFERRED_CHUNKS_PER_TICK: Int = 2
	const val DEFAULT_DEFERRED_SCAN_CHUNKS_PER_TICK: Int = 12
	const val DEFAULT_RELIGHT_CHUNKS_PER_TICK: Int = 1

	class TickBudget(
		val deadlineNs: Long,
		var ringColumnsRemaining: Double = DEFAULT_RING_COLUMNS_PER_TICK,
		var liftColumnsRemaining: Double = DEFAULT_LIFT_COLUMNS_PER_TICK,
		var fireColumnsRemaining: Double = DEFAULT_FIRE_COLUMNS_PER_TICK,
		var slumpTriesRemaining: Int = DEFAULT_SLUMP_TRIES_PER_TICK,
		var ejectaRemaining: Int = DEFAULT_EJECTA_PER_TICK,
		var glassSectionsRemaining: Int = DEFAULT_GLASS_SECTIONS_PER_TICK,
		var impactsRemaining: Int = DEFAULT_IMPACTS_PER_TICK,
	) {
		fun hasTime(nowNs: Long = System.nanoTime()): Boolean = nowNs < deadlineNs

		fun consumeRingColumns(from: Double, to: Double) {
			if (to <= from) return
			val area = PI * (to * to - from * from)
			ringColumnsRemaining = max(0.0, ringColumnsRemaining - area)
		}

		fun consumeLiftColumns(from: Double, to: Double) {
			if (to <= from) return
			val area = PI * (to * to - from * from)
			liftColumnsRemaining = max(0.0, liftColumnsRemaining - area)
		}

		fun consumeFireColumns(from: Double, to: Double) {
			if (to <= from) return
			val area = PI * (to * to - from * from)
			fireColumnsRemaining = max(0.0, fireColumnsRemaining - area)
		}
	}

	private val roundRobinCursors = HashMap<String, Int>()

	fun deadlineNs(tickStartNs: Long, tuning: Tuning = BlastConfig.get()): Long {
		val ms = tuning.tickBudgetMs.coerceIn(BlastConstants.MIN_TICK_BUDGET_MS, BlastConstants.MAX_TICK_BUDGET_MS)
		return tickStartNs + ms.toLong() * 1_000_000L
	}

	/**
	 * Share of the blast budget to use when the server's average tick takes [serverTickMs]: all of it up to
	 * [BUSY_TICK_MS], then shrinking in proportion, down to [MIN_LOAD_SCALE]. Feeds back on itself: a smaller
	 * slice lowers the average tick, which hands the slice back.
	 */
	fun loadScale(serverTickMs: Double): Double =
		if (!serverTickMs.isFinite() || serverTickMs <= BUSY_TICK_MS) 1.0
		else (BUSY_TICK_MS / serverTickMs).coerceAtLeast(MIN_LOAD_SCALE)

	const val BUSY_TICK_MS: Double = 40.0
	const val MIN_LOAD_SCALE: Double = 0.2

	fun beginTick(deadlineNs: Long): TickBudget = TickBudget(deadlineNs = deadlineNs)

	fun carveColumnsCap(radius: Double, remainingCols: Double, workScale: Double): Double {
		if (remainingCols <= 0.0) return 0.0
		val depthEst = max(16.0, radius * 0.75)
		// 2x since the tsunami/collapse stalls are gone; adaptWorkScale still cuts it on a slow tick.
		val depthScaled = (64_000.0 / depthEst).coerceIn(200.0, 1200.0)
		val scaled = depthScaled * workScale.coerceIn(BlastConstants.MIN_WORK_SCALE, 1.0)
		return min(remainingCols, scaled)
	}

	fun passColumnsCap(remainingCols: Double, workScale: Double): Double {
		if (remainingCols <= 0.0) return 0.0
		val scaled = DEFAULT_RING_COLUMNS_PER_TICK * workScale.coerceIn(BlastConstants.MIN_WORK_SCALE, 1.0)
		return min(remainingCols, max(160.0, scaled))
	}

	fun liftColumnsCap(remainingCols: Double, workScale: Double): Double {
		if (remainingCols <= 0.0) return 0.0
		val scaled = DEFAULT_LIFT_COLUMNS_PER_TICK * workScale.coerceIn(BlastConstants.MIN_WORK_SCALE, 1.0)
		return min(remainingCols, max(160.0, scaled))
	}

	fun fireColumnsCap(remainingCols: Double, workScale: Double): Double {
		if (remainingCols <= 0.0) return 0.0
		val scaled = DEFAULT_FIRE_COLUMNS_PER_TICK * workScale.coerceIn(BlastConstants.MIN_WORK_SCALE, 1.0)
		return min(remainingCols, max(80.0, scaled))
	}

	fun nextOffset(dimension: String, activeCount: Int): Int {
		if (activeCount <= 1) return 0
		val cur = roundRobinCursors[dimension] ?: 0
		return ((cur % activeCount) + activeCount) % activeCount
	}

	fun advanceOffset(dimension: String, stepsTaken: Int, activeCount: Int) {
		if (activeCount <= 1) {
			roundRobinCursors.remove(dimension)
			return
		}
		val cur = nextOffset(dimension, activeCount)
		val step = stepsTaken.coerceAtLeast(1)
		roundRobinCursors[dimension] = (cur + step) % activeCount
	}

	fun clearDimension(dimension: String) {
		roundRobinCursors.remove(dimension)
	}

	fun clear() {
		roundRobinCursors.clear()
	}
}
