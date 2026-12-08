package dev.realistictnt.core

import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max

/**
 * Pure maths behind the radiation gear: the Geiger counter's direction finder, alarm and stay-time
 * readouts, the pocket dosimeter's thresholds, and the effect of the anti-radiation pills.
 */
object RadiationMath {
	/** Compass sample distance (blocks) for the Geiger's direction finder. */
	const val PROBE_DISTANCE: Double = 24.0

	/** Geiger alarm settings: 0 off, then 1, 10 and 100 mSv/h. Index stored on the item. */
	val ALARM_USVH: DoubleArray = doubleArrayOf(0.0, 1_000.0, 10_000.0, 100_000.0)

	const val DEFAULT_ALARM: Int = 2

	fun nextAlarm(current: Int): Int = (current.coerceIn(0, ALARM_USVH.size - 1) + 1) % ALARM_USVH.size

	/** Alarm threshold in R/h for setting [index], or +inf when the alarm is off. */
	fun alarmRph(index: Int): Double {
		val usv = ALARM_USVH.getOrElse(index) { 0.0 }
		if (usv <= 0.0) return Double.POSITIVE_INFINITY
		return usv / (FalloutMath.SV_PER_ROENTGEN * 1.0e6)
	}

	fun microSvPerHour(rph: Double): Double = (rph + FalloutMath.BACKGROUND_RPH) * FalloutMath.SV_PER_ROENTGEN * 1.0e6

	/**
	 * Where to walk. [samples] are dose rates at the 8 compass points (N, NE, E, SE, S, SW, W, NW) around
	 * the player and [here] the rate where they stand. Returns (cleanest index, hottest index), each -1
	 * when the field is flat there (less than 15 % difference), so the counter does not point at noise.
	 */
	fun directions(here: Double, samples: DoubleArray): Pair<Int, Int> {
		if (samples.size != 8) return -1 to -1
		var lo = 0
		var hi = 0
		for (i in 1 until 8) {
			if (samples[i] < samples[lo]) lo = i
			if (samples[i] > samples[hi]) hi = i
		}
		val ref = max(here, 1.0e-6)
		val clean = if (samples[lo] < here * 0.85 && here > 1.0e-4) lo else -1
		val hot = if (samples[hi] > ref * 1.15 && samples[hi] > 1.0e-4) hi else -1
		return clean to hot
	}

	/** Compass heading (degrees, 0 = north, 90 = east) of direction index [i] (0..7). */
	fun headingOf(i: Int): Double = (i.coerceIn(0, 7) * 45.0)

	/** Offset (dx, dz) of compass point [i] at [distance] blocks. North is -Z. */
	fun offset(i: Int, distance: Double): Pair<Double, Double> {
		val rad = Math.toRadians(headingOf(i))
		return kotlin.math.sin(rad) * distance to -kotlin.math.cos(rad) * distance
	}

	/**
	 * Ticks until the accumulated dose climbs from [currentSv] to [targetSv] while standing in [rph]
	 * (body repair [repairSvPerTick] subtracted). Null when it never gets there; 0 when already past.
	 */
	fun ticksToDose(currentSv: Double, targetSv: Double, rph: Double, repairSvPerTick: Double = FalloutMath.REPAIR_SV_PER_TICK): Long? {
		if (currentSv >= targetSv) return 0L
		val gainPerTick = FalloutMath.svPerHour(rph) / FalloutMath.TICKS_PER_HOUR - repairSvPerTick
		if (gainPerTick <= 0.0) return null
		val t = (targetSv - currentSv) / gainPerTick
		return if (t > 1.0e12) null else kotlin.math.ceil(t).toLong()
	}

	/** Next sickness threshold above [doseSv] (Sv), or null past the last one. */
	fun nextStageDose(doseSv: Double): Double? = STAGE_DOSES.firstOrNull { it > doseSv }

	val STAGE_DOSES: DoubleArray = doubleArrayOf(0.4, 1.0, 2.0, 4.0, 8.0)

