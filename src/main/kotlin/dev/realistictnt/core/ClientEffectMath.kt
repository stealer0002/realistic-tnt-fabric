package dev.realistictnt.core

import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

data class ShownBlast(
	val origin: DoubleArray,
	val age: Float,
	val size: Float,
	val seed: Float,
	val grounded: Boolean,
	/** Claude M17: radius of the visible shock ring (server-synced); negative = derive from age. */
	val front: Float = -1.0f,
	val flashCovered: Boolean = false,
	val thermobaric: Boolean = false,
)

data class SoundCue(
	val sound: String,
	val volume: Float,
	val pitch: Float,
	val delay: Int,
	val inside: Boolean,
)

enum class SoundPhase {
	FLASH,
	GROUND,
	SHOCK,
}

enum class SoundTier(val depthFactor: Float) {
	SMALL(1.25f),
	MEDIUM(1.05f),
	LARGE(0.85f),
	HUGE(0.62f);

	fun depth(): Float = depthFactor

	companion object {
		val FROM = floatArrayOf(0.0f, 4.0f, 64.0f, 4096.0f)
		const val LAST_SPAN = 64.0f

		fun of(yieldTnt: Float): Pair<SoundTier, Float> {
			val y = max(yieldTnt, 1.0f)
			val tiers = entries
			var idx = 0
			for (i in FROM.indices.reversed()) {
				if (y >= FROM[i]) {
					idx = i
					break
				}
			}
			val from = max(FROM[idx], 1.0f)
			val to = if (idx + 1 < FROM.size) FROM[idx + 1] else from * LAST_SPAN
			val within = (ln(y / from) / ln(to / from)).coerceIn(0.0f, 1.0f)
			return tiers[idx] to within
		}
	}
}

enum class PuffKind {
	LAVA,
	FLAME,
	LARGE_SMOKE,
	POOF,
	CAMPFIRE_SIGNAL_SMOKE,
	WHITE_ASH,
	ASH,
	SMOKE,
	DUST_PILLAR,
	BLOCK_CRUMBLE,
	SPLASH,
	CLOUD,
	BUBBLE,
}

data class ParticlePuff(
	val kind: PuffKind,
	val x: Double,
	val y: Double,
	val z: Double,
	val sx: Double,
	val sy: Double,
	val sz: Double,
	val speed: Double,
	val count: Int,
	val blockId: String? = null,
) {
	constructor(
		kind: PuffKind,
		at: DoubleArray,
		spread: DoubleArray,
		speed: Double,
		count: Int,
		blockId: String? = null,
	) : this(kind, at[0], at[1], at[2], spread[0], spread[1], spread[2], speed, count, blockId)
}

object ClientEffectMath {
	private const val TAU_F: Float = (2.0 * PI).toFloat()

	fun slots(shown: List<ShownBlast>): Array<FloatArray> =
		slotsRelative(shown, 0.0, 0.0, 0.0)

	/**
	 * Packs active blasts for the shockwave shader UBO, subtracting camera position in [Double]
	 * precision before converting to [Float] so rings stay centered accurately far from `(0, 0)`.
	 */
	fun slotsRelative(shown: List<ShownBlast>, camX: Double, camY: Double, camZ: Double): Array<FloatArray> {
		val live = shown
			.filter {
				if (it.size <= 0.0f || it.age < 0.0f) return@filter false
				val life = BlastMath.lifeSecs(it.size)
				it.age < life || (it.front >= 0.0f && it.front < BlastMath.shockRange(it.size))
			}
			.sortedByDescending {
				val life = max(BlastMath.lifeSecs(it.size), 1e-3f)
				it.size * (1.0f - (it.age / life).coerceIn(0.0f, 0.99f))
			}
		val out = Array(BlastConstants.WAVE_SLOTS * 2) { FloatArray(4) }
		for ((slot, s) in live.take(BlastConstants.WAVE_SLOTS).withIndex()) {
			out[slot * 2] = floatArrayOf(
				(s.origin[0] - camX).toFloat(),
				(s.origin[1] - camY).toFloat(),
				(s.origin[2] - camZ).toFloat(),
				s.age,
			)
			// w > 0.5 marks the slot live; it carries 1 + the visible shock-front radius (Claude M17).
			val front = if (s.front >= 0.0f) s.front else s.age * BlastMath.shockSpeed(s.size)
			out[slot * 2 + 1] = floatArrayOf(
				s.size,
				s.seed,
				(if (s.grounded) 1.0f else 0.0f) + (if (s.flashCovered) 2.0f else 0.0f) + (if (s.thermobaric) 4.0f else 0.0f),
				1.0f + front,
			)
		}
		return out
	}

