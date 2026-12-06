package dev.realistictnt.core

import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Pure math for Junkers Ju 87 "Stuka" dive-bombing trajectory, ballistic release, and Jericho siren
 * pitch/volume modulation (no Minecraft types, unit-testable).
 *
 * Units: blocks, ticks, degrees.
 */
object DiveBombDelivery {
	const val APPROACH_ALTITUDE: Double = 250.0
	const val DIVE_ANGLE_DEG: Double = 75.0
	const val RELEASE_ALTITUDE: Double = 60.0
	const val LEVEL_SPEED: Double = 3.5
	const val DIVE_START_SPEED: Double = 2.5
	const val DIVE_MAX_SPEED: Double = 5.5
	const val BOMB_GRAVITY: Double = 0.08
	const val ROLL_IN_TICKS: Int = 16
	const val PULL_OUT_TICKS: Int = 30
	/** Ticks over which the nose pitches up from the dive angle to [CLIMB_PITCH_DEG] (fast, ~6 g style recovery). */
	const val PULL_OUT_PITCH_TICKS: Int = 12
	const val CLIMB_PITCH_DEG: Double = -16.0
	const val APPROACH_BLOCKS: Double = 260.0
	const val DEPART_BLOCKS: Double = 320.0

	/** Ticks between two aircraft of a formation rolling into the same dive (2.5 s). */
	const val DIVE_INTERVAL_TICKS: Int = 50
	/** Distance short of the dive start where the formation breaks up into the single file. */
	const val HOLD_REMAINING_BLOCKS: Double = 140.0
	/** Blocks over which an aircraft eases from its echelon offset onto the dive track. */
	const val FORMATION_BLEND_BLOCKS: Double = 100.0
	/** A waiting aircraft circles in laps no longer than this, so the circle stays tight. */
	const val MAX_LAP_TICKS: Int = 160
	/** Shorter waits are not worth a circle. */
	const val MIN_HOLD_TICKS: Int = 20

	/** Horizontal target dispersion radii (blocks) by Luftwaffe formation tier. */
	const val DISPERSION_RADIUS_KETTE: Double = 6.0
	const val DISPERSION_RADIUS_STAFFEL: Double = 15.0
	const val DISPERSION_RADIUS_GRUPPE: Double = 30.0
	const val DISPERSION_RADIUS_GESCHWADER: Double = 55.0
	const val MIN_DISPERSION_SPACING: Double = 3.0
	private val GOLDEN_ANGLE: Double = PI * (3.0 - sqrt(5.0))

	data class AimOffset(val fwd: Double, val right: Double)

	/** Target dispersion radius in blocks for a dive-bomber formation of [formationSize] aircraft. */
	fun formationDispersionRadius(formationSize: Int): Double = when {
		formationSize <= 3 -> DISPERSION_RADIUS_KETTE
		formationSize <= 9 -> DISPERSION_RADIUS_STAFFEL
		formationSize <= 27 -> DISPERSION_RADIUS_GRUPPE
		else -> DISPERSION_RADIUS_GESCHWADER
	}

	/**
	 * Deterministic golden-angle Vogel spiral aim offset (in blocks forward and right of the strike
	 * target) for aircraft [index] of a formation of size [formationSize]. The leader (index 0) aims
	 * directly at the target center.
	 */
	fun formationAimOffset(index: Int, formationSize: Int): AimOffset {
		if (index <= 0 || formationSize <= 1) return AimOffset(0.0, 0.0)
		val radius = formationDispersionRadius(formationSize)
		val r = radius * sqrt(index.toDouble() / (formationSize - 1).toDouble())
		val theta = index.toDouble() * GOLDEN_ANGLE
		return AimOffset(fwd = r * cos(theta), right = r * sin(theta))
	}

	data class BombImpact(
		val x: Double,
		val y: Double,
		val z: Double,
		val ticks: Double,
	)

	data class DivePlan(
		val hx: Double,
		val hz: Double,
		val targetX: Double,
		val targetY: Double,
		val targetZ: Double,
		val approachY: Double,
		val startX: Double,
		val startZ: Double,
		val diveStartX: Double,
		val diveStartY: Double,
		val diveStartZ: Double,
		val releaseX: Double,
		val releaseY: Double,
		val releaseZ: Double,
		val releaseVx: Double,
		val releaseVy: Double,
		val releaseVz: Double,
		val diveAngleDeg: Double,
		val pullOutStartY: Double,
	)

