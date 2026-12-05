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
 * - stronger sustained overpressure push ([PUSH_MULTIPLIER]) and wider ignition reach ([FIRE_REACH_MULTIPLIER]),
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
	const val ENCLOSED_DAMAGE_MULTIPLIER: Float = 1.5f
	const val ENCLOSED_CHECK_RADIUS: Int = 6
	const val ENCLOSED_MIN_WALLS: Int = 3

	fun craterScale(profile: BlastProfile): Double =
		if (profile == BlastProfile.THERMOBARIC) CRATER_MULTIPLIER else 1.0

	fun pushScale(profile: BlastProfile): Double =
		if (profile == BlastProfile.THERMOBARIC) PUSH_MULTIPLIER else 1.0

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
}
