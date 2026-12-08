package dev.realistictnt.core

import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure logic of the cinematic strike camera: 3D Catmull-Rom splines, critically damped springs,
 * per-ordnance shot choreography, cut & impact dynamics, and server chunk/ticket bookkeeping.
 * No Minecraft types, so all of it is unit tested.
 */
data class V3(val x: Double, val y: Double, val z: Double) {
	operator fun plus(o: V3) = V3(x + o.x, y + o.y, z + o.z)
	operator fun minus(o: V3) = V3(x - o.x, y - o.y, z - o.z)
	operator fun times(k: Double) = V3(x * k, y * k, z * k)
	fun lerp(o: V3, t: Double) = V3(x + (o.x - x) * t, y + (o.y - y) * t, z + (o.z - z) * t)
	fun dot(o: V3): Double = x * o.x + y * o.y + z * o.z
	fun cross(o: V3): V3 = V3(y * o.z - z * o.y, z * o.x - x * o.z, x * o.y - y * o.x)
	fun length(): Double = sqrt(x * x + y * y + z * z)
	fun distance(o: V3): Double = (this - o).length()
	fun horizontalDistance(o: V3): Double = hypot(x - o.x, z - o.z)
	fun isFinite(): Boolean = x.isFinite() && y.isFinite() && z.isFinite()

	fun normalized(): V3 {
		val len = length()
		return if (len > 1.0e-9) V3(x / len, y / len, z / len) else V3(0.0, 0.0, 1.0)
	}

	companion object {
		val ZERO = V3(0.0, 0.0, 0.0)
	}
}

object CineMath {
	fun clamp01(t: Double): Double = if (t.isNaN()) 0.0 else t.coerceIn(0.0, 1.0)

	/** Smoothstep: 0 to 1 with zero slope at both ends. */
	fun smooth(t: Double): Double {
		val c = clamp01(t)
		return c * c * (3.0 - 2.0 * c)
	}

	/** Minecraft yaw (degrees, 0 = +Z, clockwise seen from above) of the direction [from] to [to]. */
	fun yawTo(from: V3, to: V3): Double = Math.toDegrees(atan2(-(to.x - from.x), to.z - from.z))

	/** Minecraft pitch (degrees, positive = looking down) of the direction [from] to [to]. */
	fun pitchTo(from: V3, to: V3): Double = Math.toDegrees(-atan2(to.y - from.y, from.horizontalDistance(to)))

	/** Unit forward direction vector for Minecraft [yawDeg] and [pitchDeg]. */
	fun directionOf(yawDeg: Double, pitchDeg: Double): V3 {
		val yaw = Math.toRadians(yawDeg)
		val pitch = Math.toRadians(pitchDeg)
		val cp = cos(pitch)
		return V3(-sin(yaw) * cp, -sin(pitch), cos(yaw) * cp)
	}

	/** Unsigned 3D angle in degrees between two look orientations. */
	fun angleBetweenDeg(yaw1: Double, pitch1: Double, yaw2: Double, pitch2: Double): Double {
		val d1 = directionOf(yaw1, pitch1)
		val d2 = directionOf(yaw2, pitch2)
		val dot = d1.dot(d2).coerceIn(-1.0, 1.0)
		return Math.toDegrees(acos(dot))
	}

	/** Shortest-way blend of two angles in degrees. */
	fun lerpAngle(a: Double, b: Double, t: Double): Double {
		var d = (b - a) % 360.0
		if (d > 180.0) d -= 360.0
		if (d < -180.0) d += 360.0
		return a + d * t
	}
}

/**
 * Pure-Kotlin centripetal Catmull-Rom 3D spline (`alpha = 0.5`). Passes through every control point
 * with C1 continuity and avoids cusps or loops even on unevenly spaced points.
 */
class CatmullRom3(val points: List<V3>) {
	constructor(vararg points: V3) : this(points.toList())

	init {
		require(points.isNotEmpty()) { "CatmullRom3 requires at least one control point" }
	}

	fun at(u: Double): V3 {
		if (points.size == 1) return points[0]
		val clamped = CineMath.clamp01(u)
		if (points.size == 2) return points[0].lerp(points[1], clamped)
		val segCount = points.size - 1
		val scaled = clamped * segCount
		val seg = min(scaled.toInt(), segCount - 1)
		val local = (scaled - seg).coerceIn(0.0, 1.0)

		val p0 = if (seg == 0) points[0] * 2.0 - points[1] else points[seg - 1]
		val p1 = points[seg]
		val p2 = points[seg + 1]
		val p3 = if (seg + 2 < points.size) points[seg + 2] else points[seg + 1] * 2.0 - points[seg]
		return evalSegment(p0, p1, p2, p3, local)
	}

	private fun evalSegment(p0: V3, p1: V3, p2: V3, p3: V3, u: Double): V3 {
		val dt12 = knotStep(p1, p2)
		if (dt12 < 1.0e-6) return p1
		val dt01 = max(knotStep(p0, p1), 1.0e-4)
		val dt23 = max(knotStep(p2, p3), 1.0e-4)

		val t0 = 0.0
		val t1 = dt01
		val t2 = t1 + dt12
		val t3 = t2 + dt23
		val t = t1 + u * (t2 - t1)

		val a1 = p0 * ((t1 - t) / (t1 - t0)) + p1 * ((t - t0) / (t1 - t0))
		val a2 = p1 * ((t2 - t) / (t2 - t1)) + p2 * ((t - t1) / (t2 - t1))
		val a3 = p2 * ((t3 - t) / (t3 - t2)) + p3 * ((t - t2) / (t3 - t2))

		val b1 = a1 * ((t2 - t) / (t2 - t0)) + a2 * ((t - t0) / (t2 - t0))
		val b2 = a2 * ((t3 - t) / (t3 - t1)) + a3 * ((t - t1) / (t3 - t1))
		return b1 * ((t2 - t) / (t2 - t1)) + b2 * ((t - t1) / (t2 - t1))
	}

	private fun knotStep(a: V3, b: V3): Double = sqrt(max(a.distance(b), 0.0))
}

/**
 * Exact analytical critically damped scalar spring driven by frame [dt] (seconds).
 * Frame-rate independent and overshoot-free when approaching a stationary target from rest.
 */
