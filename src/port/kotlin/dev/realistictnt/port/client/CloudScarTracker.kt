package dev.realistictnt.port.client

import dev.realistictnt.core.BlastConstants
import dev.realistictnt.core.BlastMath
import dev.realistictnt.core.CloudPushMath
import kotlin.math.max
import kotlin.math.min

data class CloudBlastInput(
	val id: Long,
	val dimension: String,
	val originX: Double,
	val originY: Double,
	val originZ: Double,
	val grounded: Boolean,
	val size: Float,
	val ageSecs: Float,
	val front: Float,
)

data class CloudScar(
	val id: Long,
	val dimension: String,
	var originX: Double,
	var originY: Double,
	var originZ: Double,
	var grounded: Boolean,
	var size: Float,
	var ageSecs: Float,
	var front: Float,
	var lastNanos: Long,
) {
	fun lifeSecs(): Float = CloudScarTracker.scarLifeSecs(size)

	fun recovery(): Float = CloudScarTracker.recovery(ageSecs, size)

	fun isExpired(): Boolean = !size.isFinite() || size <= 0.0f || ageSecs >= lifeSecs()
}

data class CloudWaveSlot(
	val active: Boolean,
	val posX: Float,
	val posY: Float,
	val posZ: Float,
	val front: Float,
	val size: Float,
	val recovery: Float,
	val ageSecs: Float,
	val distortion: Float,
) {
	companion object {
		val EMPTY = CloudWaveSlot(
			active = false,
			posX = 0.0f,
			posY = 0.0f,
			posZ = 0.0f,
			front = 0.0f,
			size = 0.0f,
			recovery = 0.0f,
			ageSecs = 0.0f,
			distortion = 0.0f,
		)
	}
}

class CloudWaveSnapshot(val slots: Array<CloudWaveSlot>) {
	fun slot(index: Int): CloudWaveSlot =
		if (index in slots.indices) slots[index] else CloudWaveSlot.EMPTY

	companion object {
		val EMPTY = CloudWaveSnapshot(Array(BlastConstants.WAVE_SLOTS) { CloudWaveSlot.EMPTY })
	}
}

/**
 * Pure-logic persistent cloud scar tracker (no Minecraft client dependencies) that keeps
 * shockwave cloud holes open and dissipating monotonically past the active blast duration.
 */
class CloudScarTracker {
	private data class ScarKey(val id: Long, val dimension: String)

	private val lock = Any()
	private val scars = LinkedHashMap<ScarKey, CloudScar>()

	private var cachedDimension: String? = null
	private var cachedCamX: Double = Double.NaN
	private var cachedCamY: Double = Double.NaN
	private var cachedCamZ: Double = Double.NaN
	private var cachedNowNanos: Long = Long.MIN_VALUE
	private var cachedDistortion: Float = Float.NaN
	private var cachedSnapshot: CloudWaveSnapshot = CloudWaveSnapshot.EMPTY
	private var snapshotDirty: Boolean = true

	fun clear() {
		synchronized(lock) {
			scars.clear()
			invalidateCacheLocked()
		}
	}

	fun clearOtherDimensions(currentDimension: String) {
		synchronized(lock) {
			if (scars.entries.removeIf { it.key.dimension != currentDimension }) {
				invalidateCacheLocked()
			}
		}
	}

	fun shift(deltaNanos: Long) {
		if (deltaNanos <= 0L) return
		synchronized(lock) {
			for (scar in scars.values) {
				scar.lastNanos += deltaNanos
			}
			if (cachedNowNanos != Long.MIN_VALUE) {
				cachedNowNanos += deltaNanos
			}
		}
	}

	fun sync(dimension: String, liveBlasts: List<CloudBlastInput>, nowNanos: Long) {
		synchronized(lock) {
			syncLocked(dimension, liveBlasts, nowNanos)
		}
	}

	fun tick(dimension: String, nowNanos: Long) {
		synchronized(lock) {
			advanceDimensionLocked(dimension, nowNanos, emptySet())
			pruneExpiredLocked(dimension)
		}
	}

	fun hasActiveScars(dimension: String, nowNanos: Long): Boolean {
		synchronized(lock) {
			advanceDimensionLocked(dimension, nowNanos, emptySet())
			pruneExpiredLocked(dimension)
			return scars.values.any { it.dimension == dimension }
		}
	}

	fun activeScars(dimension: String): List<CloudScar> {
		synchronized(lock) {
			return scars.values
				.filter { it.dimension == dimension && !it.isExpired() }
				.sortedByDescending { priorityOf(it) }
				.take(MAX_SLOTS)
				.map { it.copy() }
		}
	}

