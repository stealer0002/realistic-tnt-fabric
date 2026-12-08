package dev.realistictnt.core

import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Pure math behind the mod's fire: wind-blown embers (spotting), the heat that builds up where lots of
 * blocks burn at once, and the firestorm that heat turns into.
 *
 * Real wildfires and city fires spread mostly downwind, by embers carried ahead of the front, and when
 * enough of an area burns at once the rising column sucks air in from every side (Hamburg 1943,
 * Hiroshima 1945): a firestorm. Here "heat" is a decaying count of blocks consumed per chunk.
 */
object FireMath {
	/** Wind below this (blocks/s) carries no embers. */
	const val SPOT_MIN_WIND = 2.0

	/** Chance per fire tick of throwing an ember at the strongest wind. */
	const val SPOT_MAX_CHANCE = 0.35

	/** Farthest an ember flies, in blocks. */
	const val SPOT_MAX_DISTANCE = 6

	/** Heat decays by 1/e in this many ticks (30 s). */
	const val HEAT_TAU_TICKS = 600.0

	/** Heat summed over a 3x3 chunk area that turns it into a firestorm. */
	const val FIRESTORM_HEAT = 90.0

	/** Heat a single chunk needs before it can be the core of a firestorm. */
	const val FIRESTORM_CORE_HEAT = 18.0

	/** Firestorms throw this many times more embers, in every direction. */
	const val FIRESTORM_SPOT_FACTOR = 3.0

	/** Chance a burnt log is left standing as a charred log instead of vanishing. */
	const val CHAR_LOG_CHANCE = 0.55

	/** Chance burnt planks are left as charred planks. */
	const val CHAR_PLANKS_CHANCE = 0.3

	/** Chance per fire tick that a burning block puffs black smoke. */
	const val SMOKE_CHANCE = 0.18

	/** Chance per fire tick of an ember throw for a wind of [speed] blocks/s. */
	fun spotChance(speed: Double): Double {
		val t = ((speed - SPOT_MIN_WIND) / (WindMath.MAX_SPEED - SPOT_MIN_WIND)).coerceIn(0.0, 1.0)
		return SPOT_MAX_CHANCE * t
	}

	/** How far an ember flies for a wind of [speed], with [roll] in [0, 1). Always at least 2 blocks. */
	fun spotDistance(speed: Double, roll: Double): Int {
		val reach = 2.0 + (SPOT_MAX_DISTANCE - 2.0) * (speed / WindMath.MAX_SPEED).coerceIn(0.0, 1.0)
		return (2.0 + (reach - 2.0) * roll).roundToInt().coerceIn(2, SPOT_MAX_DISTANCE)
	}

	/**
	 * Block offset (dx, dz) an ember lands at: [distance] blocks along the wind, spread by up to
	 * +-30 degrees with [jitter] in [-1, 1].
	 */
	fun downwind(wind: Wind, distance: Int, jitter: Double): IntArray {
		val a = jitter.coerceIn(-1.0, 1.0) * Math.toRadians(30.0)
		val dx = wind.dirX * cos(a) - wind.dirZ * sin(a)
		val dz = wind.dirX * sin(a) + wind.dirZ * cos(a)
		return intArrayOf(floor(dx * distance + 0.5).toInt(), floor(dz * distance + 0.5).toInt())
	}

	/** Heat [heat] recorded at [then] decayed to [now]. */
	fun decay(heat: Double, then: Long, now: Long): Double {
		val dt = (now - then).coerceAtLeast(0L).toDouble()
		return heat * exp(-dt / HEAT_TAU_TICKS)
	}

	/** Whether a chunk with [coreHeat] inside an area of [areaHeat] (3x3 chunks) is a firestorm. */
	fun isFirestorm(coreHeat: Double, areaHeat: Double): Boolean =
		coreHeat >= FIRESTORM_CORE_HEAT && areaHeat >= FIRESTORM_HEAT

	/** Inflow wind speed (blocks/tick) towards a firestorm's core at [distance] blocks, out to [reach]. */
	fun inflow(distance: Double, reach: Double): Double {
		if (distance >= reach || reach <= 0.0) return 0.0
		val t = 1.0 - distance / reach
		return 0.06 * t
	}
}

/** Decaying heat per chunk. Not saved: a firestorm burns out long before anyone restarts. */
class FireHeatMap {
	private val heat = HashMap<Long, Double>()
	private val stamp = HashMap<Long, Long>()

	val size: Int get() = heat.size

	fun add(cx: Int, cz: Int, now: Long, amount: Double = 1.0) {
		val k = key(cx, cz)
		heat[k] = at(k, now) + amount
		stamp[k] = now
	}

	fun heatAt(cx: Int, cz: Int, now: Long): Double = at(key(cx, cz), now)

	fun areaHeat(cx: Int, cz: Int, now: Long): Double {
		var sum = 0.0
		for (dx in -1..1) for (dz in -1..1) sum += heatAt(cx + dx, cz + dz, now)
		return sum
	}

	fun isFirestorm(cx: Int, cz: Int, now: Long): Boolean {
		val core = heatAt(cx, cz, now)
		if (core < FireMath.FIRESTORM_CORE_HEAT) return false
		return FireMath.isFirestorm(core, areaHeat(cx, cz, now))
	}

	/** Chunks currently burning as firestorm cores, as (cx, cz) pairs. */
	fun firestorms(now: Long): List<IntArray> {
		val out = ArrayList<IntArray>()
		for (k in heat.keys) {
			val cx = (k shr 32).toInt()
			val cz = k.toInt()
			if (isFirestorm(cx, cz, now)) out += intArrayOf(cx, cz)
		}
		return out
	}

	/** Drops chunks whose heat has faded below [floor]. */
	fun prune(now: Long, floor: Double = 0.05) {
		val it = heat.entries.iterator()
		while (it.hasNext()) {
			val e = it.next()
			if (FireMath.decay(e.value, stamp[e.key] ?: now, now) < floor) {
				stamp.remove(e.key)
				it.remove()
			}
		}
	}

	fun clear() {
		heat.clear()
		stamp.clear()
	}

	private fun at(k: Long, now: Long): Double {
		val h = heat[k] ?: return 0.0
		return FireMath.decay(h, stamp[k] ?: now, now)
	}

	private fun key(cx: Int, cz: Int): Long = (cx.toLong() shl 32) or (cz.toLong() and 0xffffffffL)
}