class DampedDouble(
	initial: Double = 0.0,
	val omega: Double = 8.0,
) {
	var value: Double = initial
		private set
	var velocity: Double = 0.0
		private set

	fun reset(newValue: Double, newVelocity: Double = 0.0) {
		value = newValue
		velocity = newVelocity
	}

	fun step(target: Double, dt: Double, omegaOverride: Double = omega): Double {
		if (!dt.isFinite() || dt <= 0.0 || !target.isFinite()) return value
		val w = omegaOverride.coerceAtLeast(0.01)
		val expTerm = exp(-w * dt)
		val delta = value - target
		val temp = (velocity + w * delta) * dt
		velocity = (velocity - w * temp) * expTerm
		value = target + (delta + temp) * expTerm
		return value
	}
}

/**
 * 3D critically damped spring driven by frame [dt] (seconds) for smooth cinema eye & target tracking.
 */
class Spring3(
	initial: V3 = V3.ZERO,
	val omega: Double = 8.0,
) {
	private val sx = DampedDouble(initial.x, omega)
	private val sy = DampedDouble(initial.y, omega)
	private val sz = DampedDouble(initial.z, omega)

	val value: V3
		get() = V3(sx.value, sy.value, sz.value)

	val velocity: V3
		get() = V3(sx.velocity, sy.velocity, sz.velocity)

	fun reset(newValue: V3, newVelocity: V3 = V3.ZERO) {
		sx.reset(newValue.x, newVelocity.x)
		sy.reset(newValue.y, newVelocity.y)
		sz.reset(newValue.z, newVelocity.z)
	}

	fun step(target: V3, dt: Double, omegaOverride: Double = omega): V3 = V3(
		sx.step(target.x, dt, omegaOverride),
		sy.step(target.y, dt, omegaOverride),
		sz.step(target.z, dt, omegaOverride),
	)
}

/**
 * Smooth value over time through (time, value) keys. Cubic Hermite with Fritsch-Butland tangents:
 * passes through every key, never overshoots between two keys, holds the ends.
 */
class KeyTrack(vararg keys: Pair<Double, Double>) {
	private val t = DoubleArray(keys.size) { keys[it].first }
	private val v = DoubleArray(keys.size) { keys[it].second }
	private val m = DoubleArray(keys.size)

	init {
		require(keys.isNotEmpty()) { "a track needs at least one key" }
		for (i in 1 until t.size) require(t[i] > t[i - 1]) { "key times must increase" }
		for (i in 1 until t.size - 1) {
			val s0 = (v[i] - v[i - 1]) / (t[i] - t[i - 1])
			val s1 = (v[i + 1] - v[i]) / (t[i + 1] - t[i])
			m[i] = if (s0 * s1 <= 0.0) 0.0 else 2.0 * s0 * s1 / (s0 + s1)
		}
	}

	fun at(time: Double): Double {
		if (time.isNaN() || time <= t[0]) return v[0]
		val last = t.size - 1
		if (time >= t[last]) return v[last]
		var i = 0
		while (time > t[i + 1]) i++
		val h = t[i + 1] - t[i]
		val u = (time - t[i]) / h
		val u2 = u * u
		val u3 = u2 * u
		return (2 * u3 - 3 * u2 + 1) * v[i] + (u3 - 2 * u2 + u) * h * m[i] +
			(-2 * u3 + 3 * u2) * v[i + 1] + (u3 - u2) * h * m[i + 1]
	}

	companion object {
		fun of(value: Double) = KeyTrack(0.0 to value)
	}
}

enum class CinePhase {
	/** The aircraft is flying in, nothing released yet. */
	FLIGHT,

	/** The payload is falling. */
	DESCENT,

	/** The blast has gone off. */
	EFFECT,

	/** Dive-bomber formation: the first bombs are away and more aircraft are still to dive or fall. */
	LINE,
}

/**
 * Everything the camera needs to know about the event, sampled by the server each tick (positions in
 * world coordinates) and enriched on the client every render frame with live entity/blast data.
 * [released] and [detonated] never go back to false once set.
 */
data class SceneSample(
	val lead: V3? = null,
	val payload: V3? = null,
	val effect: V3? = null,
	val released: Boolean = false,
	val detonated: Boolean = false,
	/** Ticks since the first blast of this event (0 before it). */
	val effectAge: Int = 0,
	/** Aircraft that have not released their bomb yet (dive bombers waiting or diving). */
	val pending: Int = 0,
	val leadId: Int = -1,
	val payloadId: Int = -1,
	val blastId: Long = -1L,
	val formationCenter: V3? = null,
)

/**
 * The server's plan for one cinematic, built from the player's own event only. [base] is the ground
 * spot of the wide/side shot (for dive-bomber formations: the dive-corridor side anchor).
 */
data class CinePlan(
	val id: String,
	val target: V3,
	val base: V3,
	/** Flight direction, horizontal and normalised. */
	val fwdX: Double,
	val fwdZ: Double,
	/** Visual blast size in blocks, used to scale distances and heights. */
	val size: Double,
	/** Height of the burst above [target]; 0 for a contact or low surface burst. */
	val effectHeight: Double,
	val formation: Int,
	/** Widest span in blocks the loaded area around the anchor covers. */
	val viewSpan: Double,
)

enum class CineEndReason { FINISHED, PLAYER_KEY, HURT, DEATH, DIMENSION, DISCONNECT, SERVER_STOP, REPLACED, TIMEOUT }

/**
 * Vertical and radial visual bounds of an explosion shader effect relative to its origin,
 * matching `shockwave.fsh`'s `tnt_cloud` and `fireScale = 1.5` (thermobaric) geometry.
 */
data class EffectVisualBounds(
	val minYOffset: Double,
	val maxYOffset: Double,
	val radius: Double,
	val capRadius: Double,
) {
	val centerYOffset: Double get() = 0.5 * (minYOffset + maxYOffset)
	val height: Double get() = maxYOffset - minYOffset
}

object CinematicShots {
	const val MOAB = "moab"
	const val RDS37 = "rds37"
	const val SC500 = "sc500"
	const val TROCANO = "trocano"

	/** A device fired in place (Ivy Mike): the camera pushes in on it during the countdown, then films the cloud like [MOAB]. */
	const val SURFACE = "surface"

	/** Number of frames for the cut fade overlay (within 4-6 frames). */
	const val CUT_FADE_FRAMES: Int = 5

	/** Sequences are chosen by id; an id the camera does not know shoots like the MOAB. */
	fun known(id: String): String = when (id) {
		RDS37, SC500, TROCANO, SURFACE -> id
		// The Mk 16 falls from a B-36 under a parachute like the RDS-37 from its Tu-16.
		"mk16" -> RDS37
		else -> MOAB
	}