	fun yieldOfSize(size: Float): Float =
		(size / BlastConstants.BASE_SIZE).pow(3)

	fun mushroomStrength(size: Float, tuning: Tuning = BlastConfig.get()): Float {
		val minSize = BlastMath.visualSize(tuning.mushroomMinYield)
		val fullSize = BlastMath.visualSize(tuning.mushroomFullYield)
		if (fullSize <= minSize) {
			return if (size >= minSize) 1.0f else 0.0f
		}
		val t = ((size - minSize) / (fullSize - minSize)).coerceIn(0.0f, 1.0f)
		return t * t * (3.0f - 2.0f * t)
	}

	fun soundDelay(dist: Float, size: Float): Int =
		((max(dist, 0.0f) / BlastMath.shockSpeed(size)) * 20.0f)
			.roundToInt()
			.coerceAtMost(1200)

	fun soundPhaseOf(sound: String): SoundPhase = when {
		sound.startsWith("realistic_tnt:blast.flash") -> SoundPhase.FLASH
		sound == "realistic_tnt:blast.ground" -> SoundPhase.GROUND
		else -> SoundPhase.SHOCK
	}

	fun shockArrivalCues(dist: Float, size: Float): List<SoundCue> {
		val air = soundDelay(dist, size)
		return boom(dist, size)
			.filter { soundPhaseOf(it.sound) == SoundPhase.SHOCK }
			.map { it.copy(delay = max(0, it.delay - air)) }
	}

	fun ringing(dist: Float, size: Float): Float? {
		val near = 1.0f - dist / (BlastMath.shockRange(size) * BlastConstants.RINGING)
		return if (near > 0.0f) 0.15f + 0.6f * near else null
	}

	fun muffled(secs: Float, depth: Float, since: Float): Float {
		if (since < 0.0f || since >= secs) return 1.0f
		return 1.0f - depth * (1.0f - since / secs).pow(2)
	}

