package dev.realistictnt.core

import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Wind at one moment: [dirX]/[dirZ] is the unit vector the wind blows TOWARDS, [speed] is in blocks per second.
 */
data class Wind(val dirX: Double, val dirZ: Double, val speed: Double) {
	/** Compass heading the wind blows towards, in degrees: 0 = north (-Z), 90 = east (+X). */
	fun headingDeg(): Double {
		val deg = atan2(dirX, -dirZ) * 180.0 / PI
		return if (deg < 0.0) deg + 360.0 else deg
	}
}

/**
 * Global wind of a dimension. Deterministic from the world seed and the game time, so every server
 * restart and every client agree without saving anything. Direction wanders slowly (a full swing takes
 * in-game days), speed breathes between calm and a stiff breeze, and rain makes it gustier.
 */
object WindMath {
	const val MIN_SPEED: Double = 1.5
	const val MAX_SPEED: Double = 11.0

	fun at(seed: Long, gameTime: Long, raining: Boolean): Wind {
		val h = mix(seed)
		val base = unit(h) * 2.0 * PI
		val p1 = unit(mix(h + 1)) * 2.0 * PI
		val p2 = unit(mix(h + 2)) * 2.0 * PI
		val p3 = unit(mix(h + 3)) * 2.0 * PI
		val p4 = unit(mix(h + 4)) * 2.0 * PI
		val t = gameTime.toDouble()
		val angle = base +
			1.1 * sin(2.0 * PI * t / 72_000.0 + p1) +
			0.35 * sin(2.0 * PI * t / 8_900.0 + p2)
		var speed = 4.5 + 2.5 * sin(2.0 * PI * t / 31_000.0 + p3) + 1.2 * sin(2.0 * PI * t / 3_700.0 + p4)
		if (raining) speed *= 1.4
		speed = speed.coerceIn(MIN_SPEED, MAX_SPEED)
		return Wind(cos(angle), sin(angle), speed)
	}

	private fun mix(v: Long): Long {
		var z = v + -0x61c8864680b583ebL
		z = (z xor (z ushr 30)) * -0x40a7b892e31b1a47L
		z = (z xor (z ushr 27)) * -0x6b2fb644ecceee15L
		return z xor (z ushr 31)
	}

	private fun unit(v: Long): Double = (v ushr 11).toDouble() / (1L shl 53).toDouble()
}

/**
 * One parcel of the radioactive cloud. Parcels start together in the stabilised cloud and split up
 * because each one rides a different altitude: heavy particles ([lambda] short) rain out close to
 * ground zero, fine ones travel far. [angleOffset] and [speedFactor] model the wind shear between
 * those altitudes, which is what fans the plume out into the classic cigar shape.
 *
 * [activity] is what is still airborne, in the same unit the field stores (R/h at H+1 summed over chunks).
 */
class FalloutPuff(
	var x: Double,
	var z: Double,
	var traveled: Double,
	var activity: Double,
	val lambda: Double,
	val angleOffset: Double,
	val speedFactor: Double,
	val sigma0: Double,
	var ageTicks: Long = 0L,
) {
	/** Horizontal spread (Gaussian sigma) in blocks: grows with the distance flown. */
	val sigma: Double get() = sigma0 + FalloutMath.SPREAD_PER_BLOCK * traveled

	fun alive(): Boolean = activity > FalloutMath.MIN_PUFF_ACTIVITY && traveled < FalloutMath.PUFF_MAX_LAMBDAS * lambda
}

/**
 * One nuclear detonation's fallout: where it went off, when, and how much each chunk received.
 * [cells] maps a chunk key ([FalloutMath.chunkKey]) to the H+1 dose rate in R/h laid on that chunk.
 */
class FalloutEvent(
	val id: Long,
	val x: Double,
	val z: Double,
	val detonationTick: Long,
	val megatons: Double,
	val cells: HashMap<Long, Float> = HashMap(),
	val puffs: MutableList<FalloutPuff> = mutableListOf(),
) {
	fun deposit(chunkX: Int, chunkZ: Int, r1: Double) {
		if (r1 <= 0.0 || !r1.isFinite()) return
		val k = FalloutMath.chunkKey(chunkX, chunkZ)
		cells[k] = ((cells[k] ?: 0f) + r1.toFloat()).coerceAtMost(FalloutMath.MAX_CELL_R1)
	}

	fun ageTicks(now: Long): Long = now - detonationTick

	fun active(): Boolean = puffs.isNotEmpty()
}