	fun phase(plan: CinePlan, s: SceneSample): CinePhase = when {
		known(plan.id) == SC500 && plan.formation > 1 && s.released && (s.pending > 0 || s.payload != null) -> CinePhase.LINE
		s.detonated -> CinePhase.EFFECT
		s.released -> CinePhase.DESCENT
		else -> CinePhase.FLIGHT
	}

	/**
	 * Pure-Kotlin visual envelope matching `shockwave.fsh`'s `tnt_cloud` & `fireScale=1.5` at [ageSecs].
	 * Offsets are relative to the blast origin (`ground` or `center` when airburst).
	 */
	fun effectVisualBounds(size: Double, ageSecs: Double, thermobaric: Boolean): EffectVisualBounds {
		val s = max(size, 1.0)
		val tScale = BlastMath.timeScale(s.toFloat()).toDouble()
		val bt = max(ageSecs, 0.0) / max(tScale, 1.0e-6)
		val m = ClientEffectMath.mushroomStrength(s.toFloat()).toDouble()
		val grow = 1.0 - exp(-bt / 0.2)
		val yc = s * (0.4 + 1.5 * (1.0 - exp(-bt / 1.6)) * m)
		val rc = s * (0.3 + 0.75 * grow) * (1.0 + 0.06 * bt)
		val fireScale = if (thermobaric) 1.5 else 1.0
		val br = s * (0.5 + 0.7 * grow) * fireScale
		val capTop = if (m > 0.0) yc + rc * 0.85 else yc + rc * 0.85 * fireScale
		val fireTop = br / 1.8
		val maxY = max(capTop, fireTop)
		val fireHoriz = rc * fireScale * exp(-bt / 1.5)
		val horizRadius = max(br, max(fireHoriz, rc))
		return EffectVisualBounds(
			minYOffset = 0.0,
			maxYOffset = maxY,
			radius = horizRadius,
			capRadius = rc,
		)
	}

	/**
	 * Distance from explosion center for EFFECT shots:
	 * - Standard blasts: 0.6..1.2 * size, floored safely >= 36 for small SC-500 craters so the lens
	 *   stays outside both crater and fireball.
	 * - Thermobaric blasts (Trocano): shader fireball + mushroom envelope reaches ~1.8..2.6 * size,
	 *   so stand off ~2.1..2.6 * size (clamped within [CinePlan.viewSpan] * 0.9 so chunks stay loaded).
	 */
	fun effectDistance(plan: CinePlan): Double {
		val s = min(plan.size, 600.0)
		val maxAllowed = plan.viewSpan * 0.9
		if (known(plan.id) == TROCANO) {
			val desired = max(s * 2.45, 190.0)
			val lo = max(s * 2.1, 140.0)
			val hi = min(max(s * 2.6, 260.0), maxAllowed)
			return desired.coerceIn(min(lo, hi), hi)
		}
		if (known(plan.id) == MOAB || known(plan.id) == SURFACE) return min(max(plan.size * 2.4, 36.0), maxAllowed)
		val desired = if (known(plan.id) == SC500) max(s * 1.18, 36.0) else max(s * 0.95, 36.0)
		val lo = max(s * 0.6, 26.0)
		val hi = min(max(s * 1.2, 40.0), maxAllowed)
		return desired.coerceIn(min(lo, hi), hi)
	}

	/**
	 * Horizontal point the server streams chunks and entities around while this phase plays.
	 * Keeps both the camera and the live subject loaded and within entity-tracking range.
	 */
	fun anchor(plan: CinePlan, phase: CinePhase, s: SceneSample): V3 {
		val id = known(plan.id)
		val effect = s.effect ?: (plan.target + V3(0.0, plan.effectHeight, 0.0))
		if (id == SC500) {
			return when (phase) {
				CinePhase.FLIGHT -> s.lead ?: plan.target
				CinePhase.LINE -> plan.base.lerp(plan.target, 0.5)
				CinePhase.DESCENT -> s.payload ?: s.lead ?: plan.target
				CinePhase.EFFECT -> effect
			}
		}
		return when (phase) {
			CinePhase.FLIGHT -> s.lead ?: plan.target
			CinePhase.DESCENT -> s.payload ?: s.lead ?: plan.target
			CinePhase.LINE, CinePhase.EFFECT -> plan.base.lerp(effect, 0.5)
		}
	}
}

/**
 * Full camera pose produced each rendered frame.
 * [yaw] and [pitch] already include the smooth cinema-grade shockwave-arrival wobble when active.
 */
data class CameraPose(
	val eye: V3,
	val yaw: Double,
	val pitch: Double,
	val fov: Double,
	val shake: Double,
	val lookAt: V3 = eye + V3(0.0, 0.0, 1.0),
	val subjectPos: V3 = lookAt,
	val phase: CinePhase = CinePhase.FLIGHT,
	val cutFadeAlpha: Double = 0.0,
	val detonationFlashAlpha: Double = 0.0,
	val isCutFrame: Boolean = false,
)

/**
 * Film-style cinematic strike director driven by render frame delta time [dt] (seconds).
 * Uses Catmull-Rom 3D splines for camera paths, critically damped springs for eye and look
 * smoothing, real live-subject tracking with last-known fallback, cuts strictly at release and
 * detonation with a 5-frame fade, detonation FOV punch, and shockwave-arrival timed shake.
 */
class CinematicDirector(val plan: CinePlan) {
	private val eyeSpring = Spring3(plan.base, omega = 12.0)
	private val lookSpring = Spring3(plan.target, omega = 14.0)
	private val fovSpring = DampedDouble(62.0, omega = 6.0)
	private val fovPunchSpring = DampedDouble(0.0, omega = 5.0)

	private var phase: CinePhase? = null
	private var shotTime = 0.0
	private var effectTime = 0.0
	private var detonated = false
	private var initialized = false
	private var hadLiveSubject = false

	private var cutFadeRemaining = 0
	private var detonationFlash = 0.0
	private var lastKnownLead: V3? = null
	private var lastKnownPayload: V3? = null
	private var lastKnownEffect: V3? = null
	private var lastKnownFormation: V3? = null
	private var lastPoseValue: CameraPose? = null
	private var lastTimeTicks: Double? = null
	private var prevRawEye: V3? = null
	private var prevRawLook: V3? = null
	private var estEyeVel: V3 = V3.ZERO
	private var estLookVel: V3 = V3.ZERO

