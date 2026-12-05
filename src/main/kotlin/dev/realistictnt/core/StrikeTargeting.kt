package dev.realistictnt.core

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.sqrt

/** Pure checks and geometry for a strike called from the Tactical Notebook map. */
object StrikeTargeting {
	/** Vanilla's hard world limit on X and Z. */
	const val MAX_COORD: Double = 30_000_000.0

	/** True when (x, z) is a usable map target: finite and inside the vanilla world limit. */
	fun coordsValid(x: Double, z: Double): Boolean =
		x.isFinite() && z.isFinite() && abs(x) <= MAX_COORD && abs(z) <= MAX_COORD

	/**
	 * Chunks the segment from (fromX, fromZ) to (toX, toZ) passes over, each widened by [pad] chunks on
	 * every side, without duplicates, in order from the start. Used to ticket the aircraft and bomb path.
	 */
	fun chunkPath(fromX: Double, fromZ: Double, toX: Double, toZ: Double, pad: Int = 1): List<Int2> {
		val out = LinkedHashSet<Int2>()
		val dx = toX - fromX
		val dz = toZ - fromZ
		// Sampling every 4 blocks never skips a whole 16-block chunk; a corner it clips is covered by pad.
		val steps = ceil(sqrt(dx * dx + dz * dz) / 4.0).toInt().coerceAtLeast(1)
		for (i in 0..steps) {
			val t = i.toDouble() / steps
			val cx = floor(fromX + dx * t).toInt() shr 4
			val cz = floor(fromZ + dz * t).toInt() shr 4
			for (ox in -pad..pad) {
				for (oz in -pad..pad) {
					out.add(Int2(cx + ox, cz + oz))
				}
			}
		}
		return out.toList()
	}
}