	/**
	 * Plans a Stuka dive attack along heading ([hx], [hz]) onto ([targetX], [targetY], [targetZ]),
	 * clamping [approachY] cleanly below [maxBuildY] and offsetting the release point backward along
	 * the dive line so a ballistically released bomb ([DIVE_MAX_SPEED], [BOMB_GRAVITY], pure gravity)
	 * impacts at ([targetX], [targetY], [targetZ]).
	 */
	fun divePlan(
		targetX: Double,
		targetY: Double,
		targetZ: Double,
		hx: Double,
		hz: Double,
		maxBuildY: Double,
	): DivePlan {
		val hLen = sqrt(hx * hx + hz * hz)
		val nhx = if (hLen > 1e-6) hx / hLen else 1.0
		val nhz = if (hLen > 1e-6) hz / hLen else 0.0

		val safeApproachY = min(targetY + APPROACH_ALTITUDE, maxBuildY - 12.0)
		val maxReleaseOffset = max(5.0, safeApproachY - targetY - 10.0)
		val releaseOffset = min(RELEASE_ALTITUDE, maxReleaseOffset)
		val releaseY = targetY + releaseOffset

		val theta = DIVE_ANGLE_DEG * PI / 180.0
		val dirH = cos(theta)
		val dirY = -sin(theta)
		val releaseVx = nhx * DIVE_MAX_SPEED * dirH
		val releaseVy = DIVE_MAX_SPEED * dirY
		val releaseVz = nhz * DIVE_MAX_SPEED * dirH

		// Simulate forward from (0, releaseY, 0) to measure horizontal ballistic travel to targetY.
		val testImpact = simulateBombImpact(
			startX = 0.0,
			startY = releaseY,
			startZ = 0.0,
			vx = releaseVx,
			vy = releaseVy,
			vz = releaseVz,
			groundY = targetY,
			drag = 1.0,
		)
		val horizLead = testImpact.x * nhx + testImpact.z * nhz
		val releaseX = targetX - nhx * horizLead
		val releaseZ = targetZ - nhz * horizLead

		val diveDrop = max(0.0, safeApproachY - releaseY)
		val diveHoriz = diveDrop / tan(theta)
		val diveStartX = releaseX - nhx * diveHoriz
		val diveStartZ = releaseZ - nhz * diveHoriz

		val startX = diveStartX - nhx * APPROACH_BLOCKS
		val startZ = diveStartZ - nhz * APPROACH_BLOCKS

		return DivePlan(
			hx = nhx,
			hz = nhz,
			targetX = targetX,
			targetY = targetY,
			targetZ = targetZ,
			approachY = safeApproachY,
			startX = startX,
			startZ = startZ,
			diveStartX = diveStartX,
			diveStartY = safeApproachY,
			diveStartZ = diveStartZ,
			releaseX = releaseX,
			releaseY = releaseY,
			releaseZ = releaseZ,
			releaseVx = releaseVx,
			releaseVy = releaseVy,
			releaseVz = releaseVz,
			diveAngleDeg = DIVE_ANGLE_DEG,
			pullOutStartY = releaseY,
		)
	}

	/**
	 * Integrates a released SC 500 bomb under [BOMB_GRAVITY] and optional per-tick [drag] until it
	 * reaches [groundY], returning the interpolated ground-plane impact position and elapsed ticks.
	 */
	fun simulateBombImpact(
		startX: Double,
		startY: Double,
		startZ: Double,
		vx: Double,
		vy: Double,
		vz: Double,
		groundY: Double,
		drag: Double = 1.0,
	): BombImpact {
		if (startY <= groundY) {
			return BombImpact(startX, groundY, startZ, 0.0)
		}
		var x = startX
		var y = startY
		var z = startZ
		var cvx = vx
		var cvy = vy
		var cvz = vz
		val maxTicks = 2000
		for (tick in 1..maxTicks) {
			cvy -= BOMB_GRAVITY
			val nx = x + cvx
			val ny = y + cvy
			val nz = z + cvz
			if (ny <= groundY) {
				val dy = y - ny
				val frac = if (dy > 1e-9) ((y - groundY) / dy).coerceIn(0.0, 1.0) else 1.0
				return BombImpact(
					x = x + (nx - x) * frac,
					y = groundY,
					z = z + (nz - z) * frac,
					ticks = (tick - 1) + frac,
				)
			}
			x = nx
			y = ny
			z = nz
			if (drag != 1.0) {
				cvx *= drag
				cvy *= drag
				cvz *= drag
			}
		}
		return BombImpact(x, y, z, maxTicks.toDouble())
	}