	private val rx = -plan.fwdZ
	private val rz = plan.fwdX

	fun currentPhase(): CinePhase? = phase

	fun lastPose(): CameraPose? = lastPoseValue

	@Deprecated("Use step(sample, dt) driven by render frame dt in seconds")
	fun pose(sample: SceneSample, time: Double): CameraPose {
		val prev = lastTimeTicks
		lastTimeTicks = time
		val dt = if (prev == null) 1.0 / 60.0 else ((time - prev) / 20.0).coerceIn(1.0e-4, 0.1)
		return step(sample, dt)
	}

	/**
	 * Advances the camera by [dt] seconds (clamped to `[1e-4, 0.1]`) for [sample].
	 * Optional [effectAgeSecsOverride] supplies exact client-synced blast age in seconds for
	 * shockwave arrival timing when available.
	 */
	fun step(sample: SceneSample, dt: Double, effectAgeSecsOverride: Double? = null): CameraPose {
		val safeDt = if (dt.isFinite()) dt.coerceIn(1.0e-4, 0.1) else 1.0 / 60.0
		updateLastKnown(sample)

		val nextPhase = CinematicShots.phase(plan, sample)
		val isTransition = phase != null && nextPhase != phase
		val firstLiveArrived = initialized && !hadLiveSubject && hasAnyLive(sample)
		if (hasAnyLive(sample)) hadLiveSubject = true

		if (sample.detonated && !detonated) {
			detonated = true
			effectTime = if (sample.effectAge > 0) sample.effectAge / 20.0 else 0.0
		} else if (detonated) {
			effectTime += safeDt
		}
		val effAgeSecs = if (detonated && effectAgeSecsOverride != null && effectAgeSecsOverride.isFinite() && effectAgeSecsOverride >= 0.0) {
			effectAgeSecsOverride
		} else {
			effectTime
		}

		if (phase == null || isTransition) {
			phase = nextPhase
			shotTime = 0.0
		} else {
			shotTime += safeDt
		}

		val raw = evaluateRawShot(nextPhase, sample, shotTime, effAgeSecs)

		val cutFrame = isTransition || firstLiveArrived
		if (!initialized || isTransition || firstLiveArrived) {
			initialized = true
			eyeSpring.reset(raw.eye, V3.ZERO)
			lookSpring.reset(raw.look, V3.ZERO)
			fovSpring.reset(raw.fov, 0.0)
			prevRawEye = raw.eye
			prevRawLook = raw.look
			estEyeVel = V3.ZERO
			estLookVel = V3.ZERO
			if (isTransition) {
				cutFadeRemaining = CinematicShots.CUT_FADE_FRAMES
				if (nextPhase == CinePhase.EFFECT) {
					fovPunchSpring.reset(raw.fovPunchOnCut, 0.0)
					detonationFlash = 1.0
				} else {
					fovPunchSpring.reset(0.0, 0.0)
				}
			} else if (nextPhase == CinePhase.EFFECT && detonated && effAgeSecs < 0.05) {
				fovPunchSpring.reset(raw.fovPunchOnCut, 0.0)
				detonationFlash = 1.0
			}
		} else {
			val pEye = prevRawEye
			val pLook = prevRawLook
			if (raw.useVelocityFeedForward && pEye != null && pLook != null) {
				val de = raw.eye - pEye
				val dl = raw.look - pLook
				if (de.length() < 15.0 && dl.length() < 15.0) {
					val invDt = 1.0 / safeDt
					val ve = clampSpeed(de * invDt, 140.0)
					val vl = clampSpeed(dl * invDt, 140.0)
					val alpha = 1.0 - exp(-safeDt / 0.08)
					estEyeVel = estEyeVel.lerp(ve, alpha)
					estLookVel = estLookVel.lerp(vl, alpha)
				} else {
					estEyeVel = V3.ZERO
					estLookVel = V3.ZERO
				}
			} else {
				estEyeVel = V3.ZERO
				estLookVel = V3.ZERO
			}
			prevRawEye = raw.eye
			prevRawLook = raw.look
			val eyeTarget = raw.eye + estEyeVel * (2.0 / raw.eyeOmega.coerceAtLeast(1.0))
			val lookTarget = raw.look + estLookVel * (2.0 / raw.lookOmega.coerceAtLeast(1.0))
			eyeSpring.step(eyeTarget, safeDt, raw.eyeOmega)
			lookSpring.step(lookTarget, safeDt, raw.lookOmega)
			fovSpring.step(raw.fov, safeDt, 5.0)
			fovPunchSpring.step(0.0, safeDt, 5.0)
		}

		val eye = eyeSpring.value
		val look = lookSpring.value
		val fov = (fovSpring.value + fovPunchSpring.value).coerceIn(25.0, 110.0)

		val cutAlpha = if (cutFadeRemaining > 0) {
			val a = cutFadeRemaining.toDouble() / CinematicShots.CUT_FADE_FRAMES.toDouble()
			cutFadeRemaining--
			a.coerceIn(0.0, 1.0)
		} else {
			0.0
		}

		val flashAlpha = if (detonated) {
			detonationFlash = exp(-effAgeSecs / 0.14).coerceIn(0.0, 1.0)
			detonationFlash
		} else {
			0.0
		}

		// Timed shockwave-arrival shake: dist / BlastMath.shockSpeed(size)
		val blastCenter = resolveEffect(sample)
		val shockAmp = computeShockShake(eye, blastCenter, effAgeSecs, nextPhase)
		var yaw = CineMath.yawTo(eye, look)
		var pitch = CineMath.pitchTo(eye, look)
		if (shockAmp > 1.0e-4) {
			val dist = eye.distance(blastCenter)
			val arrival = dist / max(BlastMath.shockSpeed(plan.size.toFloat()).toDouble(), 1.0)
			val since = max(0.0, effAgeSecs - arrival)
			yaw += shockAmp * (0.65 * sin(since * 15.0) + 0.35 * sin(since * 23.0 + 1.1))
			pitch += shockAmp * (0.65 * sin(since * 12.5 + 1.8) + 0.35 * sin(since * 19.5 + 0.4))
		}

		val pose = CameraPose(
			eye = eye,
			yaw = yaw,
			pitch = pitch.coerceIn(-89.9, 89.9),
			fov = fov,
			shake = shockAmp,
			lookAt = look,
			subjectPos = raw.subject,
			phase = nextPhase,
			cutFadeAlpha = cutAlpha,
			detonationFlashAlpha = flashAlpha,
			isCutFrame = cutFrame,
		)
		lastPoseValue = pose
		return pose
	}

