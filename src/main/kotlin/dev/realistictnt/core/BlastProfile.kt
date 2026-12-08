package dev.realistictnt.core

/**
 * Blast physics profile distinguishing standard high-explosive / nuclear scaling from thermobaric
 * (fuel-air) blasts.
 */
enum class BlastProfile {
	STANDARD,
	THERMOBARIC,
}

/**
 * Calibration constants and pure helpers for [BlastProfile.THERMOBARIC].
 *
 * Physical rationale: a thermobaric munition disperses a fuel aerosol cloud before igniting it with
 * atmospheric oxygen rather than relying on an internal oxidizer. That produces:
 * - a larger, longer-burning fireball ([FIREBALL_SIZE_MULTIPLIER], [FIREBALL_DURATION_MULTIPLIER]),
 * - stronger sustained overpressure push ([PUSH_MULTIPLIER]) and secondary fires ([setsFire]) with a wider ignition
 *   reach ([FIRE_REACH_MULTIPLIER]); standard blasts only set fires through the thermal pulse of a big one (BlastMath.setsFire),
 * - a shallower crater ([CRATER_MULTIPLIER]) because energy couples into the air rather than excavating rock,
 * - a trailing inward suction phase ([SUCTION_PUSH_RATIO], [SUCTION_DURATION_TICKS]) as oxygen is consumed and
 *   combustion gases cool,
 * - amplified overpressure inside enclosed spaces ([ENCLOSED_DAMAGE_MULTIPLIER]) due to shock reflections.
 */
object ThermobaricProfile {
	const val PUSH_MULTIPLIER: Double = 1.4
	const val FIREBALL_SIZE_MULTIPLIER: Float = 1.5f
	const val FIREBALL_DURATION_MULTIPLIER: Float = 1.5f
	const val FIRE_REACH_MULTIPLIER: Double = 1.3
	const val CRATER_MULTIPLIER: Double = 0.6
	const val SUCTION_PUSH_RATIO: Double = 0.25
	const val SUCTION_DURATION_TICKS: Int = 20

	/** Ticks after an entity is hit before its inward pull starts, so the outward push is not cancelled. */
	const val SUCTION_START_DELAY_TICKS: Int = 8

	/** Minimum outward speed (blocks/tick) a falling block needs to count as launched by the blast. */
	const val SUCTION_MIN_OUTWARD_SPEED: Double = 0.05
	const val ENCLOSED_DAMAGE_MULTIPLIER: Float = 1.5f
	const val ENCLOSED_CHECK_RADIUS: Int = 6
	const val ENCLOSED_MIN_WALLS: Int = 3

	fun craterScale(profile: BlastProfile): Double =
		if (profile == BlastProfile.THERMOBARIC) CRATER_MULTIPLIER else 1.0

	fun pushScale(profile: BlastProfile): Double =
		if (profile == BlastProfile.THERMOBARIC) PUSH_MULTIPLIER else 1.0

	/** Whether a blast of [profile] leaves secondary fires. Only thermobaric blasts do (still subject to the FIRE config). */
	fun setsFire(profile: BlastProfile): Boolean = profile == BlastProfile.THERMOBARIC

	fun fireReachScale(profile: BlastProfile): Double =
		if (profile == BlastProfile.THERMOBARIC) FIRE_REACH_MULTIPLIER else 1.0

	/**
	 * Applies cover attenuation or thermobaric enclosed-space amplification to [rawDamage].
	 * Cover (`0.25x`) always takes precedence: an entity shielded behind solid cover does NOT receive
	 * the enclosed-space bonus.
	 */
	fun applyDamageModifiers(
		rawDamage: Float,
		covered: Boolean,
		enclosed: Boolean,
		profile: BlastProfile,
	): Float {
		if (covered) return rawDamage * 0.25f
		if (profile == BlastProfile.THERMOBARIC && enclosed) return rawDamage * ENCLOSED_DAMAGE_MULTIPLIER
		return rawDamage
	}

	fun suctionStrength(outwardPush: Double, profile: BlastProfile): Double {
		if (profile != BlastProfile.THERMOBARIC || !outwardPush.isFinite() || outwardPush <= 0.0) return 0.0
		return outwardPush * SUCTION_PUSH_RATIO
	}

	/** Total lifetime of a queued suction: the start delay followed by the active pull. */
	const val SUCTION_TOTAL_TICKS: Int = SUCTION_START_DELAY_TICKS + SUCTION_DURATION_TICKS

	/** Per-tick inward impulse for a queued suction of total [suction] strength spread over the active window. */
	fun suctionPerTick(suction: Double): Double =
		if (suction.isFinite() && suction > 0.0) suction / SUCTION_DURATION_TICKS.toDouble() else 0.0

	/**
	 * Inward impulse to apply this tick for a suction with [ticksLeft] of [SUCTION_TOTAL_TICKS] remaining.
	 * Zero while the start delay is still running (ticksLeft above [SUCTION_DURATION_TICKS]) and once expired.
	 */
	fun suctionImpulseAt(ticksLeft: Int, perTickImpulse: Double): Double =
		if (ticksLeft in 1..SUCTION_DURATION_TICKS) perTickImpulse else 0.0

	/**
	 * Whether a falling block should be pulled back: it must have been inside the thermobaric push
	 * ([outwardPush] > 0) and actually be moving away from the centre ([radialSpeed] along the outward direction).
	 */
	fun fallingBlockGetsSuction(outwardPush: Double, radialSpeed: Double, profile: BlastProfile): Boolean =
		profile == BlastProfile.THERMOBARIC &&
			outwardPush.isFinite() && outwardPush > 0.0 &&
			radialSpeed.isFinite() && radialSpeed > SUCTION_MIN_OUTWARD_SPEED

	/**
	 * Enclosed-space decision from the five probe rays (up, N, S, E, W) that each hit a solid block within
	 * [ENCLOSED_CHECK_RADIUS]: a ceiling is required plus at least [ENCLOSED_MIN_WALLS] walls.
	 */
	fun isEnclosed(ceiling: Boolean, north: Boolean, south: Boolean, east: Boolean, west: Boolean): Boolean {
		if (!ceiling) return false
		val walls = (if (north) 1 else 0) + (if (south) 1 else 0) + (if (east) 1 else 0) + (if (west) 1 else 0)
		return walls >= ENCLOSED_MIN_WALLS
	}
}
