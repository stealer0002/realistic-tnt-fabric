package dev.realistictnt.core

import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

object TsunamiMath {
	fun peakHeight(yieldTnt: Float, maxHeight: Int = BlastConstants.TSUNAMI_MAX_HEIGHT): Double {
		if (yieldTnt <= 0.0f) return 0.0
		val cap = maxHeight.coerceAtLeast(2).toDouble()
		val raw = 3.0 * cbrt(yieldTnt.toDouble()) - 2.5
		return raw.coerceIn(2.0, cap)
	}

	/**
	 * Crest speed in blocks/s. Claude M17: slower than before (was 12 + 3.2 cbrt(Y), 14..42): a wave running up
	 * a shore slows down, the run-up can actually be seen, and each tick touches far fewer columns.
	 */
	fun waveSpeed(yieldTnt: Float): Double {
		val y = yieldTnt.toDouble().coerceAtLeast(1.0)
		return (9.0 + 2.4 * cbrt(y)).coerceIn(12.0, 30.0)
	}

	/**
	 * Per-tick energy kept by a sector whose crest is mostly over land. Claude M17: scaled by how far the crest
	 * moves per tick so the run-up length no longer depends on the wave speed (0.945 per 2.1 blocks).
	 */
	fun landDecayPerTick(speedPerTick: Double): Double = 0.973.pow(speedPerTick.coerceAtLeast(0.0))

	/** Per-tick energy kept by a sector hitting a cliff the wave cannot top (0.94 per 2.1 blocks). */
	fun barrierDecayPerTick(speedPerTick: Double): Double = 0.9709.pow(speedPerTick.coerceAtLeast(0.0))

	/**
	 * Angular wobble of the crest, in blocks. The server's water and the client's shader wall use this
	 * same function (shockwave.fsh tnt_tsunami_march), so the drawn crest lies on the real one.
	 */
	fun crestWobble(theta: Double, seed: Float): Double =
		sin(theta * 3.0 + seed * 6.0) * 0.9 + sin(theta * 7.0 - seed * 3.0) * 0.55

	/** Water left standing on a land column once the wave has passed (Claude M17). */
	enum class Settle {
		/** Land below sea level: it fills to sea level and stays flooded. */
		BASIN,

		/** Lowland at or just above sea level: one layer of standing water stays. */
		FLOODED,

		/** Higher ground: the last layer turns into flowing water that runs back downhill. */
		RUNOFF,

		/** The wave barely wet it. */
		DRY,
	}

	fun settleOf(baseY: Int, seaLevel: Int, maxInundation: Double, floodEnabled: Boolean): Settle {
		if (!floodEnabled || maxInundation < 1.0) return Settle.DRY
		if (baseY < seaLevel) return Settle.BASIN
		if (baseY <= seaLevel + 2 && maxInundation >= 2.0) return Settle.FLOODED
		return Settle.RUNOFF
	}

	/**
	 * Ticks a land column keeps its run-up water after the crest has passed, before it starts to recede,
	 * from the height of the wave that ran over it (smooth in space, so neighbours recede together).
	 */
	fun recedeHoldTicks(waveHeight: Double): Int = (30.0 + waveHeight * 4.0).toInt().coerceIn(30, 110)

	/** Ticks between each one-block drop while a land column recedes: a bigger wave drains slower. */
	fun recedeIntervalTicks(waveHeight: Double): Int = (6.0 + waveHeight * 0.6).toInt().coerceIn(6, 18)

	/** Top the water of a land column recedes to (inclusive), for its [Settle] kind. */
	fun settleTop(settle: Settle, baseY: Int, seaLevel: Int): Int = when (settle) {
		Settle.BASIN -> max(seaLevel, baseY)
		Settle.FLOODED -> baseY + 1
		Settle.RUNOFF, Settle.DRY -> baseY
	}

	fun travelDistance(yieldTnt: Float, maxTravel: Double = BlastConstants.TSUNAMI_MAX_TRAVEL): Double {
		val y = yieldTnt.toDouble().coerceAtLeast(1.0)
		return (22.0 + 14.0 * cbrt(y)).coerceIn(28.0, maxTravel)
	}

	fun waveThickness(peakHeight: Double): Double = (5.0 + peakHeight * 0.65).coerceIn(5.0, 18.0)

	fun waveProfile(offsetFromCrest: Double, thickness: Double): Double {
		if (thickness <= 0.0) return 0.0
		if (offsetFromCrest >= 0.0) {
			val leadingWidth = thickness * 0.32
			if (offsetFromCrest >= leadingWidth) return 0.0
			val u = offsetFromCrest / leadingWidth
			return (1.0 - u * u).coerceIn(0.0, 1.0)
		}
		val trailingWidth = thickness * 0.68
		val back = -offsetFromCrest
		if (back >= trailingWidth) return 0.0
		val u = back / trailingWidth
		return (1.0 - u).pow(1.4).coerceIn(0.0, 1.0)
	}