	private fun hasAnyLive(s: SceneSample): Boolean =
		s.lead != null || s.payload != null || s.effect != null || s.formationCenter != null

	private fun updateLastKnown(s: SceneSample) {
		if (s.lead != null) lastKnownLead = s.lead
		if (s.payload != null) lastKnownPayload = s.payload
		if (s.effect != null) lastKnownEffect = s.effect
		if (s.formationCenter != null) lastKnownFormation = s.formationCenter
	}

	private fun resolveLead(s: SceneSample): V3 =
		s.lead ?: lastKnownLead ?: s.formationCenter ?: lastKnownFormation ?: s.payload ?: lastKnownPayload ?: plan.target

	private fun resolvePayload(s: SceneSample): V3 =
		s.payload ?: lastKnownPayload ?: s.lead ?: lastKnownLead ?: s.effect ?: lastKnownEffect ?: plan.target

	private fun resolveEffect(s: SceneSample): V3 =
		s.effect ?: lastKnownEffect ?: (plan.target + V3(0.0, plan.effectHeight, 0.0))

	private fun worldPoint(origin: V3, fwd: Double, right: Double, up: Double): V3 = V3(
		origin.x + plan.fwdX * fwd + rx * right,
		origin.y + up,
		origin.z + plan.fwdZ * fwd + rz * right,
	)

	private fun computeShockShake(eye: V3, blastCenter: V3, effAgeSecs: Double, currentPhase: CinePhase): Double {
		if (!detonated || currentPhase != CinePhase.EFFECT) return 0.0
		val speed = max(BlastMath.shockSpeed(plan.size.toFloat()).toDouble(), 1.0)
		val dist = eye.distance(blastCenter)
		val arrival = dist / speed
		val since = effAgeSecs - arrival
		if (since < 0.0) return 0.0
		val env = min(since / 0.08, 1.0) * exp(-since * 1.8)
		val baseDeg = (0.65 + 0.30 * ln(max(plan.size / 25.0, 1.0))).coerceIn(0.6, 1.35)
		return baseDeg * env
	}

	private fun clampSpeed(v: V3, maxSpeed: Double): V3 {
		val len = v.length()
		return if (len > maxSpeed && len > 1.0e-9) v * (maxSpeed / len) else v
	}

	private data class RawTarget(
		val eye: V3,
		val look: V3,
		val subject: V3,
		val fov: Double,
		val eyeOmega: Double,
		val lookOmega: Double,
		val fovPunchOnCut: Double = 0.0,
		val useVelocityFeedForward: Boolean = false,
	)

	private fun evaluateRawShot(phase: CinePhase, s: SceneSample, t: Double, effAgeSecs: Double): RawTarget {
		val size = min(plan.size, 600.0)
		return when (CinematicShots.known(plan.id)) {
			CinematicShots.RDS37 -> rds37Shot(phase, s, t, effAgeSecs, size)
			CinematicShots.SC500 -> if (plan.formation > 1) sc500FormationShot(phase, s, t, effAgeSecs, size) else sc500SingleShot(phase, s, t, effAgeSecs, size)
			CinematicShots.TROCANO -> trocanoShot(phase, s, t, effAgeSecs, size)
			CinematicShots.SURFACE -> surfaceShot(phase, s, t, effAgeSecs, size)
			else -> moabShot(phase, s, t, effAgeSecs, size)
		}
	}

	private fun moabShot(phase: CinePhase, s: SceneSample, t: Double, effAgeSecs: Double, size: Double): RawTarget = when (phase) {
		CinePhase.FLIGHT, CinePhase.LINE -> cargoFlightShot(s, t)
		CinePhase.DESCENT -> {
			val chute = resolvePayload(s)
			val u = CineMath.clamp01(t / 12.0)
			val relPath = CatmullRom3(
				V3(14.0, 6.0, 26.0),
				V3(6.0, 3.0, 29.0),
				V3(-4.0, -1.0, 28.0),
				V3(-10.0, -5.0, 25.0),
			)
			val off = relPath.at(u) // (fwd, up, right)
			RawTarget(
				eye = worldPoint(chute, fwd = off.x, right = off.z, up = off.y),
				look = chute,
				subject = chute,
				fov = 62.0 - 6.0 * CineMath.smooth(u),
				eyeOmega = 16.0,
				lookOmega = 18.0,
			)
		}
		CinePhase.EFFECT -> {
			val eff = resolveEffect(s)
			val dist = CinematicShots.effectDistance(plan)
			// A short horizontal view distance still leaves room above the visible cloud.
			val bounds = CinematicShots.effectVisualBounds(plan.size, effAgeSecs, thermobaric = false)
			val height = bounds.centerYOffset + (bounds.maxYOffset + bounds.radius - bounds.centerYOffset) *
				CineMath.smooth((2.0 - dist / bounds.radius).coerceIn(0.0, 1.0))
			val orbitPath = orbitArc(eff, plan.base, dist, baseHeight = height, endHeight = height + 20.0, sweepDeg = 28.0)
			val orbitU = CineMath.clamp01(effAgeSecs / 18.0)
			val riseU = CineMath.smooth((effAgeSecs - 0.25) / 14.0)
			val cloudFocus = eff + V3(0.0, size * (0.04 + 1.15 * riseU), 0.0)
			RawTarget(
				eye = orbitPath.at(orbitU),
				look = cloudFocus,
				subject = cloudFocus,
				fov = 62.0 + 14.0 * riseU,
				eyeOmega = 5.5,
				lookOmega = 6.5,
				fovPunchOnCut = 12.0,
			)
		}
	}

