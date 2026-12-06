package dev.realistictnt.core

import kotlin.math.abs

/**
 * Luftwaffe formation sizes for the Ju 87 strike (Kette, Staffel, Gruppe, Geschwader) and where each
 * aircraft flies in the en-route echelon. Pure math, no Minecraft types.
 */
object StrikeFormation {
	val SIZES: List<Int> = listOf(3, 9, 27, 90)
	const val DEFAULT_SIZE: Int = 3

	/** Neighbours in a Kette step back and to the side, so no two wings overlap. */
	const val STEP_SIDE: Double = 14.0
	const val STEP_BACK: Double = 10.0
	/** Ketten of one row sit this far apart sideways (centre, +, -), and rows this far back. */
	const val KETTE_SIDE: Double = 60.0
	const val ROW_BACK: Double = 36.0
	const val KETTEN_PER_ROW: Int = 3

	/** Offset of one aircraft from the lead aircraft's track: [back] blocks behind it, [side] to its left. */
	data class Slot(val back: Double, val side: Double)

	/** The nearest allowed formation size, so any wire or saved value ends up as one of [SIZES]. */
	fun sanitize(size: Int): Int = SIZES.minBy { abs(it - size) }

	/** The next size in [dir] (+1 or -1), wrapping around. */
	fun step(size: Int, dir: Int): Int = SIZES[(SIZES.indexOf(sanitize(size)) + dir).mod(SIZES.size)]

	fun slot(index: Int): Slot {
		val kette = index / 3
		val column = index % 3
		val c = kette % KETTEN_PER_ROW
		val lateral = if (c == 0) 0.0 else (if (c % 2 == 1) 1.0 else -1.0) * ((c + 1) / 2) * KETTE_SIDE
		return Slot(
			back = (kette / KETTEN_PER_ROW) * ROW_BACK + column * STEP_BACK,
			side = lateral + column * STEP_SIDE,
		)
	}
}
