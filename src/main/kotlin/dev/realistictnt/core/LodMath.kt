package dev.realistictnt.core

import kotlin.math.floor

/**
 * Coarse terrain tiles for the notebook map, Distant Horizons style: the server samples the world
 * generator every [step] blocks (no chunk is generated or loaded) and the client fills the parts of
 * the map the player never explored with them. A tile is [TILE] x [TILE] samples.
 */
object LodMath {
	const val TILE = 32

	/** Allowed sample spacings in blocks. The client picks one from the map zoom. */
	val STEPS = intArrayOf(8, 16, 32, 64, 128)

	/** Sample spacing for a map drawn at [blocksPerTexel]. */
	fun stepFor(blocksPerTexel: Int): Int = STEPS.firstOrNull { it >= blocksPerTexel } ?: STEPS.last()

	/** Blocks covered by one tile side. */
	fun span(step: Int): Int = step * TILE

	fun tileOf(block: Double, step: Int): Int = floor(block / span(step)).toInt()

	/** One key per (step, tile x, tile z); tile coords fit in 28 bits even at the world border with step 8. */
	fun key(step: Int, tx: Int, tz: Int): Long =
		(STEPS.indexOf(step).toLong() shl 60) or ((tx.toLong() and 0x3FFFFFFFL) shl 30) or (tz.toLong() and 0x3FFFFFFFL)

	/** Map brightness (0 low, 1 normal, 2 high) from the height step to the northern sample, like vanilla maps. */
	fun shade(height: Int, north: Int): Int = when {
		height > north -> 2
		height < north -> 0
		else -> 1
	}

	/** Water brightness from depth below sea level: deep water draws darker. */
	fun waterShade(depth: Int): Int = when {
		depth > 20 -> 0
		depth > 6 -> 1
		else -> 2
	}
}