	private fun rds37Shot(phase: CinePhase, s: SceneSample, t: Double, effAgeSecs: Double, size: Double): RawTarget = when (phase) {
		CinePhase.FLIGHT, CinePhase.LINE -> {
			val bomber = resolveLead(s)
			val u = CineMath.clamp01(t / 10.0)
			val rel = CatmullRom3(
				V3(14.0, 4.0, 28.0),
				V3(4.0, 2.5, 32.0),
				V3(-6.0, 0.5, 30.0),
				V3(-14.0, -2.0, 27.0),
			).at(u)
			RawTarget(
				eye = worldPoint(bomber, fwd = rel.x, right = rel.z, up = rel.y),
				look = bomber,
				subject = bomber,
				fov = 62.0 - 4.0 * CineMath.smooth(u),
				eyeOmega = 16.0,
				lookOmega = 18.0,
			)
		}
		CinePhase.DESCENT -> {
			val chute = resolvePayload(s)
			val u = CineMath.clamp01(t / 14.0)
			val rel = CatmullRom3(
				V3(10.0, 7.0, 28.0),
				V3(2.0, 3.0, 31.0),
				V3(-6.0, -1.0, 29.0),
				V3(-12.0, -5.0, 26.0),
			).at(u)
			RawTarget(
				eye = worldPoint(chute, fwd = rel.x, right = rel.z, up = rel.y),
				look = chute,
				subject = chute,
				fov = 60.0 - 6.0 * CineMath.smooth(u),
				eyeOmega = 16.0,
				lookOmega = 18.0,
			)
		}
		CinePhase.EFFECT -> {
			val eff = resolveEffect(s)
			val dist = CinematicShots.effectDistance(plan)
			val orbitPath = orbitArc(eff, plan.base, dist, baseHeight = 4.0, endHeight = 10.0, sweepDeg = 24.0)
			val orbitU = CineMath.clamp01(effAgeSecs / 18.0)
			val tiltU = CineMath.smooth((effAgeSecs - 3.5) / 6.5)
			val groundFocus = plan.target + V3(0.0, max(size * 0.06, 18.0), 0.0)
			val focus = eff.lerp(groundFocus, tiltU)
			RawTarget(
				eye = orbitPath.at(orbitU),
				look = focus,
				subject = focus,
				fov = 78.0 - 8.0 * tiltU,
				eyeOmega = 5.5,
				lookOmega = 6.0,
				fovPunchOnCut = 11.0,
			)
		}
	}

	/**
	 * Countdown of a device fired in place: a slow, low push-in on the device from wide (70 blocks off,
	 * 24 up) to close (16 off, 4 up) over the 10 s count, so the player sees what is about to go off. The
	 * detonation then cuts to the same cloud shot as the MOAB.
	 */
	private fun surfaceShot(phase: CinePhase, s: SceneSample, t: Double, effAgeSecs: Double, size: Double): RawTarget {
		if (phase == CinePhase.EFFECT) return moabShot(phase, s, t, effAgeSecs, size)
		val device = resolveLead(s)
		val u = CineMath.smooth(t / 10.0)
		val back = 50.0 + (10.0 - 50.0) * u
		val side = 48.0 + (12.0 - 48.0) * u
		val up = 24.0 + (4.0 - 24.0) * u
		val look = device + V3(0.0, 1.0, 0.0)
		return RawTarget(
			eye = worldPoint(device, fwd = -back, right = side, up = up),
			look = look,
			subject = look,
			fov = 50.0 - 10.0 * u,
			eyeOmega = 8.0,
			lookOmega = 12.0,
		)
	}

	private fun cargoFlightShot(s: SceneSample, t: Double): RawTarget {
		val plane = resolveLead(s)
		val u = CineMath.clamp01(t / 10.0)
		val rel = CatmullRom3(
			V3(14.0, 4.0, 28.0),
			V3(4.0, 2.0, 32.0),
			V3(-6.0, 0.0, 30.0),
			V3(-14.0, -2.0, 27.0),
		).at(u)
		return RawTarget(
			eye = worldPoint(plane, fwd = rel.x, right = rel.z, up = rel.y),
			look = plane,
			subject = plane,
			fov = 60.0 - 4.0 * CineMath.smooth(u),
			eyeOmega = 16.0,
			lookOmega = 18.0,
		)
	}

	private fun trocanoShot(phase: CinePhase, s: SceneSample, t: Double, effAgeSecs: Double, size: Double): RawTarget = when (phase) {
		CinePhase.FLIGHT, CinePhase.LINE -> cargoFlightShot(s, t)
		CinePhase.DESCENT -> {
			val chute = resolvePayload(s)
			val u = CineMath.clamp01(t / 12.0)
			val rel = CatmullRom3(
				V3(10.0, 6.0, 28.0),
				V3(2.0, 2.0, 30.0),
				V3(-6.0, -2.0, 28.0),
				V3(-10.0, -5.0, 25.0),
			).at(u)
			RawTarget(
				eye = worldPoint(chute, fwd = rel.x, right = rel.z, up = rel.y),
				look = chute,
				subject = chute,
				fov = 58.0 - 4.0 * CineMath.smooth(u),
				eyeOmega = 16.0,
				lookOmega = 18.0,
			)
		}
		CinePhase.EFFECT -> {
			val eff = resolveEffect(s)
			val dist = CinematicShots.effectDistance(plan)
			val baseH = max(size * 0.42, 36.0)
			val endH = max(size * 0.60, 52.0)
			val orbitPath = orbitArc(eff, plan.base, dist, baseHeight = baseH, endHeight = endH, sweepDeg = 38.0)
			val orbitU = CineMath.clamp01(effAgeSecs / 18.0)
			val eyePos = orbitPath.at(orbitU)
			val bounds = CinematicShots.effectVisualBounds(size, effAgeSecs, thermobaric = true)
			val focus = eff + V3(0.0, bounds.centerYOffset, 0.0)
			val d3d = max(eyePos.distance(focus), 1.0)
			// Frame entire fireball + mushroom + ground rings within ~55% screen height (strictly <= 70%).
			val neededFov = Math.toDegrees(2.0 * atan2(bounds.height, 1.12 * d3d))
			val targetFov = max(66.0, neededFov).coerceAtMost(92.0)
			RawTarget(
				eye = eyePos,
				look = focus,
				subject = focus,
				fov = targetFov,
				eyeOmega = 5.5,
				lookOmega = 6.5,
				fovPunchOnCut = 10.0,
			)
		}
	}

	private fun sc500FlightChase(s: SceneSample, t: Double): RawTarget {
		val stuka = resolveLead(s)
		val u = CineMath.clamp01(t / 7.0)
		// Tight chase 12-20 blocks behind and slightly above the lead Stuka during approach and dive.
		val rel = CatmullRom3(
			V3(-15.5, 5.5, 4.0),
			V3(-14.0, 5.5, 3.0),
			V3(-13.0, 6.0, 1.5),
			V3(-12.5, 6.2, -1.5),
		).at(u)
		return RawTarget(
			eye = worldPoint(stuka, fwd = rel.x, right = rel.z, up = rel.y),
			look = stuka,
			subject = stuka,
			fov = 60.0,
			eyeOmega = 18.0,
			lookOmega = 20.0,
			useVelocityFeedForward = true,
		)
	}