/**
 * Pure fallout physics: source strength, how the cloud splits into puffs, how a puff drifts and rains
 * out onto chunks, and how the deposit decays. All radiation numbers are in roentgen per hour (R/h)
 * at H+1, the unit civil-defence fallout maps use.
 *
 * Time: one in-game hour is 1000 ticks (50 s of real time). That compression is what makes a 10 Mt
 * plume reach its far end ~10 game hours after the shot, roughly like the real thing.
 */
object FalloutMath {
	const val TICKS_PER_HOUR: Double = 1000.0

	/** Dose rates are never extrapolated before H+0.25 (t^-1.2 explodes near zero). */
	const val MIN_DECAY_HOURS: Double = 0.25

	/** Way–Wigner exponent of the t^-1.2 decay law (the "7-10 rule"). */
	const val DECAY_EXPONENT: Double = 1.2

	/** A chunk below this (R/h, now) counts as clean and is dropped. Roughly 10x natural background. */
	const val CLEAN_RATE: Double = 0.0002

	/** Number of parcels the cloud is split into. */
	const val PUFF_COUNT: Int = 16

	/** Puffs move every this many ticks (2 s); each one on its own tick so the cost spreads out. */
	const val STEP_TICKS: Int = 40

	/** Share of the activity that falls straight back near ground zero (stem and base surge). */
	const val LOCAL_SHARE: Double = 0.18

	/** Sigma growth per block flown. */
	const val SPREAD_PER_BLOCK: Double = 0.07

	/** A puff is spent after flying this many of its deposition lengths. */
	const val PUFF_MAX_LAMBDAS: Double = 3.5

	const val MIN_PUFF_ACTIVITY: Double = 1.0

	/** Deposits reach this far from the puff centre, in sigmas. */
	const val FOOTPRINT_SIGMAS: Double = 2.2

	/** Total wind shear across the puff stack, in radians (about 28 degrees). */
	const val SHEAR_RAD: Double = 0.5

	/** Cap per chunk, so stacked bombs cannot overflow anything. */
	const val MAX_CELL_R1: Float = 1.0e6f

	/** H+1 R/h summed over chunks, per megaton of fully ground-coupled fission yield. */
	const val STRENGTH_PER_MT: Double = 2.0e5

	/** Puffs younger than this rain out as black rain (soot + fallout washed down), older ones as dry ash. */
	const val BLACK_RAIN_TICKS: Long = 4_800L

	/**
	 * A puff that has laid all its activity down keeps drifting as a visible cloud (black rain, then ash)
	 * until it is this old. Without it the rain stopped the minute the heavy puffs settled.
	 */
	const val PUFF_LINGER_TICKS: Long = 18_000L

	/** Least visible intensity of a cloud overhead, so a spent or airburst cloud still rains. */
	const val PRECIP_FLOOR: Double = 0.45

	/** The rain and ash fall wider than the fallout deposit (in sigmas of the deposit). */
	const val PRECIP_SPREAD: Double = 1.5

	/** One roentgen per hour is about 0.01 Sv/h of whole-body gamma dose. */
	const val SV_PER_ROENTGEN: Double = 0.0096

	/** Natural background, in R/h (~0.1 µSv/h). */
	const val BACKGROUND_RPH: Double = 1.0e-5

	fun chunkKey(chunkX: Int, chunkZ: Int): Long =
		(chunkX.toLong() and 0xFFFF_FFFFL) or ((chunkZ.toLong() and 0xFFFF_FFFFL) shl 32)

	fun chunkXOf(key: Long): Int = key.toInt()

	fun chunkZOf(key: Long): Int = (key ushr 32).toInt()

	fun megatonsOf(yieldTnt: Float): Double = yieldTnt.toDouble() / 1.0e9