	fun sectorIndex(dx: Double, dz: Double, sectors: Int = BlastConstants.TSUNAMI_SECTORS): Int {
		val theta = atan2(dz, dx)
		val normalized = ((theta + PI) / (2.0 * PI)).let { n ->
			val m = n % 1.0
			if (m < 0.0) m + 1.0 else m
		}
		return floor(normalized * sectors).toInt().coerceIn(0, sectors - 1)
	}

	fun seedSectorEnergies(
		waterWeightsBySector: DoubleArray,
		maxSectorWeight: Double = 6.0,
	): DoubleArray {
		val n = waterWeightsBySector.size
		if (n == 0 || maxSectorWeight <= 0.0) return DoubleArray(n)
		val smoothed = DoubleArray(n)
		val kernel = doubleArrayOf(0.10, 0.20, 0.40, 0.20, 0.10)
		var anyPositive = false
		for (i in 0 until n) {
			var acc = 0.0
			for (k in -2..2) {
				val idx = ((i + k) % n + n) % n
				acc += waterWeightsBySector[idx] * kernel[k + 2]
			}
			val rel = (acc / maxSectorWeight).coerceIn(0.0, 1.0)
			smoothed[i] = if (rel < 0.08) 0.0 else rel
			if (smoothed[i] > 0.0) anyPositive = true
		}
		return if (anyPositive) smoothed else DoubleArray(n)
	}

	fun depthHeightCap(
		avgDepth: Double,
		maxHeight: Int = BlastConstants.TSUNAMI_MAX_HEIGHT,
	): Double {
		val fullCap = maxHeight.coerceAtLeast(2).toDouble()
		if (avgDepth <= 1.0) return 1.5
		if (avgDepth <= 4.2) return min(fullCap, 1.5 + (avgDepth - 1.0) * 1.3)
		val deepCap = 5.66 + smoothstep(4.2, 5.0, avgDepth) * (fullCap - 5.66).coerceAtLeast(0.0)
		return deepCap.coerceIn(1.5, fullCap)
	}

	fun shoalingFactor(waterDepth: Int): Double = when {
		waterDepth >= 5 -> 1.0
		waterDepth == 4 -> 1.04
		waterDepth == 3 -> 1.08
		waterDepth == 2 -> 1.12
		waterDepth == 1 -> 1.14
		else -> 1.08
	}

