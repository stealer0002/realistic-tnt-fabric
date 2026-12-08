package dev.realistictnt.core

import java.util.Locale
import kotlin.math.max

/**
 * Lightweight, zero-allocation nanosecond per-stage server profiler for Realistic TNT.
 * Measures per-tick and cumulative costs across all mod stages without altering behavior.
 */
object BlastPerfProfiler {
	enum class Stage(val key: String) {
		DETONATE("detonate"),
		FUSES("fuses"),
		HOLDS("holds"),
		CARVE("carve"),
		EJECTA("ejecta"),
		SCORCH("scorch"),
		RIM("rim"),
		SLUMP("slump"),
		LIFT("lift"),
		FIRE("fire"),
		SHOCKWAVE("shockwave"),
		GLASS("glass"),
		IMPACTS("impacts"),
		TSUNAMI("tsunami"),
		RELIGHT("relight"),
		DEFERRED("deferred"),
		CINEMATIC("cinematic"),
		FALLING("falling"),
		TICKETS("tickets"),
		WINTER("winter"),
		FALLOUT("fallout"),
		FIRE_ENGINE("fireEngine"),
		TOTAL_MOD_TICK("totalModTick"),
	}

	class WindowSnapshot(
		@JvmField val ticks: Long,
		@JvmField val serverTicks: Long,
		@JvmField val worstModTickMs: Double,
		@JvmField val worstServerTickMs: Double,
		@JvmField val cumulativeMs: Map<String, Double>,
		@JvmField val maxStageMs: Map<String, Double>,
		@JvmField val worstTickBreakdown: Map<String, Double>,
	) {
		fun cumulativeMs(stage: String): Double = cumulativeMs[stage] ?: 0.0

		fun maxStageMs(stage: String): Double = maxStageMs[stage] ?: 0.0

		fun worstTickMs(stage: String): Double = worstTickBreakdown[stage] ?: 0.0

		fun formatWorstBreakdown(limit: Int = 8): String =
			worstTickBreakdown.entries
				.filter { it.key != Stage.TOTAL_MOD_TICK.key && it.value >= 0.01 }
				.sortedByDescending { it.value }
				.take(limit)
				.joinToString(" ") { "${it.key}=${String.format(Locale.ROOT, "%.2f", it.value)}" }

		fun formatCumulative(limit: Int = 10): String =
			cumulativeMs.entries
				.filter { it.key != Stage.TOTAL_MOD_TICK.key && it.value >= 0.01 }
				.sortedByDescending { it.value }
				.take(limit)
				.joinToString(" ") { "${it.key}=${String.format(Locale.ROOT, "%.2f", it.value)}" }
	}

	private val lock = Any()
	private val stages = Stage.entries
	private val stageCount = stages.size
	private val curTickNs = LongArray(stageCount)
	private val cumulativeNs = LongArray(stageCount)
	private val maxStageNs = LongArray(stageCount)
	private val worstTickNs = LongArray(stageCount)
	private var preEndLevelNs: Long = 0L
	private var curEndLevelNs: Long = 0L
	private var ticks: Long = 0L
	private var serverTicks: Long = 0L
	private var worstModTickNs: Long = 0L
	private var worstServerTickMs: Double = 0.0
	private var preTickDepth: Int = 0
	private var inEndLevelTick: Boolean = false

	@JvmStatic
	fun beginLevelTick() {
		synchronized(lock) {
			inEndLevelTick = true
		}
	}

	@JvmStatic
	fun beginAuto(): Long {
		synchronized(lock) {
			if (!inEndLevelTick) preTickDepth++
		}
		return System.nanoTime()
	}

	@JvmStatic
	fun endAuto(stage: Stage, startNs: Long) {
		val elapsed = System.nanoTime() - startNs
		synchronized(lock) {
			val topPre = !inEndLevelTick && preTickDepth <= 1
			if (!inEndLevelTick && preTickDepth > 0) preTickDepth--
			recordStageLocked(stage, elapsed, preEndLevel = topPre)
		}
	}

	@JvmStatic
	fun beginStage(): Long = System.nanoTime()

	@JvmStatic
	fun endStage(stage: Stage, startNs: Long) {
		recordStageNs(stage, System.nanoTime() - startNs, preEndLevel = false)
	}