	fun boom(dist: Float, size: Float): List<SoundCue> {
		val air = soundDelay(dist, size)
		val range = BlastMath.shockRange(size)
		val (tier, within) = SoundTier.of(yieldOfSize(size))
		val pitch = (1.1f - 0.25f * within).coerceIn(0.5f, 2.0f)
		fun reach(reaches: Float): Float = max(range * reaches / 16.0f, 1.0f)
		fun at(delay: Int): Int = delay.coerceIn(0, 1200)

		val cues = mutableListOf<SoundCue>()
		fun addCue(sound: String, volume: Float, p: Float, delay: Int) {
			cues.add(SoundCue(sound, volume, p.coerceIn(0.5f, 2.0f), at(delay), inside = false))
		}

		if (dist < range * BlastConstants.FLASH_HEARD) {
			val flash = when (tier) {
				SoundTier.SMALL -> "realistic_tnt:blast.flash_small"
				SoundTier.HUGE -> "realistic_tnt:blast.flash_huge"
				else -> "realistic_tnt:blast.flash"
			}
			addCue(flash, reach(BlastConstants.FLASH_HEARD), pitch, 0)
		}
		if (tier != SoundTier.SMALL && dist < range * BlastConstants.GROUND_HEARD) {
			addCue(
				"realistic_tnt:blast.ground",
				reach(BlastConstants.GROUND_HEARD),
				pitch * tier.depth(),
				air / BlastConstants.GROUND_SPEEDUP,
			)
		}
		if (dist < range * BlastConstants.CRACK_HEARD) {
			addCue("realistic_tnt:blast.crack", reach(BlastConstants.CRACK_HEARD), pitch, air)
		}
		val boomEvent = if (dist >= range * BlastConstants.NEAR_BOOM) {
			"realistic_tnt:blast.boom_far"
		} else {
			when (tier) {
				SoundTier.SMALL -> "realistic_tnt:blast.boom_small"
				SoundTier.MEDIUM -> "realistic_tnt:blast.boom_medium"
				SoundTier.LARGE -> "realistic_tnt:blast.boom_large"
				SoundTier.HUGE -> "realistic_tnt:blast.boom_huge"
			}
		}
		val farPitch = if (dist >= range * BlastConstants.NEAR_BOOM) tier.depth() else 1.0f
		addCue(boomEvent, reach(BlastConstants.BOOM_HEARD), pitch * farPitch, air)

		when (tier) {
			SoundTier.SMALL -> {}
			SoundTier.HUGE -> addCue("realistic_tnt:blast.rumble_huge", reach(BlastConstants.BOOM_HEARD), pitch, air + 8)
			else -> addCue("realistic_tnt:blast.rumble", reach(BlastConstants.BOOM_HEARD), pitch * tier.depth(), air + 6)
		}
		if (tier == SoundTier.HUGE && dist < range * BlastConstants.WIND_HEARD) {
			addCue("realistic_tnt:blast.wind", reach(BlastConstants.WIND_HEARD), pitch, air + 20)
		}
		if (dist < range * BlastConstants.DEBRIS_HEARD) {
			addCue("realistic_tnt:blast.debris", reach(BlastConstants.DEBRIS_HEARD), 1.0f, air + 18)
		}
		val loud = ringing(dist, size)
		if (loud != null) {
			cues.add(
				SoundCue(
					sound = "realistic_tnt:blast.ringing",
					volume = loud,
					pitch = 1.0f,
					delay = at(air + 2),
					inside = true,
				)
			)
		}
		return cues
	}

	/**
	 * Camera shake. With [front] >= 0 (Claude M17) the shock jolt arrives when the visible ring reaches the
	 * camera, so the shake lands together with the ring and the real destruction.
	 */
	fun shakeStrength(size: Float, dist: Float, age: Float, front: Float = -1.0f): Float {
		if (size <= 0.0f || age < 0.0f || age >= BlastMath.lifeSecs(size)) return 0.0f
		val dRatio = dist / (size * 5.0f)
		val amp = (size / 4.5f).coerceIn(0.5f, 6.0f) / (1.0f + dRatio * dRatio)
		val jolt = 0.25f * exp(-age * 10.0f)
		val speed = BlastMath.shockSpeed(size)
		val since = if (front >= 0.0f) (front - dist) / speed else age - dist / speed
		val wave = if (since >= 0.0f) {
			min(since / 0.05f, 1.0f) * exp(-since * 6.0f)
		} else {
			0.0f
		}
		return amp * (jolt + wave)
	}

	fun vanillaBoomOf(pitch: Float, dist: Double, size: Float, age: Float): Boolean =
		pitch > BlastConstants.BOOM_PITCH + 0.03f &&
			dist <= size.toDouble() + 2.0 &&
			age >= 0.0f &&
			age < 1.5f

	fun wobble(age: Float, hz: Float, phase: Float): Float {
		val t = age * TAU_F * hz
		return 0.6f * sin(t + phase) + 0.4f * sin(t * 1.73f + phase * 2.1f)
	}

