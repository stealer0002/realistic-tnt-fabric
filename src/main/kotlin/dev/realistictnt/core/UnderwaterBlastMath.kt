package dev.realistictnt.core

import kotlin.math.min

/** Small, deterministic rules for the visual-only underwater blast column. */
object UnderwaterBlastMath {
	const val MIN_WATER_DEPTH: Int = 8
	const val RISE_BLOCKS_PER_TICK: Double = 1.5
	const val BUBBLE_INTERVAL_TICKS: Int = 2
	const val MAX_RISE_TICKS: Int = 160

	fun isDeepEnough(waterDepth: Int): Boolean = waterDepth >= MIN_WATER_DEPTH

	fun riseY(startY: Double, surfaceY: Double, elapsedTicks: Int): Double =
		min(surfaceY, startY + elapsedTicks.coerceAtLeast(0) * RISE_BLOCKS_PER_TICK)

	fun emitsBubble(elapsedTicks: Int): Boolean =
		elapsedTicks > 0 && elapsedTicks % BUBBLE_INTERVAL_TICKS == 0
}
