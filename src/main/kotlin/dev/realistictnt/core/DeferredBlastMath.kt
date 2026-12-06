package dev.realistictnt.core

import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

object DeferredBlastMath {
	const val PASS_CARVE: Int = 1 shl 0
	const val PASS_SCORCH: Int = 1 shl 1
	const val PASS_RIM: Int = 1 shl 2
	const val PASS_LIFT: Int = 1 shl 3
	const val PASS_IGNITE: Int = 1 shl 4
	const val PASS_ALL: Int = PASS_CARVE or PASS_SCORCH or PASS_RIM or PASS_LIFT or PASS_IGNITE

	private const val MASK_BITS: Int = 5
	private const val MASK_MOD: Long = 0x1FL

	/**
	 * Conservative horizontal Euclidean distance bounds `[minDist, maxDist]`
	 * between the blast center `(cx, cz)` and all column centers `(x + 0.5, z + 0.5)`
	 * inside chunk `(chunkX, chunkZ)`.
	 */
	fun chunkDistanceBounds(cx: Double, cz: Double, chunkX: Int, chunkZ: Int): Pair<Double, Double> {
		val minX = (chunkX shl 4).toDouble()
		val maxX = ((chunkX shl 4) + 16).toDouble()
		val minZ = (chunkZ shl 4).toDouble()
		val maxZ = ((chunkZ shl 4) + 16).toDouble()

		val nearX = cx.coerceIn(minX, maxX)
		val nearZ = cz.coerceIn(minZ, maxZ)
		val ndx = cx - nearX
		val ndz = cz - nearZ
		val minDist = sqrt(ndx * ndx + ndz * ndz)

		val fdx = max(cx - minX, maxX - cx)
		val fdz = max(cz - minZ, maxZ - cz)
		val maxDist = sqrt(fdx * fdx + fdz * fdz)
		return minDist to maxDist
	}

	fun applicableMask(
		minDist: Double,
		maxDist: Double,
		radius: Double,
		yieldTnt: Float,
		scorch: Boolean,
		fire: Boolean,
		liftYield: Float,
		liftTo: Double,
		fireTo: Double,
		tuning: Tuning = BlastConfig.get(),
		noCrater: Boolean = false,
	): Int {
		val maxDestruction = tuning.destructionMaxRadius.toDouble()
		val surfaceStart = BlastMath.surfacePassStart(radius, noCrater)
		val scorchTo = min(radius * 1.7, maxDestruction)
		val rimTo = min(radius * BlastConstants.RIM_REACH, maxDestruction)
		val cappedLiftTo = min(liftTo, maxDestruction)
		val cappedFireTo = min(fireTo, maxDestruction)
		var mask = 0
		if (minDist <= radius * 1.1) {
			mask = mask or PASS_CARVE
		}
		if (scorch && scorchTo > surfaceStart && minDist <= scorchTo && maxDist >= surfaceStart) {
			mask = mask or PASS_SCORCH
		}
		if (BlastMath.rimPeak(radius) > 0.0 &&
			rimTo > radius * BlastConstants.RIM_START &&
			minDist <= rimTo &&
			maxDist >= radius * BlastConstants.RIM_START
		) {
			mask = mask or PASS_RIM
		}
		if (yieldTnt >= liftYield &&
			cappedLiftTo > surfaceStart &&
			minDist <= cappedLiftTo &&
			maxDist >= surfaceStart
		) {
			mask = mask or PASS_LIFT
		}
		if (fire &&
			yieldTnt >= BlastConstants.FIRE_YIELD &&
			cappedFireTo > radius * 0.9 &&
			minDist <= cappedFireTo &&
			maxDist >= radius * 0.9
		) {
			mask = mask or PASS_IGNITE
		}
		return mask
	}

	fun maxReach(
		radius: Double,
		yieldTnt: Float,
		scorch: Boolean,
		fire: Boolean,
		liftYield: Float,
		liftTo: Double,
		fireTo: Double,
		tuning: Tuning = BlastConfig.get(),
	): Double {
		val maxDestruction = tuning.destructionMaxRadius.toDouble()
		var reach = radius * 1.1
		if (scorch) {
			reach = max(reach, min(radius * 1.7, maxDestruction))
		}
		if (BlastMath.rimPeak(radius) > 0.0) {
			reach = max(reach, min(radius * BlastConstants.RIM_REACH, maxDestruction))
		}
		if (yieldTnt >= liftYield) {
			reach = max(reach, min(liftTo, maxDestruction))
		}
		if (fire && yieldTnt >= BlastConstants.FIRE_YIELD) {
			reach = max(reach, min(fireTo, maxDestruction))
		}
		return reach
	}

	fun packAppliedEntry(uid: Long, mask: Int): Long =
		(uid shl MASK_BITS) or (mask.toLong() and MASK_MOD)

	fun unpackUid(entry: Long): Long = entry ushr MASK_BITS

	fun unpackMask(entry: Long): Int = (entry and MASK_MOD).toInt()

	fun getAppliedMask(entries: List<Long>, uid: Long): Int {
		for (entry in entries) {
			if (unpackUid(entry) == uid) {
				return unpackMask(entry)
			}
		}
		return 0
	}

	fun mergeAppliedEntries(existing: List<Long>, uid: Long, addMask: Int): List<Long> {
		val cleanAdd = addMask and PASS_ALL
		if (cleanAdd == 0) return existing
		for (i in existing.indices) {
			val entry = existing[i]
			if (unpackUid(entry) == uid) {
				val prevMask = unpackMask(entry)
				val combined = prevMask or cleanAdd
				if (combined == prevMask) return existing
				val copy = existing.toMutableList()
				copy[i] = packAppliedEntry(uid, combined)
				return copy
			}
		}
		val copy = existing.toMutableList()
		copy.add(packAppliedEntry(uid, cleanAdd))
		return copy
	}
}
