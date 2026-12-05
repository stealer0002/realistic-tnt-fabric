package dev.realistictnt.core

import kotlin.math.max
import kotlin.math.sqrt

/**
 * Pure math for the MOAB delivery after it leaves the MC-130 ramp (no Minecraft types, unit-testable).
 *
 * Units: blocks, ticks. Vertical speeds are given as positive numbers for "downward".
 *
 * Sequence: EXTRACTION (the chute drags the cradle and bomb out of the ramp, the bomb keeps most of the
 * plane's speed and slows down), then SEPARATION (the cradle is left under its chute, the bomb falls
 * nose-down with grid fins and is steered onto the aim point), then the airburst at
 * [OrdnanceSpec.MOAB_BURST_HEIGHT] above the ground.
 */
object MoabDelivery {
	/** Ticks the bomb spends in extraction before it separates from the cradle. */
	const val EXTRACTION_TICKS: Int = 25

	/** Horizontal speed kept per tick during extraction (chute drag). */
	const val EXTRACTION_DRAG: Double = 0.90

	/** Gentle sink rate during extraction, blocks per tick. */
	const val EXTRACTION_SINK: Double = 0.05

	/** Cradle descent under its chute, blocks per tick. */
	const val CRADLE_DESCENT: Double = 0.3

	/** A cradle that has not landed by then is removed anyway (30 s). */
	const val CRADLE_LIFETIME_TICKS: Int = 600

	/** Ticks over which the bomb eases from horizontal to nose-down after separation. */
	const val PITCH_TICKS: Int = 20

	/** Gravity on the free-falling bomb, blocks per tick per tick. */
	const val GRAVITY: Double = 0.08

	/** Terminal fall speed of the bare bomb, blocks per tick. */
	const val TERMINAL_FREEFALL: Double = 5.0

	/** Terminal fall speed with the stabilising drogue on, blocks per tick. */
	const val TERMINAL_DROGUE: Double = 2.0

	/**
	 * Velocity-error gain of the lateral guidance, per tick. It removes the drift velocity of the extraction
	 * within a few ticks, so the bomb does not overshoot the aim point during a slow fall.
	 */
	const val GUIDANCE_GAIN: Double = 0.2

	/** Largest lateral acceleration the guidance may command, blocks per tick per tick. */
	const val MAX_LATERAL_ACCEL: Double = 0.15

	/**
	 * Horizontal distance the bomb travels during extraction when it starts at [startSpeed] blocks
	 * per tick. The bomb moves, then the drag applies, once per tick. The plane releases the bomb
	 * this far before the aim point, so the drifting bomb arrives over the aim point.
	 */
	fun extractionDrift(startSpeed: Double): Double {
		var v = startSpeed
		var distance = 0.0
		repeat(EXTRACTION_TICKS) {
			distance += v
			v *= EXTRACTION_DRAG
		}
		return distance
	}

	/** Terminal speed for the chosen configuration, scaled by the drop-speed multiplier. */
	fun terminalSpeed(drogue: Boolean, dropSpeedMult: Float): Double {
		val base = if (drogue) TERMINAL_DROGUE else TERMINAL_FREEFALL
		val mult = if (dropSpeedMult.isFinite()) dropSpeedMult.coerceIn(0.5f, 2.0f).toDouble() else 1.0
		return base * mult
	}

	/** Smoothstep on [0, 1], clamped. */
	fun smooth(t: Double): Double {
		val c = t.coerceIn(0.0, 1.0)
		return c * c * (3.0 - 2.0 * c)
	}

	/** Nose-down fraction (0 horizontal, 1 vertical) [ticksSinceSeparation] ticks after separation. */
	fun pitchFraction(ticksSinceSeparation: Int): Double = smooth(ticksSinceSeparation.toDouble() / PITCH_TICKS)

	/**
	 * Ticks until a body that is [height] blocks above the ground and falling at [fallSpeed] (positive
	 * downward) reaches the ground, accelerating at [GRAVITY] up to [terminal].
	 */
	fun ticksToGround(height: Double, fallSpeed: Double, terminal: Double): Double {
		if (height <= 0.0) return 0.0
		val v0 = fallSpeed.coerceIn(0.0, terminal)
		val tAccel = (terminal - v0) / GRAVITY
		val dAccel = v0 * tAccel + 0.5 * GRAVITY * tAccel * tAccel
		return if (height <= dAccel) {
			(-v0 + sqrt(v0 * v0 + 2.0 * GRAVITY * height)) / GRAVITY
		} else {
			tAccel + (height - dAccel) / terminal
		}
	}

	/**
	 * Lateral acceleration command that steers the horizontal position ([x],[z]) with velocity
	 * ([vx],[vz]) onto the aim point ([tx],[tz]) within [ticksLeft] ticks. Clamped to [MAX_LATERAL_ACCEL].
	 * Returns (ax, az) in blocks per tick per tick.
	 */
	fun guidanceAccel(
		x: Double, z: Double, vx: Double, vz: Double,
		tx: Double, tz: Double, ticksLeft: Double,
	): Pair<Double, Double> {
		val t = max(ticksLeft, 1.0)
		val desVx = (tx - x) / t
		val desVz = (tz - z) / t
		val gain = GUIDANCE_GAIN
		val ax = (desVx - vx) * gain
		val az = (desVz - vz) * gain
		val mag = sqrt(ax * ax + az * az)
		if (mag <= MAX_LATERAL_ACCEL || mag == 0.0) return Pair(ax, az)
		val k = MAX_LATERAL_ACCEL / mag
		return Pair(ax * k, az * k)
	}

}