	fun burst(center: DoubleArray, power: Float, size: Float): List<ParticlePuff> {
		val p = power.toDouble()
		val above = doubleArrayOf(center[0], center[1] + 0.5, center[2])
		return listOf(
			ParticlePuff(PuffKind.LAVA, center, doubleArrayOf(p * 0.25, 0.3, p * 0.25), 0.0, 8 + (size * 2.0f).toInt()),
			ParticlePuff(PuffKind.FLAME, center, doubleArrayOf(p * 0.3, p * 0.3, p * 0.3), 0.18, 30),
			ParticlePuff(PuffKind.LARGE_SMOKE, above, doubleArrayOf(p * 0.45, p * 0.3, p * 0.45), 0.1, 40),
			ParticlePuff(PuffKind.POOF, above, doubleArrayOf(p * 0.4, p * 0.25, p * 0.4), 0.22, 20),
		)
	}

	fun plume(
		ticks: Int,
		base: DoubleArray,
		power: Float,
		size: Float,
		tuning: Tuning = BlastConfig.get(),
	): List<ParticlePuff> {
		val t = (ticks.toDouble() / BlastMath.timeScale(size).toDouble()).roundToInt()
		val secs = t.toDouble() / 20.0
		val s = size.toDouble()
		val p = max(power.toDouble(), 2.0)
		val x = base[0]
		val y = base[1]
		val z = base[2]
		val cap = s * (0.4 + 1.5 * (1.0 - exp(-secs / 1.6)))
		val wide = s * 1.05 * (1.0 + 0.06 * secs)
		val m = mushroomStrength(size, tuning).toDouble()
		val out = mutableListOf<ParticlePuff>()
		if (m > 0.0 && t <= 70) {
			val stemCount = ceil(2.0 * m).toInt()
			if (stemCount > 0) {
				out.add(ParticlePuff(PuffKind.CAMPFIRE_SIGNAL_SMOKE, x, y + cap * 0.5, z, s * 0.12, cap * 0.5, s * 0.12, 0.01, stemCount))
			}
		}
		if (t <= 60 && t % 2 == 0) {
			out.add(ParticlePuff(PuffKind.LARGE_SMOKE, x, y + 0.5, z, p * 0.5, 0.5, p * 0.5, 0.03, 4))
		}
		if (m > 0.0 && t in 12..200 && t % 3 == 0) {
			val count = ceil(5.0 * (1.0 - t.toDouble() / 200.0) * m).toInt()
			if (count > 0) {
				out.add(ParticlePuff(PuffKind.LARGE_SMOKE, x, y + cap, z, wide * 0.45, wide * 0.3, wide * 0.45, 0.02, count))
			}
		}
		if (m > 0.0 && t in 16 until 200 && t % 5 == 0) {
			val count = ceil(8.0 * m).toInt()
			if (count > 0) {
				out.add(ParticlePuff(PuffKind.WHITE_ASH, x, y + s * 1.5, z, s * 1.6, s * 0.8, s * 1.6, 0.0, count))
			}
		}
		if (m > 0.0 && t in 20 until 200 && t % 7 == 0) {
			val count = ceil(6.0 * m).toInt()
			if (count > 0) {
				out.add(ParticlePuff(PuffKind.ASH, x, y + s * 1.2, z, s * 1.4, s * 0.8, s * 1.4, 0.0, count))
			}
		}
		if (t <= 100 && t % 10 == 5) {
			out.add(ParticlePuff(PuffKind.LAVA, x, y + 0.3, z, p * 0.35, 0.1, p * 0.35, 0.0, 1))
		}
		return out
	}

	fun dustRingRadius(size: Float, secs: Double): Double {
		val scaled = max(secs, 0.0) / BlastMath.timeScale(size).toDouble()
		return size.toDouble() * (0.5 + 2.2 * (1.0 - exp(-scaled / 0.7)))
	}

}