	@JvmStatic
	fun beginPreTick(): Long {
		synchronized(lock) {
			preTickDepth++
		}
		return System.nanoTime()
	}

	@JvmStatic
	fun endPreTick(stage: Stage, startNs: Long) {
		val elapsed = System.nanoTime() - startNs
		synchronized(lock) {
			val topLevel = preTickDepth <= 1
			if (preTickDepth > 0) preTickDepth--
			recordStageLocked(stage, elapsed, preEndLevel = topLevel)
		}
	}

	@JvmStatic
	fun recordStageNs(stage: Stage, elapsedNs: Long, preEndLevel: Boolean = false) {
		if (elapsedNs <= 0L) return
		synchronized(lock) {
			recordStageLocked(stage, elapsedNs, preEndLevel)
		}
	}

	private fun recordStageLocked(stage: Stage, elapsedNs: Long, preEndLevel: Boolean) {
		if (elapsedNs <= 0L) return
		val idx = stage.ordinal
		curTickNs[idx] += elapsedNs
		if (preEndLevel) {
			preEndLevelNs += elapsedNs
		}
	}

	@JvmStatic
	fun endLevelTick(dimension: String, elapsedNs: Long) {
		synchronized(lock) {
			inEndLevelTick = false
			curEndLevelNs += max(0L, elapsedNs)
			if (dimension != "minecraft:overworld") return
			val totalNs = preEndLevelNs + curEndLevelNs
			val totalIdx = Stage.TOTAL_MOD_TICK.ordinal
			curTickNs[totalIdx] = totalNs
			ticks++
			for (i in 0 until stageCount) {
				val v = curTickNs[i]
				cumulativeNs[i] += v
				if (v > maxStageNs[i]) maxStageNs[i] = v
			}
			if (totalNs > worstModTickNs) {
				worstModTickNs = totalNs
				System.arraycopy(curTickNs, 0, worstTickNs, 0, stageCount)
			}
			curTickNs.fill(0L)
			preEndLevelNs = 0L
			curEndLevelNs = 0L
		}
	}

	@JvmStatic
	fun recordServerTickMs(tickMs: Double) {
		if (!tickMs.isFinite() || tickMs < 0.0) return
		synchronized(lock) {
			serverTicks++
			if (tickMs > worstServerTickMs) {
				worstServerTickMs = tickMs
			}
		}
	}

	@JvmStatic
	fun resetWindow() {
		synchronized(lock) {
			curTickNs.fill(0L)
			cumulativeNs.fill(0L)
			maxStageNs.fill(0L)
			worstTickNs.fill(0L)
			preEndLevelNs = 0L
			curEndLevelNs = 0L
			ticks = 0L
			serverTicks = 0L
			worstModTickNs = 0L
			worstServerTickMs = 0.0
			preTickDepth = 0
			inEndLevelTick = false
		}
	}

	@JvmStatic
	fun snapshot(): WindowSnapshot {
		synchronized(lock) {
			val cum = LinkedHashMap<String, Double>(stageCount)
			val maxMap = LinkedHashMap<String, Double>(stageCount)
			val worstMap = LinkedHashMap<String, Double>(stageCount)
			for (stage in stages) {
				val i = stage.ordinal
				cum[stage.key] = cumulativeNs[i] / 1_000_000.0
				maxMap[stage.key] = maxStageNs[i] / 1_000_000.0
				worstMap[stage.key] = worstTickNs[i] / 1_000_000.0
			}
			return WindowSnapshot(
				ticks = ticks,
				serverTicks = serverTicks,
				worstModTickMs = worstModTickNs / 1_000_000.0,
				worstServerTickMs = worstServerTickMs,
				cumulativeMs = cum,
				maxStageMs = maxMap,
				worstTickBreakdown = worstMap,
			)
		}
	}

	inline fun <T> measure(stage: Stage, preEndLevel: Boolean = false, block: () -> T): T {
		val t0 = if (preEndLevel) beginPreTick() else beginStage()
		return try {
			block()
		} finally {
			if (preEndLevel) endPreTick(stage, t0) else endStage(stage, t0)
		}
	}

	inline fun <T> measureAuto(stage: Stage, block: () -> T): T {
		val t0 = beginAuto()
		return try {
			block()
		} finally {
			endAuto(stage, t0)
		}
	}
}
