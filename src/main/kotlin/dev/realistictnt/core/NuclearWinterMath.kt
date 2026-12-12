package dev.realistictnt.core

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Claude M32: the long life of a big mushroom cloud (it stays in the sky for minutes and drifts with the
 * wind) and the nuclear winter that big bombs leave behind (darker sky, falling ash, snow and ice).
 * Pure math, shared by the server and the client, so it can be unit tested.
 */
object NuclearWinterMath {
	/** Ticks per in-game day. */
	const val DAY_TICKS: Double = 24000.0

	/**
	 * Wind at the height of a mushroom cap, in blocks per second, as (x, z).
	 *
	 * The wind only depends on the world's game time and weather, both of which the client already knows,
	 * so every player sees the same cloud drift the same way without any extra packet. The direction turns
	 * slowly over the day and the speed breathes between [WIND_MIN_SPEED] and [WIND_MAX_SPEED]. Rain makes it
	 * stronger and a thunderstorm stronger still.
	 */
	fun windAt(gameTicks: Double, rain: Float = 0.0f, thunder: Float = 0.0f, out: DoubleArray = DoubleArray(2)): DoubleArray {
		val day = gameTicks / DAY_TICKS
		val angle = 0.6 + 2.0 * PI * 0.37 * day + 1.1 * sin(2.0 * PI * day * 0.83 + 1.3) + 0.45 * sin(2.0 * PI * day * 3.1)
		val breathe = 0.5 + 0.3 * sin(2.0 * PI * day * 1.7 + 0.4) + 0.2 * sin(2.0 * PI * day * 5.3 + 2.1)
		val calm = WIND_MIN_SPEED + (WIND_MAX_SPEED - WIND_MIN_SPEED) * breathe.coerceIn(0.0, 1.0)
		val storm = 1.0 + 0.6 * rain.coerceIn(0.0f, 1.0f) + 0.9 * thunder.coerceIn(0.0f, 1.0f)
		val speed = calm * storm
		out[0] = cos(angle) * speed
		out[1] = sin(angle) * speed
		return out
	}

	const val WIND_MIN_SPEED: Double = 0.35
	const val WIND_MAX_SPEED: Double = 1.25

	/**
	 * How much of the wind the cloud feels at [timeNorm] (age divided by the blast's time scale): nothing
	 * while the fireball is still rising on its own, all of it once the cap has climbed into the wind.
	 */
	fun windExposure(timeNorm: Float): Float {
		val x = ((timeNorm - 1.5f) / 8.5f).coerceIn(0.0f, 1.0f)
		return x * x * (3.0f - 2.0f * x)
	}

	/**
	 * Seconds the mushroom cloud stays in the sky after the blast's own effects ([BlastMath.lifeSecs]) end.
	 * Zero for blasts too small to make a mushroom. A full mushroom gets [Tuning.cloudLingerSecs]; bigger
	 * ones linger a little longer (up to 1.6x for city killers), small ones less.
	 */
	fun lingerSecs(size: Float, tuning: Tuning = BlastConfig.get()): Float {
		if (tuning.cloudLingerSecs <= 0.0f) return 0.0f
		val m = ClientEffectMath.mushroomStrength(size, tuning)
		if (m <= 0.0f) return 0.0f
		val fullSize = max(BlastMath.visualSize(tuning.mushroomFullYield, tuning), 1.0f)
		val octaves = (ln(max(size / fullSize, 1e-3f).toDouble()) / ln(2.0)).toFloat()
		val bigger = (0.6f + 0.3f * octaves).coerceIn(0.6f, 1.6f)
		return tuning.cloudLingerSecs * m * bigger
	}

	/** Total seconds the cloud is drawn: the blast's own life plus [lingerSecs]. */
	fun cloudLifeSecs(size: Float, tuning: Tuning = BlastConfig.get()): Float =
		BlastMath.lifeSecs(size) + lingerSecs(size, tuning)

	/**
	 * Share of the sky the soot of [burned] blocks lost to fire covers, from 0 to 1. Each burnt block
	 * darkens what the ones before it left clear, so [Tuning.winterSootBlocks] blocks bring the sky to
	 * about 63% and three times that to 95%. Historically the soot comes from burning cities (firestorms),
	 * not from the yield: the 1950s tests of hundreds of megatons over ocean and desert brought no winter.
	 */
	fun sootDose(burned: Int, tuning: Tuning = BlastConfig.get()): Float {
		if (!tuning.nuclearWinter || burned <= 0 || tuning.winterSootBlocks <= 0.0f) return 0.0f
		return (1.0 - exp(-burned.toDouble() / tuning.winterSootBlocks.toDouble())).toFloat()
	}

	/** Burnt blocks of soot one flammable surface column set alight by a thermal pulse stands for. */
	const val FUEL_PER_COLUMN: Double = 3.0

	/** Soot does not add linearly: a second bomb darkens what the first one left clear. */
	fun combine(current: Float, dose: Float): Float {
		val c = current.coerceIn(0.0f, 1.0f)
		val d = dose.coerceIn(0.0f, 1.0f)
		return 1.0f - (1.0f - c) * (1.0f - d)
	}

