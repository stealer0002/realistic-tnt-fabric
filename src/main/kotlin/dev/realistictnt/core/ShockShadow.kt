package dev.realistictnt.core

import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Shock shadow: hills, ridges and buildings between the blast and a point shield that point from the shock front.
 *
 * For every azimuth bin a ray is marched outward over the surface heights and keeps a "shadow line"
 * `H(r) = max(h(r), H(r - 1) - drop)`: the height the front was forced up to by the obstacles it crossed. Behind an
 * obstacle the line sinks again by [drop] blocks per block (the front diffracts back down), so a 20-block ridge
 * shields roughly 40 blocks of ground behind it, deepest right behind the crest, and one-block terrain noise
 * vanishes within two blocks. An airburst front comes down from above, so the line also sinks at least as fast as
 * the line of sight from the burst.
 *
 * A block is judged against the line two blocks closer to the blast, so a wall never shadows itself. The
 * attenuation is applied to the push/overpressure of whatever the front reaches there.
 *
 * Pure Kotlin: the world is read only through [heightAt], which returns the surface height (first free Y) of a
 * column or [UNKNOWN] when it is not loaded. Rays are marched lazily, and the history of every ray is kept so the
 * answer does not depend on the order the passes ask in.
 */
class ShockShadowField(
	val cx: Double,
	val cy: Double,
	val cz: Double,
	/** Radius where obstacles start to count (the crater and its rim never shadow the land behind them). */
	val startRadius: Int,
	/** No shadow is computed past this radius (attenuation 1). */
	val maxRadius: Int,
	private val heightAt: (Int, Int) -> Int,
) {
	val bins: Int = binsFor(maxRadius)
	private val binAngle = 2.0 * PI / bins
	private val cosBin = DoubleArray(bins) { cos((it + 0.5) * binAngle) }
	private val sinBin = DoubleArray(bins) { sin((it + 0.5) * binAngle) }

	/** Quantized shadow line per bin, index = radius. Allocated on the first march of the bin. */
	private val rays = arrayOfNulls<ShortArray>(bins)
	private val marched = IntArray(bins) { -1 }

	/** Bin the prewarm pass resumes from when it ran out of time. */
	private var prewarmCursor = 0

	/** Total columns sampled so far (debug/perf). */
	var samples: Long = 0
		private set

	/** Attenuation (0 < f <= 1) of the shock reaching the block whose bottom is at [y], in column ([x], [z]). */
	fun factor(x: Int, y: Int, z: Int): Double = attenuation(depth(x + 0.5, y.toDouble(), z + 0.5))

	/** Attenuation for a point (entities). */
	fun factorAt(x: Double, y: Double, z: Double): Double = attenuation(depth(x, y, z))

	/** How many blocks [y] sits below the incoming shadow line at (x, z). <= 0 means fully exposed. */
	fun depth(x: Double, y: Double, z: Double): Double {
		val dx = x - cx
		val dz = z - cz
		val r = sqrt(dx * dx + dz * dz)
		val ri = floor(r).toInt()
		val sampleR = ri - 2
		if (sampleR <= startRadius || ri > maxRadius) return 0.0
		val bin = binOf(dx, dz)
		ensure(bin, sampleR)
		val raw = rays[bin]!![sampleR]
		if (raw == NONE) return 0.0
		val h = raw / Q
		val line = h - 2.0 * dropAt(h, sampleR)
		return line - y
	}

	/**
	 * Marches every ray out to [toRadius] (ahead of the destruction front, so obstacles are read before the
	 * front knocks them down). Stops at [deadlineNs] and resumes on the next call. Returns true when done.
	 */
	fun prewarm(toRadius: Int, deadlineNs: Long = Long.MAX_VALUE, nanoTime: () -> Long = System::nanoTime): Boolean {
		val target = min(toRadius, maxRadius)
		if (target <= startRadius) return true
		var checked = 0
		while (checked < bins) {
			val bin = prewarmCursor
			if (marched[bin] < target) {
				if ((checked and 7) == 0 && nanoTime() >= deadlineNs) return false
				ensure(bin, target)
			}
			prewarmCursor = (prewarmCursor + 1) % bins
			checked++
		}
		return true
	}

	fun marchedTo(bin: Int): Int = marched[bin]

	private fun binOf(dx: Double, dz: Double): Int {
		var a = atan2(dz, dx)
		if (a < 0) a += 2.0 * PI
		return min(bins - 1, (a / binAngle).toInt())
	}

	private fun dropAt(line: Double, r: Int): Double =
		max(BASE_DROP, (cy - line) / max(r, 1).toDouble())

	private fun ensure(bin: Int, r: Int) {
		val to = min(r, maxRadius)
		var at = marched[bin]
		if (at >= to) return
		val ray = rays[bin] ?: ShortArray(maxRadius + 1) { NONE }.also { rays[bin] = it }
		if (at < startRadius) {
			at = startRadius - 1
		}
		var line = if (at >= startRadius && ray[at] != NONE) ray[at] / Q else Double.NEGATIVE_INFINITY
		val c = cosBin[bin]
		val s = sinBin[bin]
		var step = at + 1
		while (step <= to) {
			val x = floor(cx + step * c).toInt()
			val z = floor(cz + step * s).toInt()
			val h = heightAt(x, z)
			samples++
			val sunk = if (line == Double.NEGATIVE_INFINITY) line else line - dropAt(line, step)
			line = if (h == UNKNOWN) sunk else max(h.toDouble(), sunk)
			ray[step] = if (line == Double.NEGATIVE_INFINITY || line < MIN_Y) NONE else quantize(line)
			step++
		}
		marched[bin] = to
	}

	companion object {
		const val UNKNOWN: Int = Int.MIN_VALUE

		/** Blocks the shadow line sinks per block behind an obstacle (about 27 degrees of diffraction). */
		const val BASE_DROP: Double = 0.5

		/** Shadow depth that does not count yet (terrain noise, slabs, fences). */
		const val TOLERANCE: Double = 1.5

		/** Blocks of shadow depth over which the overpressure falls by a factor e. */
		const val DECAY: Double = 7.0

		/** Least share of the shock that still diffracts into the deepest shadow. */
		const val FLOOR: Double = 0.2

		/** Largest radius a field is ever built for (memory: bins * radius shorts). */
		const val MAX_FIELD_RADIUS: Int = 1536

		private const val Q: Double = 8.0
		private const val NONE: Short = Short.MIN_VALUE
		private const val MIN_Y: Double = -4000.0

		private fun quantize(v: Double): Short = (v * Q).toInt().coerceIn(-32767, 32767).toShort()

		fun binsFor(maxRadius: Int): Int {
			val wanted = ceil(2.0 * PI * max(maxRadius, 1) / 2.0).toInt()
			var b = 256
			while (b < wanted && b < 2048) b = b shl 1
			return b
		}

		/** Overpressure share that reaches a point [depth] blocks under the shadow line. */
		fun attenuation(depth: Double): Double {
			val d = depth - TOLERANCE
			if (d <= 0.0) return 1.0
			return max(FLOOR, exp(-d / DECAY))
		}
	}
}
