package dev.realistictnt.core

import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.floor

/** Pure math for the remote detonator's GPS target selection and directional sector calculation. */
object DetonatorGpsMath {
	const val STATE_IDLE: Float = 0.0f
	const val STATE_NO_SIGNAL: Float = 1.0f
	const val STATE_HERE: Float = 2.0f
	const val STATE_DIR_BASE: Float = 3.0f
	const val SECTOR_COUNT: Int = 16
	const val HERE_RADIUS: Double = 3.0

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
}