	/** Factor of the H+1 dose rate left after [ageTicks]: (t / 1 h)^-1.2, clamped at H+0.25. */
	fun decay(ageTicks: Long): Double {
		val hours = max(MIN_DECAY_HOURS, ageTicks.toDouble() / TICKS_PER_HOUR)
		return hours.pow(-DECAY_EXPONENT)
	}

	/**
	 * How much of the bomb debris mixes with soil. A surface burst sucks the ground into the fireball
	 * (full fallout); a high airburst whose fireball never touches the ground leaves almost no local
	 * fallout. Linear between [GROUND_COUPLED_HOB] and [CLEAN_AIRBURST_HOB].
	 */
	fun groundFactor(heightAboveGround: Double): Double {
		if (!heightAboveGround.isFinite()) return 1.0
		val hob = max(0.0, heightAboveGround)
		if (hob <= GROUND_COUPLED_HOB) return 1.0
		if (hob >= CLEAN_AIRBURST_HOB) return MIN_GROUND_FACTOR
		val t = (hob - GROUND_COUPLED_HOB) / (CLEAN_AIRBURST_HOB - GROUND_COUPLED_HOB)
		return 1.0 + (MIN_GROUND_FACTOR - 1.0) * t
	}

	const val GROUND_COUPLED_HOB: Double = 20.0
	const val CLEAN_AIRBURST_HOB: Double = 120.0
	const val MIN_GROUND_FACTOR: Double = 0.08

	/** Downwind length (blocks) of the significant plume: ~2.6 km for 10 Mt, ~1.2 km for 1 Mt. */
	fun plumeLength(megatons: Double): Double = (1200.0 * cbrt(max(megatons, 1.0e-6))).coerceIn(150.0, 4000.0)

	/** Radius (blocks) of the stabilised cloud the puffs start from. */
	fun cloudRadius(megatons: Double): Double = (35.0 + 55.0 * cbrt(max(megatons, 1.0e-6))).coerceIn(30.0, 400.0)

	fun sourceStrength(megatons: Double, groundFactor: Double): Double =
		STRENGTH_PER_MT * max(0.0, megatons) * groundFactor.coerceIn(0.0, 1.0)

	/**
	 * Builds the event for a shot at ([x], [z]): lays the local (stem) share around ground zero at
	 * once and returns the event with its puffs ready to drift.
	 */
	fun detonate(id: Long, x: Double, z: Double, tick: Long, megatons: Double, groundFactor: Double): FalloutEvent {
		val event = FalloutEvent(id, x, z, tick, megatons)
		val q = sourceStrength(megatons, groundFactor)
		if (q <= 0.0) return event
		val length = plumeLength(megatons)
		val cloud = cloudRadius(megatons)
		depositGaussian(x, z, cloud * 0.6, q * LOCAL_SHARE) { cx, cz, v -> event.deposit(cx, cz, v) }
		val perPuff = q * (1.0 - LOCAL_SHARE) / PUFF_COUNT
		for (i in 0 until PUFF_COUNT) {
			val f = i.toDouble() / (PUFF_COUNT - 1).toDouble()
			// Heavy (low, short-lived) to fine (high, long-range) particles; lengths grow geometrically.
			val lambda = length * 0.035 * (0.32 / 0.035).pow(f)
			event.puffs.add(
				FalloutPuff(
					x = x,
					z = z,
					traveled = 0.0,
					activity = perPuff,
					lambda = lambda,
					angleOffset = (f - 0.5) * SHEAR_RAD,
					speedFactor = 0.75 + 0.55 * f,
					sigma0 = cloud * (0.45 + 0.35 * f),
				)
			)
		}
		return event
	}

	/**
	 * Moves [puff] with [wind] for [dtSeconds] and rains out the share it loses on the way onto the
	 * chunks under it. Returns false once the puff is spent (its remaining activity is laid down).
	 */
	fun stepPuff(puff: FalloutPuff, wind: Wind, dtSeconds: Double, deposit: (Int, Int, Double) -> Unit): Boolean {
		val ca = cos(puff.angleOffset)
		val sa = sin(puff.angleOffset)
		val dx = wind.dirX * ca - wind.dirZ * sa
		val dz = wind.dirX * sa + wind.dirZ * ca
		val move = wind.speed * puff.speedFactor * dtSeconds
		val midX = puff.x + dx * move * 0.5
		val midZ = puff.z + dz * move * 0.5
		puff.x += dx * move
		puff.z += dz * move
		puff.traveled += move
		puff.ageTicks += (dtSeconds * 20.0).toLong()
		val lost = puff.activity * (1.0 - exp(-move / puff.lambda))
		val spent = !puff.alive() || puff.activity - lost <= MIN_PUFF_ACTIVITY
		val amount = if (spent) puff.activity else lost
		puff.activity -= amount
		depositGaussian(midX, midZ, puff.sigma, amount, deposit)
		return !spent
	}

