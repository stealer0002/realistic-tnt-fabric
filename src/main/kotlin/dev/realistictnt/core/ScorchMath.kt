package dev.realistictnt.core

/**
 * How dense the fires and the molten floor are across a blast. A flat chance draws an even carpet
 * of orange dots that reads as noise from afar; real thermal damage is densest near ground zero and
 * thins out toward the edge, so both chances fall off with distance.
 */
object ScorchMath {
	/** Fires stay at full density out to this fraction of their reach, then thin out. */
	const val FIRE_FULL_UNTIL = 0.45
	/** Share of the full fire chance left at the very edge of the reach. */
	const val FIRE_EDGE_SHARE = 0.2

	/** Magma chance at ground zero and at the edge of the molten core (0.3 of the crater radius). */
	const val MAGMA_CENTER = 0.3
	const val MAGMA_EDGE = 0.04
	const val MAGMA_CORE = 0.3

	/** Chance that a surface column at distance [r] catches fire, for a fire reach of [reach]. */
	fun fireChance(r: Double, reach: Double): Double {
		if (reach <= 0.0 || r > reach) return 0.0
		val t = ((r / reach - FIRE_FULL_UNTIL) / (1.0 - FIRE_FULL_UNTIL)).coerceIn(0.0, 1.0)
		val s = t * t * (3.0 - 2.0 * t)
		return BlastConstants.FIRE_CHANCE * (1.0 - (1.0 - FIRE_EDGE_SHARE) * s)
	}

	/** Chance that the crater floor at distance [r] turns to magma, for a crater of [radius]. */
	fun magmaChance(r: Double, radius: Double): Double {
		if (radius <= 0.0) return 0.0
		val t = r / (radius * MAGMA_CORE)
		if (t >= 1.0) return 0.0
		return MAGMA_CENTER + (MAGMA_EDGE - MAGMA_CENTER) * t
	}
}
