package dev.realistictnt

import dev.realistictnt.core.BlastPerfProfiler
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.entity.item.FallingBlockEntity
import java.util.Locale

/**
 * Lag watchdog: no command needed. It times the gap between overworld ticks, and when a 10 s window had
 * slow ticks it writes one line to latest.log with the mod's own time per system and the world counts that
 * usually explain the rest (fires ticking, falling blocks, entities). Costs one nanoTime per tick otherwise.
 */
object PerfWatch {
	private const val WINDOW_TICKS = 200L
	private const val SLOW_TICK_MS = 75.0

	@JvmField var fireTicks: Long = 0L
	private var lastNs = 0L
	private var worstMs = 0.0
	private var slowTicks = 0
	private var sumMs = 0.0
	private var samples = 0

	fun onOverworldTick(level: ServerLevel) {
		val now = System.nanoTime()
		if (lastNs != 0L) {
			val ms = (now - lastNs) / 1.0e6
			if (ms < 10_000.0) {
				sumMs += ms
				samples++
				if (ms > worstMs) worstMs = ms
				if (ms > SLOW_TICK_MS) slowTicks++
			}
		}
		lastNs = now
		if (level.gameTime % WINDOW_TICKS != 0L) return
		if (slowTicks > 0) report(level)
		worstMs = 0.0
		slowTicks = 0
		sumMs = 0.0
		samples = 0
		fireTicks = 0L
		BlastPerfProfiler.resetWindow()
	}

	private fun report(level: ServerLevel) {
		val snap = BlastPerfProfiler.snapshot()
		val ticks = snap.ticks.coerceAtLeast(1L).toDouble()
		val perTick = snap.cumulativeMs.entries
			.filter { it.key != BlastPerfProfiler.Stage.TOTAL_MOD_TICK.key && it.value / ticks >= 0.05 }
			.sortedByDescending { it.value }
			.joinToString(" ") { "${it.key}=${fmt(it.value / ticks)}" }
		var entities = 0
		var falling = 0
		for (e in level.allEntities) {
			entities++
			if (e is FallingBlockEntity) falling++
		}
		RealisticTnt.LOGGER.warn(
			"[realistic_tnt] lag: {} slow ticks in {} (worst {} ms, avg {} ms). Mod ms/tick: total={} {}. Worst mod tick {} ms: {}. World: blasts={} fireTicks/s={} entities={} fallingBlocks={} players={}",
			slowTicks, samples, fmt(worstMs), fmt(sumMs / samples.coerceAtLeast(1)),
			fmt(snap.cumulativeMs(BlastPerfProfiler.Stage.TOTAL_MOD_TICK.key) / ticks), perTick.ifEmpty { "-" },
			fmt(snap.worstModTickMs), snap.formatWorstBreakdown().ifEmpty { "-" },
			BlastEngine.blasts.size, fireTicks * 20L / WINDOW_TICKS, entities, falling, level.players().size,
		)
	}

	private fun fmt(v: Double): String = String.format(Locale.ROOT, "%.1f", v)
}