	/**
	 * Spreads [amount] over the chunks within [FOOTPRINT_SIGMAS] sigmas of ([x], [z]) with Gaussian
	 * weights that sum to one, so the total deposited is exactly [amount].
	 */
	fun depositGaussian(x: Double, z: Double, sigma: Double, amount: Double, deposit: (Int, Int, Double) -> Unit) {
		if (amount <= 0.0) return
		val s = max(sigma, 8.0)
		val reach = s * FOOTPRINT_SIGMAS
		val minCx = floor((x - reach) / 16.0).toInt()
		val maxCx = floor((x + reach) / 16.0).toInt()
		val minCz = floor((z - reach) / 16.0).toInt()
		val maxCz = floor((z + reach) / 16.0).toInt()
		val inv2s2 = 1.0 / (2.0 * s * s)
		val reach2 = reach * reach
		var total = 0.0
		for (cx in minCx..maxCx) {
			for (cz in minCz..maxCz) {
				val ddx = cx * 16.0 + 8.0 - x
				val ddz = cz * 16.0 + 8.0 - z
				val d2 = ddx * ddx + ddz * ddz
				if (d2 <= reach2) total += exp(-d2 * inv2s2)
			}
		}
		if (total <= 0.0) {
			deposit(floor(x / 16.0).toInt(), floor(z / 16.0).toInt(), amount)
			return
		}
		val scale = amount / total
		for (cx in minCx..maxCx) {
			for (cz in minCz..maxCz) {
				val ddx = cx * 16.0 + 8.0 - x
				val ddz = cz * 16.0 + 8.0 - z
				val d2 = ddx * ddx + ddz * ddz
				if (d2 <= reach2) deposit(cx, cz, exp(-d2 * inv2s2) * scale)
			}
		}
	}

	/**
	 * Fraction of the outdoor dose that reaches someone at [y] with [skyVisible], given the surface
	 * height [surfaceY] of their column. Mirrors civil-defence protection factors: open ground 1,
	 * inside a building ~1/4, a basement or tunnel ~1/50.
	 */
	fun shielding(y: Double, surfaceY: Int, skyVisible: Boolean): Double {
		if (skyVisible) return 1.0
		val depth = surfaceY - y
		return when {
			depth >= 8.0 -> 0.02
			depth >= 3.0 -> 0.08
			else -> 0.25
		}
	}

	fun svPerHour(rph: Double): Double = rph * SV_PER_ROENTGEN

	/** Dose (Sv) gained over [ticks] at [rph] R/h. Game hours, see [TICKS_PER_HOUR]. */
	fun doseOver(rph: Double, ticks: Int): Double = svPerHour(rph) * ticks / TICKS_PER_HOUR

	/** Body repair: Sv shed per tick (about 0.3 Sv per in-game day). */
	const val REPAIR_SV_PER_TICK: Double = 0.3 / 24_000.0

	/** Radiation sickness stage for an accumulated whole-body [doseSv]. */
	fun sicknessStage(doseSv: Double): Int = when {
		doseSv >= 8.0 -> 5
		doseSv >= 4.0 -> 4
		doseSv >= 2.0 -> 3
		doseSv >= 1.0 -> 2
		doseSv >= 0.4 -> 1
		else -> 0
	}

	/** Geiger counts per minute for a dose rate (SBM-20-like tube, ~150 CPM per µSv/h, plus cosmic). */
	fun cpm(rph: Double): Double = (rph + BACKGROUND_RPH) * SV_PER_ROENTGEN * 1.0e6 * 150.0

