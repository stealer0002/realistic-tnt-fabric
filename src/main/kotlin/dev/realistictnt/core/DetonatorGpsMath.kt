package dev.realistictnt.core

import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.sqrt

/** Pure math for the remote detonator's GPS target selection and directional sector calculation. */
object DetonatorGpsMath {
	const val STATE_IDLE: Float = 0.0f
	const val STATE_NO_SIGNAL: Float = 1.0f
	const val STATE_HERE: Float = 2.0f
	const val STATE_DIR_BASE: Float = 3.0f
	const val SECTOR_COUNT: Int = 16
	const val HERE_RADIUS: Double = 3.0

	const val DANGER_IDLE: Float = 0.0f
	const val DANGER_NO_SIGNAL: Float = 1.0f
	const val DANGER_SAFE_SEISMIC: Float = 2.0f
	const val DANGER_CAUTION: Float = 3.0f
	const val DANGER_LETHAL: Float = 4.0f
	const val LETHAL_DAMAGE_THRESHOLD: Float = 20.0f

	private const val TAU: Double = 2.0 * PI

	fun positiveModulo(value: Double, modulus: Double): Double {
		val rem = value % modulus
		return if (rem < 0.0) rem + modulus else rem
	}

	/** Returns the linked block position in [dimension] closest horizontally to ([viewerX], [viewerZ]). */
	fun nearestInDimension(
		links: DetonatorLinks,
		dimension: String,
		viewerX: Double,
		viewerZ: Double,
	): Int3? {
		val list = links.positionsIn(dimension)
		if (list.isEmpty()) return null
		var best = list[0]
		var bestDistSq = horizontalDistSq(viewerX, viewerZ, best)
		for (i in 1 until list.size) {
			val candidate = list[i]
			val distSq = horizontalDistSq(viewerX, viewerZ, candidate)
			if (distSq < bestDistSq) {
				best = candidate
				bestDistSq = distSq
			}
		}
		return best
	}

	fun horizontalDistSq(viewerX: Double, viewerZ: Double, target: Int3): Double {
		val dx = (target.x.toDouble() + 0.5) - viewerX
		val dz = (target.z.toDouble() + 0.5) - viewerZ
		return dx * dx + dz * dz
	}

	/**
	 * Computes the normalized bearing [0.0, 1.0) clockwise from the viewer's forward direction:
	 * 0.0 = straight ahead, 0.25 = right, 0.50 = behind, 0.75 = left (matching Minecraft's yaw & CompassAngleState).
	 */
	fun relativeAngleNormalized(
		viewerX: Double,
		viewerZ: Double,
		viewerYawDeg: Float,
		target: Int3,
	): Double {
		val dx = (target.x.toDouble() + 0.5) - viewerX
		val dz = (target.z.toDouble() + 0.5) - viewerZ
		val angleToTarget = atan2(dz, dx) / TAU
		val viewerRot = positiveModulo(viewerYawDeg.toDouble() / 360.0, 1.0)
		return positiveModulo(angleToTarget - viewerRot + 0.75, 1.0)
	}

	/** Maps a normalized bearing in [0.0, 1.0) to one of 16 clockwise sectors (0 = ahead, 4 = right, 8 = back, 12 = left). */
	fun directionSector(normalizedAngle: Double): Int {
		val shifted = positiveModulo(normalizedAngle + (1.0 / (SECTOR_COUNT * 2.0)), 1.0)
		return floor(shifted * SECTOR_COUNT.toDouble()).toInt() and (SECTOR_COUNT - 1)
	}

	/**
	 * Computes the discrete `RangeSelectItemModel` value (`scale = 1.0`) representing the detonator GPS screen:
	 * `0` = unlinked idle, `1` = linked in other dimension (no signal), `2` = on target, `3..18` = 16 compass sectors.
	 */
	fun gpsStateValue(
		links: DetonatorLinks,
		dimension: String,
		viewerX: Double,
		viewerZ: Double,
		viewerYawDeg: Float,
	): Float {
		if (links.isEmpty()) return STATE_IDLE
		val target = nearestInDimension(links, dimension, viewerX, viewerZ) ?: return STATE_NO_SIGNAL
		if (horizontalDistSq(viewerX, viewerZ, target) < HERE_RADIUS * HERE_RADIUS) {
			return STATE_HERE
		}
		val angle = relativeAngleNormalized(viewerX, viewerZ, viewerYawDeg, target)
		return STATE_DIR_BASE + directionSector(angle).toFloat()
	}

	/**
	 * Maps 3D distance and linked TNT yield to safety tier for the antenna LED:
	 * lethal (`4.0`), damage + knockback impact (`3.0`), or seismic-only safe distance (`2.0`).
	 */
	fun dangerForTarget(dist3d: Double, yieldTnt: Long): Float {
		val y = yieldTnt.coerceAtLeast(1L).toFloat().coerceAtMost(BlastConstants.MAX_YIELD)
		val size = BlastMath.visualSize(y)
		val crater = BlastMath.craterRadius(y) * 1.1
		val effect = BlastMath.shockEffect(dist3d, y, size)
		return when {
			dist3d <= crater || (effect != null && effect.first >= LETHAL_DAMAGE_THRESHOLD) -> DANGER_LETHAL
			effect != null || (y <= BlastConstants.BIG_YIELD && dist3d <= 8.0) -> DANGER_CAUTION
			else -> DANGER_SAFE_SEISMIC
		}
	}

	/** Returns the highest danger tier among all linked targets in [dimension] for the viewer at ([viewerX], [viewerY], [viewerZ]). */
	fun dangerStateValue(
		links: DetonatorLinks,
		dimension: String,
		viewerX: Double,
		viewerY: Double,
		viewerZ: Double,
	): Float {
		if (links.isEmpty()) return DANGER_IDLE
		val list = links.positionsIn(dimension)
		if (list.isEmpty()) return DANGER_NO_SIGNAL
		var worst = DANGER_SAFE_SEISMIC
		for (pos in list) {
			val dx = (pos.x.toDouble() + 0.5) - viewerX
			val dy = (pos.y.toDouble() + 0.5) - viewerY
			val dz = (pos.z.toDouble() + 0.5) - viewerZ
			val dist3d = sqrt(dx * dx + dy * dy + dz * dz)
			val tier = dangerForTarget(dist3d, links.worthOf(dimension, pos))
			worst = max(worst, tier)
			if (worst >= DANGER_LETHAL) return DANGER_LETHAL
		}
		return worst
	}
}