	private fun sc500SingleShot(phase: CinePhase, s: SceneSample, t: Double, effAgeSecs: Double, size: Double): RawTarget = when (phase) {
		CinePhase.FLIGHT, CinePhase.LINE -> sc500FlightChase(s, t)
		CinePhase.DESCENT -> {
			val bomb = resolvePayload(s)
			val u = CineMath.clamp01(t / 2.5)
			val rel = CatmullRom3(
				V3(-16.0, 10.0, 20.0),
				V3(-12.0, 7.0, 23.0),
				V3(-8.0, 4.0, 24.0),
				V3(-6.0, 2.0, 25.0),
			).at(u)
			RawTarget(
				eye = worldPoint(bomb, fwd = rel.x, right = rel.z, up = rel.y),
				look = bomb,
				subject = bomb,
				fov = 64.0,
				eyeOmega = 16.0,
				lookOmega = 18.0,
				useVelocityFeedForward = true,
			)
		}
		CinePhase.EFFECT -> {
			val eff = resolveEffect(s)
			val dist = CinematicShots.effectDistance(plan)
			val startEye = worldPoint(eff, fwd = dist * 0.80, right = dist * 0.60, up = 12.0)
			val orbitPath = orbitArc(eff, startEye, dist, baseHeight = 12.0, endHeight = 16.0, sweepDeg = 42.0)
			val orbitU = CineMath.clamp01(effAgeSecs / 12.0)
			val riseU = CineMath.smooth(effAgeSecs / 6.0)
			val focus = eff + V3(0.0, size * (0.08 + 0.22 * riseU), 0.0)
			RawTarget(
				eye = orbitPath.at(orbitU),
				look = focus,
				subject = focus,
				fov = 64.0 + 4.0 * riseU,
				eyeOmega = 5.5,
				lookOmega = 6.5,
				fovPunchOnCut = 9.0,
			)
		}
	}

	private fun sc500FormationShot(phase: CinePhase, s: SceneSample, t: Double, effAgeSecs: Double, size: Double): RawTarget = when (phase) {
		CinePhase.FLIGHT -> sc500FlightChase(s, t)
		CinePhase.LINE, CinePhase.DESCENT -> {
			// Catmull-Rom side sweep ~45-50 blocks from the dive corridor, framing consecutive dives & impacts.
			val u = CineMath.clamp01(t / 14.0)
			val sweep = CatmullRom3(
				worldPoint(plan.target, fwd = -118.0, right = 50.0, up = 145.0),
				worldPoint(plan.target, fwd = -108.0, right = 46.0, up = 135.0),
				worldPoint(plan.target, fwd = -98.0, right = 48.0, up = 125.0),
				worldPoint(plan.target, fwd = -90.0, right = 44.0, up = 118.0),
			)
			val activeSubject = s.payload ?: resolveEffect(s)
			RawTarget(
				eye = sweep.at(u),
				look = activeSubject,
				subject = activeSubject,
				fov = 72.0,
				eyeOmega = 4.2,
				lookOmega = 4.2,
			)
		}
		CinePhase.EFFECT -> {
			val eff = resolveEffect(s)
			val dist = CinematicShots.effectDistance(plan)
			val wide = max(dist, 90.0).coerceAtMost(plan.viewSpan * 0.9)
			val startEye = worldPoint(eff, fwd = -wide, right = wide * 0.48, up = wide)
			val orbitPath = orbitArc(eff, startEye, wide, baseHeight = wide, endHeight = wide * 1.15, sweepDeg = 40.0)
			val orbitU = CineMath.clamp01(effAgeSecs / 12.0)
			val riseU = CineMath.smooth(effAgeSecs / 6.0)
			val focus = eff + V3(0.0, size * (0.08 + 0.22 * riseU), 0.0)
			RawTarget(
				eye = orbitPath.at(orbitU),
				look = focus,
				subject = focus,
				fov = 64.0 + 4.0 * riseU,
				eyeOmega = 5.5,
				lookOmega = 6.5,
				fovPunchOnCut = 9.0,
			)
		}
	}

	/** Builds a 5-point Catmull-Rom slow-orbit arc around [center] starting from the direction of [startSpot]. */
	private fun orbitArc(
		center: V3,
		startSpot: V3,
		radius: Double,
		baseHeight: Double,
		endHeight: Double,
		sweepDeg: Double,
	): CatmullRom3 {
		val dx = startSpot.x - center.x
		val dz = startSpot.z - center.z
		val baseAngle = if (hypot(dx, dz) > 1.0e-4) atan2(dz, dx) else 0.0
		val totalRad = Math.toRadians(sweepDeg)
		val pts = List(5) { idx ->
			val frac = idx / 4.0
			val ang = baseAngle + totalRad * frac
			val y = center.y + baseHeight + (endHeight - baseHeight) * frac
			V3(center.x + cos(ang) * radius, y, center.z + sin(ang) * radius)
		}
		return CatmullRom3(pts)
	}
}

/** How far a camera has to be lifted so that it clears the ground by [clearance]; 0 when already clear. */
object CameraClearance {
	fun lift(eyeY: Double, groundY: Double, clearance: Double): Double = max(0.0, groundY + clearance - eyeY)
}

/**
 * Reference-counted ticket ledger keyed by `(level, chunk, radius)` (or any composite key [K]).
 * [acquire] returns true only on the 0 -> 1 transition; [release] returns true only on the 1 -> 0 transition.
 */
class TicketRefCounter<K : Any> {
	private val counts = HashMap<K, Int>()

	fun count(key: K): Int = counts[key] ?: 0

	fun size(): Int = counts.size

	fun acquire(key: K): Boolean {
		val next = (counts[key] ?: 0) + 1
		counts[key] = next
		return next == 1
	}

	fun release(key: K): Boolean {
		val cur = counts[key] ?: return false
		if (cur > 1) {
			counts[key] = cur - 1
			return false
		}
		counts.remove(key)
		return true
	}

	fun clearWhere(predicate: (K) -> Boolean) {
		counts.keys.removeIf(predicate)
	}

	fun clear() {
		counts.clear()
	}
}

/** Builds the [CinePlan] of an event on the server, from the player's own strike only. */
object CinematicPlanner {
	/** Cap on the cinematic length, ticks (3 minutes): a stuck event can never hold the camera. */
	const val MAX_TICKS: Int = 20 * 180

	/** Ticks the camera lingers after the last detonation / end of strike (3.0 s at 20 TPS). */
	const val TAIL_TICKS: Int = 60