	/** A real tube chokes above this; the counter shows OVERLOAD. */
	const val GEIGER_SATURATION_CPM: Double = 600_000.0

	/** Human-readable dose rate: µSv/h, mSv/h or Sv/h. */
	fun formatRate(rph: Double): String {
		val usv = (rph + BACKGROUND_RPH) * SV_PER_ROENTGEN * 1.0e6
		return when {
			usv < 10.0 -> String.format(java.util.Locale.ROOT, "%.2f µSv/h", usv)
			usv < 1000.0 -> String.format(java.util.Locale.ROOT, "%.0f µSv/h", usv)
			usv < 1.0e6 -> String.format(java.util.Locale.ROOT, "%.1f mSv/h", usv / 1000.0)
			else -> String.format(java.util.Locale.ROOT, "%.2f Sv/h", usv / 1.0e6)
		}
	}

	fun formatDose(sv: Double): String = when {
		sv < 0.001 -> String.format(java.util.Locale.ROOT, "%.0f µSv", sv * 1.0e6)
		sv < 1.0 -> String.format(java.util.Locale.ROOT, "%.0f mSv", sv * 1000.0)
		else -> String.format(java.util.Locale.ROOT, "%.2f Sv", sv)
	}

	/** Map tint band of a dose rate (R/h now): 0 none, 1 >0.1, 2 >1, 3 >10, 4 >100, 5 >1000. */
	fun band(rph: Double): Int = when {
		rph >= 1000.0 -> 5
		rph >= 100.0 -> 4
		rph >= 10.0 -> 3
		rph >= 1.0 -> 2
		rph >= 0.1 -> 1
		else -> 0
	}

	/** Gaussian footprint weight of a puff at distance² [d2], 0..1. */
	fun footprint(d2: Double, sigma: Double): Double {
		val s = max(sigma, 8.0)
		return exp(-d2 / (2.0 * s * s))
	}

	/** Visible intensity (0..1) of a puff overhead: how much is still in it relative to when it left. */
	fun puffDensity(puff: FalloutPuff, initialActivity: Double): Double =
		if (initialActivity <= 0.0) 0.0 else min(1.0, sqrt(puff.activity / initialActivity) * 1.4)
}

/**
 * All fallout of one dimension: the events, their deposits, and the puffs still in the air.
 * Pure data and maths; the server keeps one per level and saves it.
 */
class FalloutField {
	val events: MutableList<FalloutEvent> = mutableListOf()
	var nextId: Long = 1L

	fun isEmpty(): Boolean = events.isEmpty()

	fun add(event: FalloutEvent) {
		while (events.size >= MAX_EVENTS) events.removeAt(0)
		events.add(event)
		if (event.id >= nextId) nextId = event.id + 1
	}

	/** Current dose rate (R/h) of chunk [key] at [now]. */
	fun chunkRate(key: Long, now: Long): Double {
		var sum = 0.0
		for (e in events) {
			val r1 = e.cells[key] ?: continue
			sum += r1 * FalloutMath.decay(e.ageTicks(now))
		}
		return sum
	}

	/** Dose rate (R/h) at block position ([x], [z]), bilinear between chunk centres so borders do not jump. */
	fun rateAt(x: Double, z: Double, now: Long): Double {
		if (events.isEmpty()) return 0.0
		val fx = x / 16.0 - 0.5
		val fz = z / 16.0 - 0.5
		val cx = floor(fx).toInt()
		val cz = floor(fz).toInt()
		val tx = fx - cx
		val tz = fz - cz
		val a = chunkRate(FalloutMath.chunkKey(cx, cz), now)
		val b = chunkRate(FalloutMath.chunkKey(cx + 1, cz), now)
		val c = chunkRate(FalloutMath.chunkKey(cx, cz + 1), now)
		val d = chunkRate(FalloutMath.chunkKey(cx + 1, cz + 1), now)
		return (a * (1 - tx) + b * tx) * (1 - tz) + (c * (1 - tx) + d * tx) * tz
	}