	/**
	 * Soot a new bomb of [dose] adds to the climbing soot ([pending]), given the winter already in the sky
	 * ([intensity]): the sky ends up at `combine(intensity + pending, dose)`.
	 */
	fun addDose(intensity: Float, pending: Float, dose: Float): Float {
		val now = (intensity + pending).coerceIn(0.0f, 1.0f)
		return (combine(now, dose) - intensity).coerceAtLeast(pending)
	}

	/**
	 * Soot still climbing into the stratosphere ([pending]) feeds the winter ([intensity]) over a few
	 * minutes, so the sky darkens while the cloud spreads instead of in one frame; the winter then washes
	 * out with a half-life of [halfLifeDays] in-game days. Returns the new (intensity, pending).
	 */
	fun step(intensity: Float, pending: Float, ticks: Int, halfLifeDays: Float): FloatArray {
		if (ticks <= 0) return floatArrayOf(intensity, pending)
		val rise = 1.0f - exp(-ticks.toDouble() / ONSET_TICKS).toFloat()
		val moved = pending * rise
		var i = min(1.0f, intensity + moved)
		val p = pending - moved
		if (halfLifeDays > 0.0f) {
			val keep = exp(-ln(2.0) * ticks.toDouble() / (halfLifeDays.toDouble() * DAY_TICKS)).toFloat()
			i *= keep
		}
		if (i < 1e-4f) i = 0.0f
		return floatArrayOf(i.coerceIn(0.0f, 1.0f), if (p < 1e-4f) 0.0f else p)
	}

	/** Time constant, in ticks, of the soot rising into the upper sky (about 2.5 minutes). */
	const val ONSET_TICKS: Double = 3000.0

	/** Below this the winter has no effect at all (and the post pass is skipped). */
	const val VISIBLE: Float = 0.02f

	/** How much sunlight the soot lets through (1 = clear sky, 0.06 at the darkest winter). */
	fun sunlight(intensity: Float): Float = 1.0f - 0.94f * intensity.coerceIn(0.0f, 1.0f)

	/** Surface columns per player per second that get a chance at frost, dying plants and snow. */
	fun frostColumns(intensity: Float): Int =
		if (intensity < FROST_FROM) 0 else min(160, (intensity * 150.0f).toInt() + 4)

	/** Snow layers the winter can pile up on the ground (up to knee deep). */
	fun maxSnowLayers(intensity: Float): Int =
		if (intensity < FROST_FROM) 0 else (1 + ((intensity - FROST_FROM) / (1.0f - FROST_FROM) * 7.0f).toInt()).coerceIn(1, 8)

	const val FROST_FROM: Float = 0.08f

	/** Winter where plants under the open sky start to die (leaves drop, grass turns to dirt). */
	const val DIEBACK_FROM: Float = 0.2f

	/** Chance that a living plant on a frosted column dies this time. */
	fun diebackChance(intensity: Float): Float =
		if (intensity < DIEBACK_FROM) 0.0f else (0.15f + 0.85f * (intensity - DIEBACK_FROM) / (1.0f - DIEBACK_FROM)).coerceIn(0.0f, 1.0f)

	/** Winter where exposed players start to freeze. */
	const val FREEZE_FROM: Float = 0.15f

	/**
	 * Frozen ticks an exposed player gains per tick, after the 2 per tick vanilla thaws out of powder snow.
	 * Zero below [FREEZE_FROM]; 8 per tick (fully frozen in about 7 s) at the darkest winter.
	 */
	fun chillPerTick(intensity: Float): Float =
		if (intensity < FREEZE_FROM) 0.0f else 8.0f * ((intensity - FREEZE_FROM) / (1.0f - FREEZE_FROM)).coerceIn(0.0f, 1.0f)

	/**
	 * Health a fully frozen, exposed player loses per second on top of vanilla's freeze damage (which leather
	 * armour switches off). Up to 2 per second, so a bare player out in the darkest winter dies in under a
	 * minute. Each leather piece takes off a fifth; [warm] (a fire nearby) stops it.
	 */
	fun frostbitePerSecond(intensity: Float, leatherPieces: Int, warm: Boolean): Float {
		if (warm || intensity < FREEZE_FROM) return 0.0f
		val cold = ((intensity - FREEZE_FROM) / (1.0f - FREEZE_FROM)).coerceIn(0.0f, 1.0f)
		return 2.0f * cold * (1.0f - 0.2f * leatherPieces.coerceIn(0, 4))
	}

	/** Food exhaustion per second an exposed player burns just to stay warm (4 is one hunger point). */
	fun hungerPerSecond(intensity: Float): Float =
		if (intensity < FREEZE_FROM) 0.0f else 1.2f * intensity.coerceIn(0.0f, 1.0f)

	/** Winter where the sun is too weak to burn zombies and skeletons. */
	const val SUNLESS_FROM: Float = 0.35f

	/** Ash and snow particles per client tick around the camera. */
	fun ashPerTick(intensity: Float): Int =
		if (intensity < VISIBLE) 0 else (intensity * 70.0f).toInt() + 2
}