	/**
	 * Earliest wait (ticks, from now) after which [rateIn] (rate after a wait) falls to [thresholdRph]
	 * or below; null if not within [maxTicks]. Fallout only decays once it is on the ground, so the
	 * rate is treated as non-increasing: doubling search, then bisection.
	 */
	fun ticksUntilBelow(thresholdRph: Double, maxTicks: Long, rateIn: (Long) -> Double): Long? {
		if (rateIn(0L) <= thresholdRph) return 0L
		var hi = 100L
		while (hi < maxTicks && rateIn(hi) > thresholdRph) hi *= 2
		if (hi >= maxTicks) {
			hi = maxTicks
			if (rateIn(hi) > thresholdRph) return null
		}
		var lo = hi / 2
		while (hi - lo > 20L) {
			val mid = (lo + hi) / 2
			if (rateIn(mid) > thresholdRph) lo = mid else hi = mid
		}
		return hi
	}

	/** Short game-time string: 45s, 12min, 3.5h, 2.0d (20 ticks = 1 s; 1000 ticks = 1 game hour). */
	fun formatTicks(ticks: Long): String {
		val s = ticks / 20.0
		return when {
			s < 60.0 -> String.format(java.util.Locale.ROOT, "%.0fs", s)
			s < 3600.0 -> String.format(java.util.Locale.ROOT, "%.0fmin", s / 60.0)
			ticks < 24_000L * 2 -> String.format(java.util.Locale.ROOT, "%.1fh", ticks / FalloutMath.TICKS_PER_HOUR)
			else -> String.format(java.util.Locale.ROOT, "%.1fd", ticks / 24_000.0)
		}
	}

	/**
	 * Position (0..1) of a dose rate on the Geiger's log dial, which spans 0.1 µSv/h to 10 Sv/h
	 * (8 decades).
	 */
	fun dialFraction(rph: Double): Double {
		val usv = microSvPerHour(rph)
		return ((log10(max(usv, 0.1)) + 1.0) / 8.0).coerceIn(0.0, 1.0)
	}

	/** Trend of a smoothed rate: +1 rising, -1 falling, 0 steady (within ±10 %). */
	fun trend(previous: Double, current: Double): Int {
		val a = max(previous, 1.0e-9)
		val r = ln(max(current, 1.0e-9) / a)
		return when {
			r > 0.0953 -> 1
			r < -0.1054 -> -1
			else -> 0
		}
	}

	// ---- Pocket dosimeter ----

	/** Dosimeter alert levels (Sv). Crossing one warns the wearer. */
	val DOSIMETER_ALERTS: DoubleArray = doubleArrayOf(0.01, 0.1, 0.4, 1.0, 2.0, 4.0, 8.0)

	/** Highest alert crossed going from [before] to [after], or null. */
	fun crossedAlert(before: Double, after: Double): Double? =
		DOSIMETER_ALERTS.lastOrNull { before < it && after >= it }

	// ---- Pills ----

	/**
	 * Potassium iodide: fills the thyroid with stable iodine so it stops taking up radioiodine.
	 * Gameplay guess: that internal share is modelled as a quarter of the dose from fresh fallout.
	 */
	const val IODINE_DOSE_FACTOR: Double = 0.75
	const val IODINE_TICKS: Long = 24_000L

	/** Prussian blue: binds caesium in the gut so the body sheds dose faster (guess: x5 repair). */
	const val PRUSSIAN_REPAIR_FACTOR: Double = 5.0
	const val PRUSSIAN_TICKS: Long = 12_000L

	/** Dose multiplier with iodine active. Radioiodine (8-day half-life) only matters in young fallout. */
	fun iodineFactor(active: Boolean, falloutAgeTicks: Long): Double {
		if (!active) return 1.0
		// I-131 share fades over about 30 game days.
		val fade = (falloutAgeTicks.toDouble() / (30.0 * 24_000.0)).coerceIn(0.0, 1.0)
		return IODINE_DOSE_FACTOR + (1.0 - IODINE_DOSE_FACTOR) * fade
	}

	fun repairFactor(prussianActive: Boolean): Double = if (prussianActive) PRUSSIAN_REPAIR_FACTOR else 1.0
}