	/** One pull-out tick: nose-down [pitchDeg], total [speed], horizontal speed and vertical velocity [vy]. */
	data class PullOutStep(
		val pitchDeg: Double,
		val speed: Double,
		val horizSpeed: Double,
		val vy: Double,
	)

	/**
	 * Pull-out state at [tick] (1-based ticks since release). Pitch eases from [startPitchDeg] to
	 * [CLIMB_PITCH_DEG] over [PULL_OUT_PITCH_TICKS] (faster than the speed bleed-off over
	 * [PULL_OUT_TICKS]) so the aircraft keeps its height above the release point.
	 */
	fun pullOutStep(startPitchDeg: Double, tick: Int): PullOutStep {
		val sSpeed = MoabDelivery.smooth(tick.toDouble() / PULL_OUT_TICKS.toDouble())
		val sPitch = MoabDelivery.smooth(tick.toDouble() / PULL_OUT_PITCH_TICKS.toDouble())
		val speed = DIVE_MAX_SPEED + (LEVEL_SPEED - DIVE_MAX_SPEED) * sSpeed
		val pitch = startPitchDeg + (CLIMB_PITCH_DEG - startPitchDeg) * sPitch
		val rad = Math.toRadians(pitch)
		return PullOutStep(pitch, speed, cos(rad) * speed, -sin(rad) * speed)
	}

	/** Yaw in degrees following Minecraft's convention (forward is (-sin yaw, cos yaw)). */
	fun yawDegrees(hx: Double, hz: Double): Float =
		Math.toDegrees(atan2(-hx, hz)).toFloat()

	/**
	 * Pitch multiplier for the Jericho trumpet siren: rises with airspeed during the dive and falls
	 * as the aircraft slows during pull-out.
	 */
	fun jerichoPitch(speed: Double): Float {
		if (!speed.isFinite()) return 0.85f
		val t = ((speed - DIVE_START_SPEED) / (DIVE_MAX_SPEED - DIVE_START_SPEED)).coerceIn(0.0, 1.0)
		return (0.72 + 0.78 * t).toFloat()
	}

	/**
	 * Volume for the Jericho trumpet siren: louder in an active dive ([inDive] = true) and rising
	 * with speed toward release, then tapering during pull-out ([inDive] = false).
	 */
	fun jerichoVolume(speed: Double, inDive: Boolean): Float {
		val t = if (speed.isFinite()) {
			((speed - DIVE_START_SPEED) / (DIVE_MAX_SPEED - DIVE_START_SPEED)).coerceIn(0.0, 1.0)
		} else {
			0.5
		}
		return if (inDive) {
			(0.55 + 0.45 * t).toFloat()
		} else {
			(0.25 + 0.30 * t).toFloat()
		}
	}

	/** Ticks after launch at which aircraft [index] of a formation crosses the hold point (the leader flies straight). */
	fun holdPassTick(index: Int): Int =
		kotlin.math.ceil((APPROACH_BLOCKS - HOLD_REMAINING_BLOCKS) / LEVEL_SPEED).toInt() + index * DIVE_INTERVAL_TICKS

	/** Waiting circle: [laps] laps of [radius] blocks flown at [LEVEL_SPEED] take exactly the wait. */
	data class HoldOrbit(val laps: Int, val radius: Double)

	/** The circle that burns [waitTicks] at level speed and ends where it started, or null for a negligible wait. */
	fun holdOrbit(waitTicks: Int): HoldOrbit? {
		if (waitTicks < MIN_HOLD_TICKS) return null
		val laps = (waitTicks + MAX_LAP_TICKS - 1) / MAX_LAP_TICKS
		return HoldOrbit(laps, LEVEL_SPEED * waitTicks / (2.0 * PI * laps))
	}

	/** Sideways offset from the dive track for an aircraft flying [side] blocks off it, [remaining] blocks short of the dive start. */
	fun formationLateral(side: Double, remaining: Double): Double =
		side * (1.0 - MoabDelivery.smooth(((HOLD_REMAINING_BLOCKS - remaining) / FORMATION_BLEND_BLOCKS).coerceIn(0.0, 1.0)))
}