	/**
	 * Advances the puffs that are due this tick. Puff i of an event moves on ticks where
	 * (tick + i * STEP_TICKS / PUFF_COUNT) % STEP_TICKS == 0, so a cloud never moves all at once.
	 * Returns true when anything changed.
	 */
	fun tick(now: Long, wind: Wind): Boolean {
		var changed = false
		val dt = FalloutMath.STEP_TICKS / 20.0
		for (e in events) {
			if (e.puffs.isEmpty()) continue
			val it = e.puffs.iterator()
			var i = 0
			while (it.hasNext()) {
				val puff = it.next()
				val phase = (i * FalloutMath.STEP_TICKS / FalloutMath.PUFF_COUNT) % FalloutMath.STEP_TICKS
				i++
				if (Math.floorMod(now - e.detonationTick + phase, FalloutMath.STEP_TICKS.toLong()) != 0L) continue
				val alive = FalloutMath.stepPuff(puff, wind, dt) { cx, cz, v -> e.deposit(cx, cz, v) }
				changed = true
				// A spent puff keeps drifting as a cloud (rain, then ash) until it is old enough.
				if (!alive && puff.ageTicks >= FalloutMath.PUFF_LINGER_TICKS) it.remove()
			}
		}
		return changed
	}

	/** Age (ticks) of the youngest event, or Long.MAX_VALUE when there is none. */
	fun youngestAge(now: Long): Long = events.minOfOrNull { it.ageTicks(now) } ?: Long.MAX_VALUE

	/** Drops chunks (and whole events) that have decayed below [FalloutMath.CLEAN_RATE]. */
	fun prune(now: Long): Boolean {
		var changed = false
		val it = events.iterator()
		while (it.hasNext()) {
			val e = it.next()
			if (e.puffs.isNotEmpty()) continue
			val decay = FalloutMath.decay(e.ageTicks(now))
			val threshold = FalloutMath.CLEAN_RATE / decay
			if (e.cells.values.removeIf { it < threshold }) changed = true
			if (e.cells.isEmpty()) {
				it.remove()
				changed = true
			}
		}
		return changed
	}

	/** Every chunk within [radius] blocks of ([x], [z]) whose current rate is at least [minRate], as key to R/h. */
	fun hotChunks(x: Double, z: Double, radius: Double, now: Long, minRate: Double, limit: Int): Map<Long, Float> {
		val out = HashMap<Long, Float>()
		val r2 = radius * radius
		for (e in events) {
			val decay = FalloutMath.decay(e.ageTicks(now))
			for ((k, r1) in e.cells) {
				val v = r1 * decay
				val dx = FalloutMath.chunkXOf(k) * 16.0 + 8.0 - x
				val dz = FalloutMath.chunkZOf(k) * 16.0 + 8.0 - z
				if (dx * dx + dz * dz > r2) continue
				out[k] = ((out[k] ?: 0f) + v.toFloat())
			}
		}
		if (out.isEmpty()) return out
		val filtered = out.filterValues { it >= minRate }
		if (filtered.size <= limit) return filtered
		return filtered.entries.sortedByDescending { it.value }.take(limit).associate { it.key to it.value }
	}

	/**
	 * Plume overhead at ([x], [z]): (black rain 0..1, dry ash 0..1). Young puffs wash down as black
	 * rain, older ones sift down as grey ash.
	 */
	fun precipitationAt(x: Double, z: Double): Pair<Double, Double> {
		var rain = 0.0
		var ash = 0.0
		for (e in events) {
			if (e.puffs.isEmpty()) continue
			val initial = FalloutMath.sourceStrength(e.megatons, 1.0) * (1.0 - FalloutMath.LOCAL_SHARE) / FalloutMath.PUFF_COUNT
			for (p in e.puffs) {
				val dx = p.x - x
				val dz = p.z - z
				val w = FalloutMath.footprint(dx * dx + dz * dz, p.sigma * FalloutMath.PRECIP_SPREAD)
				if (w < 0.02) continue
				val v = w * max(FalloutMath.PRECIP_FLOOR, FalloutMath.puffDensity(p, initial))
				if (p.ageTicks < FalloutMath.BLACK_RAIN_TICKS) rain = max(rain, v) else ash = max(ash, v)
			}
		}
		return rain.coerceIn(0.0, 1.0) to ash.coerceIn(0.0, 1.0)
	}

	companion object {
		const val MAX_EVENTS: Int = 24
	}
}
