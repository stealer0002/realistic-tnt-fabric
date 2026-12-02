package dev.realistictnt.core

import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Kotlin mirror of the cloud push shared by vanilla `clouds.vsh` (`wavePush`), the Iris pack patch
 * (`_rtntApplyWave` in `IrisCloudShaderPatcher`) and the unpatched-pack fallback (`packCloudOffset`
 * in `shockwave.fsh`). Everything scales linearly with the blast's visual size `s`, and distance is
 * the true 3D distance from the blast center, so a cloud deck 128 blocks up is only touched by
 * blasts whose shock actually reaches that high. Noise terms are taken at their mean (turb = 0.5).
 */
object CloudPushMath {
	const val REACH_PER_SIZE: Double = 6.0
	const val HOLE_FRACTION: Double = 0.52
	const val SOFT_EDGE_PER_SIZE: Double = 0.42
	const val PUSH_PER_SIZE: Double = 0.42
	const val OUTWARD_SCALE_PER_SIZE: Double = 0.85

	fun reach(s: Double): Double = s * REACH_PER_SIZE

	fun coast(s: Double, ageSecs: Double): Double = 1.0 - exp(-max(ageSecs, 0.0) / max(4.0, sqrt(s) * 1.1))

	/** 3D radius of the cleared core. */
	fun holeRadius(s: Double, front: Double, ageSecs: Double): Double =
		min(front * 0.82, reach(s) * HOLE_FRACTION * (0.68 + 0.32 * coast(s, ageSecs)))

	fun softEdge(s: Double): Double = max(1.0, s * SOFT_EDGE_PER_SIZE)

	fun pushPeak(s: Double): Double = s * PUSH_PER_SIZE

	/** Fraction of cloud density removed at 3D distance [dist], full recovery and distortion 1. */
	fun clearAmount(s: Double, front: Double, ageSecs: Double, dist: Double): Double {
		val reach = reach(s)
		if (front - dist <= 0.0 || dist >= reach) return 0.0
		val hole = holeRadius(s, front, ageSecs)
		val soft = softEdge(s)
		val holeMask = 1.0 - smoothstep(hole - soft, hole + soft, dist)
		val outerBand = smoothstep(hole * 0.65, hole + soft, dist) * (1.0 - smoothstep(reach * 0.72, reach, dist))
		val wispy = outerBand * (0.28 + 0.55 * coast(s, ageSecs)).coerceIn(0.0, 0.85) * smoothstep(0.28, 0.82, 0.5)
		return ((holeMask * 0.96 + wispy * 0.72)).coerceIn(0.0, 1.0)
	}

	/** Horizontal outward displacement in blocks at 3D distance [dist], full recovery and distortion 1. */
	fun push(s: Double, front: Double, dist: Double): Double {
		val reach = reach(s)
		val behind = front - dist
		if (behind <= 0.0 || dist >= reach) return 0.0
		val outward = 1.0 - exp(-behind / max(1.0, s * OUTWARD_SCALE_PER_SIZE))
		val radialEnv = 1.0 - smoothstep(0.55 * reach, reach, dist)
		return pushPeak(s) * radialEnv * outward
	}

	private fun smoothstep(e0: Double, e1: Double, x: Double): Double {
		if (e1 <= e0) return if (x < e0) 0.0 else 1.0
		val t = ((x - e0) / (e1 - e0)).coerceIn(0.0, 1.0)
		return t * t * (3.0 - 2.0 * t)
	}
}