	fun smoothstep(edge0: Double, edge1: Double, x: Double): Double {
		if (edge1 <= edge0) return if (x >= edge1) 1.0 else 0.0
		val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0.0, 1.0)
		return t * t * (3.0 - 2.0 * t)
	}

	fun localWaveHeight(
		peakHeight: Double,
		profileFactor: Double,
		sectorEnergy: Double,
		distanceProgress: Double,
		shoaling: Double,
		maxHeight: Int = BlastConstants.TSUNAMI_MAX_HEIGHT,
		heightCap: Double = maxHeight.toDouble(),
	): Double {
		if (profileFactor <= 0.0 || sectorEnergy <= 0.0) return 0.0
		val ramp = 0.35 + 0.65 * smoothstep(0.0, 0.18, distanceProgress)
		val fade = 1.0 - smoothstep(0.72, 1.0, distanceProgress)
		val raw = peakHeight * profileFactor * sectorEnergy * shoaling * ramp * fade
		val cap = min(maxHeight.coerceAtLeast(2).toDouble(), heightCap).coerceAtLeast(0.0)
		return raw.coerceIn(0.0, cap)
	}

	fun shouldLeaveFloodPool(
		x: Int,
		z: Int,
		baseY: Int,
		seaLevel: Int,
		maxInundation: Double,
		seed: ULong,
	): Boolean {
		if (maxInundation < 2.0 || baseY > seaLevel + 4 || baseY < seaLevel) return false
		val n = BlastMath.valueNoise2d(x.toDouble(), z.toDouble(), 5.0, seed xor 0xF100D5uL)
		return n >= 0.46
	}

	fun canWashAway(cover: Cover, waveHeight: Double): Boolean {
		if (cover.kind != CoverKind.BREAKS) return false
		return when (cover.breakTier) {
			BlastConstants.FRAGILE -> waveHeight >= 1.5
			BlastConstants.WOOD -> waveHeight >= 6.5
			BlastConstants.SOIL -> waveHeight >= 12.0
			else -> false
		}
	}

	fun packVisualSectors16(
		sectorEnergies: DoubleArray,
		sectorHeightCaps: DoubleArray,
		peakHeight: Double,
		sectorWaterStartR: DoubleArray,
	): Pair<FloatArray, FloatArray> {
		val scales = FloatArray(16)
		val activeStartR = FloatArray(16) { Float.MAX_VALUE }
		val allStartR = FloatArray(16) { Float.MAX_VALUE }
		val total = sectorEnergies.size
		if (total <= 0) return scales to FloatArray(16)
		val invPeak = 1.0 / peakHeight.coerceAtLeast(1.0)
		val counts = IntArray(16)
		for (s in 0 until total) {
			val bin = (s * 16 / total).coerceIn(0, 15)
			val e = sectorEnergies[s].coerceIn(0.0, 1.0)
			val cap = if (s < sectorHeightCaps.size) sectorHeightCaps[s] else peakHeight
			val eff = (e * min(1.0, cap * invPeak)).coerceIn(0.0, 1.0)
			scales[bin] += eff.toFloat()
			counts[bin]++
			val sr = if (s < sectorWaterStartR.size) sectorWaterStartR[s] else Double.NaN
			if (sr.isFinite()) {
				val f = sr.toFloat()
				if (f < allStartR[bin]) allStartR[bin] = f
				if (e > 0.05 && f < activeStartR[bin]) activeStartR[bin] = f
			}
		}
		val rawStartR = FloatArray(16) { b ->
			if (activeStartR[b] != Float.MAX_VALUE) activeStartR[b] else allStartR[b]
		}
		val startR = FloatArray(16)
		for (b in 0 until 16) {
			if (counts[b] > 0) scales[b] /= counts[b].toFloat()
			if (rawStartR[b] != Float.MAX_VALUE) {
				startR[b] = rawStartR[b]
			} else {
				var nearest = Float.MAX_VALUE
				for (d in 1..8) {
					val r = rawStartR[(b + d) and 15]
					val l = rawStartR[(b - d + 16) and 15]
					if (r != Float.MAX_VALUE) nearest = min(nearest, r)
					if (l != Float.MAX_VALUE) nearest = min(nearest, l)
					if (nearest != Float.MAX_VALUE) break
				}
				startR[b] = if (nearest != Float.MAX_VALUE) nearest else 0.0f
			}
		}
		return scales to startR
	}

	/** Samples a 16-bin circular visual array at [theta] using the same wrapped linear interpolation as GLSL `tnt_sample16`. */
	fun sampleVisual16(bins: FloatArray, theta: Double): Double {
		if (bins.size < 16) return if (bins.isEmpty()) 0.0 else bins[0].toDouble()
		val wrapped = ((theta + PI) / (2.0 * PI)).let { n ->
			val m = n % 1.0
			if (m < 0.0) m + 1.0 else m
		}
		val u = wrapped * 16.0 - 0.5
		val fu = floor(u)
		val i0 = ((fu.toInt() % 16) + 16) % 16
		val i1 = (i0 + 1) and 15
		val f = u - fu
		return bins[i0].toDouble() * (1.0 - f) + bins[i1].toDouble() * f
	}

	/** Smooth breaking-wave profile matching GLSL `tnt_wave_profile`. */
	fun shaderWaveProfile(offsetFromCrest: Double, thickness: Double): Double {
		val thick = max(thickness, 4.0)
		val frontW = thick * 0.36 + 1.0
		val backW = thick * 0.72 + 1.0
		return if (offsetFromCrest >= 0.0) {
			val u = offsetFromCrest / frontW
			if (u < 1.0) (1.0 - u * u).coerceIn(0.0, 1.0).pow(1.15) else 0.0
		} else {
			val b = -offsetFromCrest / backW
			if (b < 1.0) (1.0 - b * b).coerceIn(0.0, 1.0).pow(1.65) else 0.0
		}
	}

	/** Base modeled shader wave height above sea level matching GLSL `tnt_wave_height` (without surface chop). */
	fun shaderWaveHeight(
		peakHeight: Double,
		secScale: Double,
		startMask: Double,
		progress: Double,
		offsetFromCrest: Double,
		thickness: Double,
	): Double {
		val env = (0.35 + 0.65 * smoothstep(0.0, 0.18, progress)) * (1.0 - smoothstep(0.72, 1.0, progress))
		val localPeak = peakHeight * secScale * env * startMask
		val prof = shaderWaveProfile(offsetFromCrest, thickness)
		return localPeak * prof + 0.25 * smoothstep(0.0, 0.12, prof)
	}

	/** Narrower inset profile for physical Minecraft water blocks so they stay enclosed inside the shader wave. */
	fun coreWaterProfile(offsetFromCrest: Double, thickness: Double): Double {
		val thick = max(thickness, 4.0)
		val coreFrontW = max(1.0, thick * 0.24)
		val coreBackW = max(1.8, thick * 0.54)
		return if (offsetFromCrest >= 0.0) {
			val u = offsetFromCrest / coreFrontW
			if (u < 1.0) (1.0 - u * u).coerceIn(0.0, 1.0) else 0.0
		} else {
			val b = -offsetFromCrest / coreBackW
			if (b < 1.0) (1.0 - b).coerceIn(0.0, 1.0).pow(1.45) else 0.0
		}
	}

	/** Inset physical water height above sea level for shader-mode sea columns. */
	fun coreSeaWaterHeight(
		localPeak: Double,
		coreProf: Double,
		maxHeight: Int = BlastConstants.TSUNAMI_MAX_HEIGHT,
	): Double = (localPeak * coreProf - 0.95).coerceIn(0.0, max(0.0, maxHeight.toDouble() - 1.0))
}