	/** [v] within [lo]..[hi]; a short view distance (hi below lo) wins, so the camera never leaves the loaded area. */
	private fun clampDist(v: Double, lo: Double, hi: Double): Double = v.coerceIn(min(lo, hi), hi)

	fun plan(
		id: String,
		target: V3,
		hx: Double,
		hz: Double,
		size: Double,
		burstHeight: Double,
		formation: Int,
		viewChunks: Int,
	): CinePlan {
		val len = sqrt(hx * hx + hz * hz)
		val fx = if (len > 1.0e-6) hx / len else 1.0
		val fz = if (len > 1.0e-6) hz / len else 0.0
		val rx = -fz
		val rz = fx
		val safeSize = if (size.isFinite()) size.coerceIn(1.0, 4000.0) else 1.0
		// Radius of loaded terrain around the anchor leaves 3 chunks for the edge fade.
		val span = max(64.0, (viewChunks.coerceIn(2, 32) - 3) * 32.0)
		val maxD = span * 0.9
		val id0 = CinematicShots.known(id)
		val effMin = max(safeSize * 0.6, 26.0)
		val effMax = min(max(safeSize * 1.2, 36.0), maxD)
		val (back, side, dist) = when (id0) {
			CinematicShots.RDS37 -> Triple(0.8, 0.6, clampDist(safeSize * 0.9, effMin, effMax))
			CinematicShots.TROCANO -> Triple(0.5, 0.85, clampDist(safeSize * 2.45, max(safeSize * 2.1, 140.0), maxD))
			CinematicShots.SC500 -> if (formation > 1) {
				Triple(1.0, 0.48, clampDist(105.0, 75.0, maxD))
			} else {
				Triple(0.8, 0.6, clampDist(max(safeSize * 1.18, 36.0), 26.0, maxD))
			}
			else -> Triple(0.45, 0.9, clampDist(safeSize * 1.5, effMin, maxD))
		}
		// (back, side) only gives the direction; dist is the real distance from the target.
		val norm = sqrt(back * back + side * side)
		val bk = back / norm * dist
		val sd = side / norm * dist
		val base = V3(
			target.x - fx * bk + rx * sd,
			target.y + 3.0,
			target.z - fz * bk + rz * sd,
		)
		return CinePlan(
			id = id0,
			target = target,
			base = base,
			fwdX = fx,
			fwdZ = fz,
			size = safeSize,
			effectHeight = burstHeight.coerceAtLeast(0.0),
			formation = formation,
			viewSpan = span,
		)
	}
}

/**
 * Who has a cinematic and where the world is streamed around. One session per key (player); starting
 * a new one replaces the old. Pure bookkeeping: the caller moves the real chunk view when
 * [update] says the anchor chunk changed, and when [end] returns true.
 */
class CinematicTracker<K : Any> {
	private class Entry(val plan: CinePlan) {
		var ticks = 0
		var doneTicks = 0
		var released = false
		var detonated = false
		var effectStart = 0
		var lastDetonationTick = 0
		var lastBlastId = -1L
		var lastEffect: V3? = null
		var anchor: V3 = plan.base.lerp(plan.target, 0.5)
	}

	/** One tick of an active cinematic. */
	data class Step(val sample: SceneSample, val anchor: V3, val anchorChunkChanged: Boolean, val finished: Boolean)

	private val entries = LinkedHashMap<K, Entry>()

	fun isActive(key: K): Boolean = key in entries

	fun keys(): List<K> = entries.keys.toList()

	fun anchorOf(key: K): V3? = entries[key]?.anchor

	fun planOf(key: K): CinePlan? = entries[key]?.plan

	/** Starts a session; returns true when it replaced a running one (whose view the caller must refresh). */
	fun start(key: K, plan: CinePlan): Boolean = entries.put(key, Entry(plan)) != null

	/** Ends the session; true if there was one, so the caller restores normal tracking. */
	fun end(key: K, @Suppress("UNUSED_PARAMETER") reason: CineEndReason): Boolean = entries.remove(key) != null

	fun endAll(): List<K> {
		val all = keys()
		entries.clear()
		return all
	}

	/**
	 * Advances [key]'s session by one server tick. [lead], [payload] and [effect] are the live positions
	 * ([effect] null while no blast is live), [pending] the aircraft yet to release, [over] true once
	 * every aircraft, bomb and blast of the event is gone.
	 */
	fun update(
		key: K,
		lead: V3?,
		payload: V3?,
		effect: V3?,
		pending: Int,
		over: Boolean,
		leadId: Int = -1,
		payloadId: Int = -1,
		blastId: Long = -1L,
		formationCenter: V3? = null,
	): Step? {
		val e = entries[key] ?: return null
		e.ticks++
		if (payload != null || effect != null) e.released = true
		if (effect != null) {
			if (!e.detonated) {
				e.effectStart = e.ticks
				e.lastDetonationTick = e.ticks
			} else if (blastId >= 0L && blastId != e.lastBlastId) {
				e.lastDetonationTick = e.ticks
			}
			if (blastId >= 0L) e.lastBlastId = blastId
			e.detonated = true
			e.lastEffect = effect
		}
		val sample = SceneSample(
			lead = lead,
			payload = payload,
			effect = effect ?: e.lastEffect,
			released = e.released,
			detonated = e.detonated,
			effectAge = if (e.detonated) e.ticks - e.effectStart else 0,
			pending = pending,
			leadId = leadId,
			payloadId = payloadId,
			blastId = blastId,
			formationCenter = formationCenter,
		)
		val newAnchor = CinematicShots.anchor(e.plan, CinematicShots.phase(e.plan, sample), sample)
		val changed = chunkOf(newAnchor) != chunkOf(e.anchor)
		e.anchor = newAnchor
		if (over) e.doneTicks++ else e.doneTicks = 0
		val holdAfterLastDetonation = !e.detonated || (e.ticks - e.lastDetonationTick) >= CinematicPlanner.TAIL_TICKS
		val finished = (e.doneTicks >= CinematicPlanner.TAIL_TICKS && holdAfterLastDetonation) || e.ticks >= CinematicPlanner.MAX_TICKS
		return Step(sample, newAnchor, changed, finished)
	}

	companion object {
		fun chunkOf(v: V3): Pair<Int, Int> = Math.floorDiv(Math.floor(v.x).toInt(), 16) to Math.floorDiv(Math.floor(v.z).toInt(), 16)
	}
}