	fun resolve(
		dimension: String,
		camX: Double,
		camY: Double,
		camZ: Double,
		nowNanos: Long,
		distortion: Float,
		liveBlasts: List<CloudBlastInput>? = null,
	): CloudWaveSnapshot {
		synchronized(lock) {
			if (liveBlasts != null) {
				syncLocked(dimension, liveBlasts, nowNanos)
			} else {
				advanceDimensionLocked(dimension, nowNanos, emptySet())
				pruneExpiredLocked(dimension)
			}

			if (!distortion.isFinite() || distortion <= 0.0f) {
				return CloudWaveSnapshot.EMPTY
			}

			if (!snapshotDirty &&
				cachedDimension == dimension &&
				cachedNowNanos == nowNanos &&
				cachedCamX == camX &&
				cachedCamY == camY &&
				cachedCamZ == camZ &&
				cachedDistortion == distortion
			) {
				return cachedSnapshot
			}

			val active = scars.values
				.asSequence()
				.filter { it.dimension == dimension && !it.isExpired() }
				.sortedByDescending { priorityOf(it) }
				.take(MAX_SLOTS)
				.toList()

			val snapshot = if (active.isEmpty()) {
				CloudWaveSnapshot.EMPTY
			} else {
				val slots = Array(MAX_SLOTS) { index ->
					val scar = active.getOrNull(index)
					if (scar == null) {
						CloudWaveSlot.EMPTY
					} else {
						val yOffset = if (scar.grounded) 0.5 else 0.45 * scar.size.toDouble()
						CloudWaveSlot(
							active = true,
							posX = (scar.originX - camX).toFloat(),
							posY = (scar.originY + yOffset - camY).toFloat(),
							posZ = (scar.originZ - camZ).toFloat(),
							front = scar.front,
							size = scar.size,
							recovery = scar.recovery(),
							ageSecs = scar.ageSecs,
							distortion = distortion,
						)
					}
				}
				CloudWaveSnapshot(slots)
			}

			cachedDimension = dimension
			cachedCamX = camX
			cachedCamY = camY
			cachedCamZ = camZ
			cachedNowNanos = nowNanos
			cachedDistortion = distortion
			cachedSnapshot = snapshot
			snapshotDirty = false
			return snapshot
		}
	}

	private fun syncLocked(dimension: String, liveBlasts: List<CloudBlastInput>, nowNanos: Long) {
		val liveIds = HashSet<Long>()
		for (input in liveBlasts) {
			if (input.dimension != dimension || !input.size.isFinite() || input.size <= 0.0f) continue
			if (!input.ageSecs.isFinite() || input.ageSecs < 0.0f) continue
			val safeFront = if (input.front.isFinite()) max(0.0f, input.front) else 0.0f
			val safeAge = max(0.0f, input.ageSecs)
			liveIds.add(input.id)
			val key = ScarKey(input.id, dimension)
			val existing = scars[key]
			if (existing != null) {
				existing.originX = input.originX
				existing.originY = input.originY
				existing.originZ = input.originZ
				existing.grounded = input.grounded
				existing.size = max(existing.size, input.size)
				existing.ageSecs = max(existing.ageSecs, safeAge)
				existing.front = max(existing.front, safeFront)
				if (nowNanos > existing.lastNanos) {
					existing.lastNanos = nowNanos
				}
			} else {
				scars[key] = CloudScar(
					id = input.id,
					dimension = dimension,
					originX = input.originX,
					originY = input.originY,
					originZ = input.originZ,
					grounded = input.grounded,
					size = input.size,
					ageSecs = safeAge,
					front = safeFront,
					lastNanos = nowNanos,
				)
			}
		}

		advanceDimensionLocked(dimension, nowNanos, liveIds)
		pruneExpiredLocked(dimension)
		enforceCapacityLocked(dimension)
		invalidateCacheLocked()
	}

	private fun advanceDimensionLocked(dimension: String, nowNanos: Long, skipIds: Set<Long>) {
		for ((key, scar) in scars) {
			if (key.dimension != dimension || key.id in skipIds) continue
			val dtNanos = nowNanos - scar.lastNanos
			if (dtNanos <= 0L) continue
			val dt = dtNanos.toFloat() / 1_000_000_000.0f
			scar.ageSecs += dt
			val maxFront = max(scar.size * 7.5f, CloudPushMath.reach(scar.size.toDouble()).toFloat() * 1.05f)
			val advanced = min(maxFront, scar.front + BlastMath.shockSpeed(scar.size) * dt)
			scar.front = max(scar.front, advanced)
			scar.lastNanos = nowNanos
			invalidateCacheLocked()
		}
	}

	private fun pruneExpiredLocked(dimension: String) {
		val removed = scars.entries.removeIf { it.key.dimension == dimension && it.value.isExpired() }
		if (removed) {
			invalidateCacheLocked()
		}
	}

	private fun enforceCapacityLocked(dimension: String) {
		val dimEntries = scars.entries.filter { it.key.dimension == dimension }
		if (dimEntries.size <= MAX_SLOTS) return
		val keep = dimEntries
			.sortedByDescending { priorityOf(it.value) }
			.take(MAX_SLOTS)
			.mapTo(HashSet()) { it.key }
		scars.entries.removeIf { it.key.dimension == dimension && it.key !in keep }
		invalidateCacheLocked()
	}

	private fun priorityOf(scar: CloudScar): Float {
		val life = max(scar.lifeSecs(), 1e-3f)
		val remaining = 1.0f - (scar.ageSecs / life).coerceIn(0.0f, 0.99f)
		return scar.size * max(scar.recovery(), 0.05f) * remaining
	}

	private fun invalidateCacheLocked() {
		snapshotDirty = true
	}

	companion object {
		const val MAX_SLOTS: Int = BlastConstants.WAVE_SLOTS
		const val HOLD_FRACTION: Float = 0.65f

		fun scarLifeSecs(size: Float): Float {
			if (!size.isFinite() || size <= 0.0f) return 0.0f
			return max(45.0f, BlastMath.lifeSecs(size) * 2.2f)
		}

		fun recovery(ageSecs: Float, size: Float): Float {
			if (!ageSecs.isFinite() || ageSecs < 0.0f) return 0.0f
			val life = scarLifeSecs(size)
			if (life <= 0.0f || ageSecs >= life) return 0.0f
			val u = ageSecs / life
			if (u <= HOLD_FRACTION) return 1.0f
			val t = ((u - HOLD_FRACTION) / (1.0f - HOLD_FRACTION)).coerceIn(0.0f, 1.0f)
			val smooth = t * t * (3.0f - 2.0f * t)
			return 1.0f - smooth
		}
	}
}
