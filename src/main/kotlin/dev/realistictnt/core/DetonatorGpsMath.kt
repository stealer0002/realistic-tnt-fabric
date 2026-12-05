package dev.realistictnt.core

import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Pure math for the remote detonator's GPS target selection and tactical blast risk assessment. */
object DetonatorGpsMath {
	/** Block id of the Ivy Mike; its links store the bomb's yield rather than a valued-TNT worth. */
	const val MOAB_BLOCK_NAME: String = "realistic_tnt:moab"

	/**
	 * Worth a linked ordnance block should store now, or null when [blockName] is not a registered ordnance block.
	 * Used only by the detonator's link refresh, so [BlastMath.tntWorth] (and cluster folding) stay unchanged.
	 */
	/** Blast profile of the ordnance block [blockName] (STANDARD for TNT and unknown blocks); feeds the `profileOf` hooks below. */
	fun profileForBlock(blockName: String): BlastProfile = OrdnanceRegistry.blastProfileForBlock(blockName)

	fun refreshedOrdnanceWorth(blockName: String): Long? {
		val entry = OrdnanceRegistry.byBlockId(blockName) ?: return null
		return entry.baseYield.toLong().coerceIn(1L, BlastConstants.MAX_YIELD_LONG)
	}

	/**
	 * Worth a linked Ivy Mike should store now, or null when [blockName] is not the Ivy Mike block.
	 * Used only by the detonator's link refresh, so [BlastMath.tntWorth] (and cluster folding) stay unchanged.
	 */
	fun refreshedMoabWorth(blockName: String, moabBaseYield: Float = OrdnanceRegistry.MOAB.baseYield): Long? {
		if (blockName != MOAB_BLOCK_NAME) return null
		if (moabBaseYield == OrdnanceRegistry.MOAB.baseYield) return refreshedOrdnanceWorth(blockName)
		return moabBaseYield.toLong().coerceIn(1L, BlastConstants.MAX_YIELD_LONG)
	}

	const val STATE_IDLE: Float = 0.0f
	const val STATE_NO_SIGNAL: Float = 1.0f
	const val STATE_HERE: Float = 2.0f
	const val STATE_DIR_BASE: Float = 3.0f
	const val SECTOR_COUNT: Int = 16
	const val HERE_RADIUS: Double = 3.0

	const val DANGER_IDLE: Float = 0.0f
	const val DANGER_NO_SIGNAL: Float = 1.0f
	const val DANGER_SAFE_SEISMIC: Float = 2.0f
	const val DANGER_CAUTION: Float = 3.0f
	const val DANGER_LETHAL: Float = 4.0f
	const val LETHAL_DAMAGE_THRESHOLD: Float = 16.0f
	private const val FIRE_MARGIN_DAMAGE: Float = 4.0f

	enum class DifficultyScale {
		PEACEFUL,
		EASY,
		NORMAL,
		HARD,
	}

	data class EffectiveBlast(
		val cx: Double,
		val cy: Double,
		val cz: Double,
		val yieldTnt: Float,
		val profile: BlastProfile = BlastProfile.STANDARD,
	)

	data class HazardAssessment(
		val tier: Float,
		val estimatedDamage: Float,
		val directDamage: Float,
		val fallDamage: Float,
		val fireHazard: Boolean,
		val inCraterOrRim: Boolean,
		val maxPush: Double,
		val nearestDist: Double,
		val extraDistForCaution: Double,
		val extraDistForSafe: Double,
		val combinedYield: Long,
	)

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

	/** Applies Minecraft's difficulty multiplier (`explosion` damage type has `"scaling": "always"`). */
	fun scaleExplosionDamage(rawDamage: Float, difficulty: DifficultyScale): Float {
		if (rawDamage <= 0.0f) return 0.0f
		return when (difficulty) {
			DifficultyScale.PEACEFUL -> 0.0f
			DifficultyScale.EASY -> min(rawDamage * 0.5f + 1.0f, rawDamage)
			DifficultyScale.NORMAL -> rawDamage
			DifficultyScale.HARD -> rawDamage * 1.5f
		}
	}

	/** Simulates vertical knockback arc + landing margin to estimate fall damage after shockwave launch. */
	fun estimateFallDamageFromVy(vy: Double): Float {
		if (vy <= 0.0) return 0.0f
		var v = vy
		var height = 0.0
		var ticks = 0
		while (v > 0.0 && ticks < 200) {
			height += v
			v = (v - 0.08) * 0.98
			ticks++
		}
		val effectiveFall = height + if (vy >= 0.45) 1.5 else 0.0
		return max(0.0, effectiveFall - 3.0).toFloat()
	}

	/** Keeps at least a 3-HP (1.5 hearts) or 20% HP survival buffer before allowing YELLOW (`DANGER_CAUTION`). */
	fun lethalThresholdForHealth(effectiveHealth: Float): Float {
		val hp = effectiveHealth.coerceAtLeast(1.0f)
		return max(1.0f, min(hp - 3.0f, hp * 0.80f))
	}

	/**
	 * Combines linked TNTs that lie within server explosion merge reach (`craterRadius + 6.0`).
	 * Touching blocks (`<= 1.5m`) do not add yields because `tntCluster` already measured the shared pile.
	 */
	fun mergeLinkedTargets(
		links: DetonatorLinks,
		dimension: String,
		tuning: Tuning = BlastConfig.get(),
		profileOf: (Int3) -> BlastProfile = { BlastProfile.STANDARD },
	): List<EffectiveBlast> {
		val list = links.positionsIn(dimension)
		if (list.isEmpty()) return emptyList()
		val merged = list.map { pos ->
			val w = links.worthOf(dimension, pos).coerceIn(1L, BlastConstants.MAX_YIELD_LONG).toFloat()
			EffectiveBlast(pos.x.toDouble() + 0.5, pos.y.toDouble() + 0.5, pos.z.toDouble() + 0.5, w, profileOf(pos))
		}.toMutableList()
		var changed = true
		while (changed) {
			changed = false
			outer@ for (i in merged.indices) {
				for (j in (i + 1) until merged.size) {
					val a = merged[i]
					val b = merged[j]
					val dx = a.cx - b.cx
					val dy = a.cy - b.cy
					val dz = a.cz - b.cz
					val dist = sqrt(dx * dx + dy * dy + dz * dz)
					// The engine only merges blasts of the same profile, so mixed profiles never join here either.
					if (a.profile != b.profile) continue
					val reach = BlastMath.craterRadius(max(a.yieldTnt, b.yieldTnt), tuning, a.profile) + 6.0
					if (dist <= reach) {
						val newYield = if (dist <= 1.5) {
							max(a.yieldTnt, b.yieldTnt)
						} else {
							min(a.yieldTnt + b.yieldTnt, BlastConstants.MAX_YIELD)
						}
						val wSum = max(a.yieldTnt + b.yieldTnt, 1.0f)
						merged[i] = EffectiveBlast(
							cx = (a.cx * a.yieldTnt + b.cx * b.yieldTnt) / wSum,
							cy = (a.cy * a.yieldTnt + b.cy * b.yieldTnt) / wSum,
							cz = (a.cz * a.yieldTnt + b.cz * b.yieldTnt) / wSum,
							yieldTnt = newYield,
							profile = a.profile,
						)
						merged.removeAt(j)
						changed = true
						break@outer
					}
				}
			}
		}
		return merged
	}

	/** Full hazard envelope radius (shockwave, crater/rim burial, ignition reach, and small-TNT buffer). */
	fun safeRadiusForBlast(
		yieldTnt: Float,
		tuning: Tuning = BlastConfig.get(),
		profile: BlastProfile = BlastProfile.STANDARD,
	): Double {
		val size = BlastMath.visualSize(yieldTnt, tuning)
		val craterRim = if (yieldTnt > BlastConstants.BIG_YIELD) {
			BlastMath.rimReach(yieldTnt, tuning, profile)
		} else {
			min(BlastMath.craterRadius(yieldTnt, tuning, profile) * 1.1, tuning.destructionMaxRadius.toDouble())
		}
		val shockReach = BlastMath.destructionShockRange(yieldTnt, size, ShockProfile.STANDARD, tuning)
		val fire = BlastMath.firesTo(yieldTnt, size, tuning, profile)
		val smallFallback = if (yieldTnt <= BlastConstants.BIG_YIELD) 8.0 else 0.0
		return max(max(shockReach, fire), max(craterRim, smallFallback)) + 2.0
	}

	/**
	 * Evaluates true survival risk across all linked targets in [dimension], accounting for blast merging,
	 * cumulative multi-blast damage, difficulty scaling, current player HP + absorption, upward launch fall
	 * damage, crater/rim burial, fire hazard, and exact retreat distances.
	 */
	fun assessDanger(
		links: DetonatorLinks,
		dimension: String,
		viewerX: Double,
		viewerY: Double,
		viewerZ: Double,
		effectiveHealth: Float = 20.0f,
		difficulty: DifficultyScale = DifficultyScale.NORMAL,
		tuning: Tuning = BlastConfig.get(),
		profileOf: (Int3) -> BlastProfile = { BlastProfile.STANDARD },
	): HazardAssessment {
		if (links.isEmpty()) {
			return HazardAssessment(
				tier = DANGER_IDLE,
				estimatedDamage = 0.0f,
				directDamage = 0.0f,
				fallDamage = 0.0f,
				fireHazard = false,
				inCraterOrRim = false,
				maxPush = 0.0,
				nearestDist = 0.0,
				extraDistForCaution = 0.0,
				extraDistForSafe = 0.0,
				combinedYield = 0L,
			)
		}
		val merged = mergeLinkedTargets(links, dimension, tuning, profileOf)
		if (merged.isEmpty()) {
			return HazardAssessment(
				tier = DANGER_NO_SIGNAL,
				estimatedDamage = 0.0f,
				directDamage = 0.0f,
				fallDamage = 0.0f,
				fireHazard = false,
				inCraterOrRim = false,
				maxPush = 0.0,
				nearestDist = Double.POSITIVE_INFINITY,
				extraDistForCaution = 0.0,
				extraDistForSafe = 0.0,
				combinedYield = 0L,
			)
		}
		return assessMerged(
			merged = merged,
			viewerX = viewerX,
			viewerY = viewerY,
			viewerZ = viewerZ,
			effectiveHealth = effectiveHealth,
			difficulty = difficulty,
			tuning = tuning,
			computeRetreat = true,
		)
	}

	private fun assessMerged(
		merged: List<EffectiveBlast>,
		viewerX: Double,
		viewerY: Double,
		viewerZ: Double,
		effectiveHealth: Float,
		difficulty: DifficultyScale,
		tuning: Tuning,
		computeRetreat: Boolean,
	): HazardAssessment {
		var totalDirect = 0.0f
		var totalFall = 0.0f
		var fireHazard = false
		var inCraterOrRim = false
		var anyImpact = false
		var maxPush = 0.0
		var nearestDist = Double.POSITIVE_INFINITY
		var extraDistForSafe = 0.0
		var combinedYield = 0L
		var worstBlast = merged[0]
		var worstWeight = -1.0

		for (b in merged) {
			val dx = viewerX - b.cx
			val dy = viewerY - b.cy
			val dz = viewerZ - b.cz
			val dist3d = sqrt(dx * dx + dy * dy + dz * dz)
			if (dist3d < nearestDist) nearestDist = dist3d
			combinedYield = (combinedYield + b.yieldTnt.toLong()).coerceAtMost(BlastConstants.MAX_YIELD_LONG)

			val size = BlastMath.visualSize(b.yieldTnt, tuning)
			val rimReach = if (b.yieldTnt > BlastConstants.BIG_YIELD) {
				BlastMath.rimReach(b.yieldTnt, tuning, b.profile)
			} else {
				min(BlastMath.craterRadius(b.yieldTnt, tuning, b.profile) * 1.1, tuning.destructionMaxRadius.toDouble())
			}
			if (dist3d <= rimReach) {
				inCraterOrRim = true
			}

			val effect = BlastMath.shockEffect(dist3d, b.yieldTnt, size, tuning, b.profile)
			var localDangerScore = if (dist3d <= rimReach) 10_000.0 else 0.0
			if (effect != null) {
				anyImpact = true
				val (rawDmg, push) = effect
				if (push > maxPush) maxPush = push
				val scaledDmg = if (rawDmg >= 0.5f) scaleExplosionDamage(rawDmg, difficulty) else 0.0f
				totalDirect += scaledDmg
				val vec = BlastMath.throwVec(
					doubleArrayOf(b.cx, b.cy, b.cz),
					doubleArrayOf(viewerX, viewerY, viewerZ),
					push,
				)
				val fallDmg = estimateFallDamageFromVy(vec[1])
				totalFall += fallDmg
				localDangerScore += scaledDmg.toDouble() + fallDmg.toDouble()
			} else if (b.yieldTnt <= BlastConstants.BIG_YIELD && dist3d <= 8.0) {
				anyImpact = true
				localDangerScore += 1.0
			}

			val fireReach = BlastMath.firesTo(b.yieldTnt, size, tuning, b.profile)
			if (fireReach > 0.0 && dist3d <= fireReach) {
				fireHazard = true
				localDangerScore += FIRE_MARGIN_DAMAGE.toDouble()
			}

			val safeNeed = max(0.0, safeRadiusForBlast(b.yieldTnt, tuning, b.profile) - dist3d)
			if (safeNeed > extraDistForSafe) extraDistForSafe = safeNeed
			if (localDangerScore + safeNeed > worstWeight) {
				worstWeight = localDangerScore + safeNeed
				worstBlast = b
			}
		}

		val fireExtra = if (fireHazard && difficulty != DifficultyScale.PEACEFUL) FIRE_MARGIN_DAMAGE else 0.0f
		val estimatedDamage = totalDirect + totalFall + fireExtra
		val lethalLimit = lethalThresholdForHealth(effectiveHealth)
		val tier = when {
			inCraterOrRim || estimatedDamage >= lethalLimit -> DANGER_LETHAL
			anyImpact || estimatedDamage > 0.0f || fireHazard -> DANGER_CAUTION
			else -> DANGER_SAFE_SEISMIC
		}

		var extraDistForCaution = 0.0
		if (computeRetreat && tier >= DANGER_LETHAL) {
			val dx = viewerX - worstBlast.cx
			val dz = viewerZ - worstBlast.cz
			val horiz = hypot(dx, dz)
			val ux = if (horiz > 1e-4) dx / horiz else 1.0
			val uz = if (horiz > 1e-4) dz / horiz else 0.0
			var hi = max(extraDistForSafe, 1.0)
			var probe = 0
			while (probe < 6 && assessMerged(
					merged,
					viewerX + ux * hi,
					viewerY,
					viewerZ + uz * hi,
					effectiveHealth,
					difficulty,
					tuning,
					computeRetreat = false,
				).tier >= DANGER_LETHAL
			) {
				hi *= 2.0
				probe++
			}
			var lo = 0.0
			for (step in 0 until 14) {
				val mid = 0.5 * (lo + hi)
				val subTier = assessMerged(
					merged,
					viewerX + ux * mid,
					viewerY,
					viewerZ + uz * mid,
					effectiveHealth,
					difficulty,
					tuning,
					computeRetreat = false,
				).tier
				if (subTier >= DANGER_LETHAL) lo = mid else hi = mid
			}
			extraDistForCaution = ceil(hi)
		}

		return HazardAssessment(
			tier = tier,
			estimatedDamage = estimatedDamage,
			directDamage = totalDirect,
			fallDamage = totalFall,
			fireHazard = fireHazard,
			inCraterOrRim = inCraterOrRim,
			maxPush = maxPush,
			nearestDist = nearestDist,
			extraDistForCaution = extraDistForCaution,
			extraDistForSafe = ceil(extraDistForSafe),
			combinedYield = combinedYield,
		)
	}

	/**
	 * Maps 3D distance and single linked TNT yield to safety tier for the antenna LED (`NORMAL` difficulty,
	 * full 20 HP reference). Prefer [assessDanger] when player HP, difficulty, and multiple TNTs are known.
	 */
	fun dangerForTarget(
		dist3d: Double,
		yieldTnt: Long,
		effectiveHealth: Float = 20.0f,
		difficulty: DifficultyScale = DifficultyScale.NORMAL,
		profile: BlastProfile = BlastProfile.STANDARD,
	): Float {
		val y = yieldTnt.coerceAtLeast(1L).toFloat().coerceAtMost(BlastConstants.MAX_YIELD)
		return assessMerged(
			merged = listOf(EffectiveBlast(0.0, 0.0, 0.0, y, profile)),
			viewerX = dist3d,
			viewerY = 0.0,
			viewerZ = 0.0,
			effectiveHealth = effectiveHealth,
			difficulty = difficulty,
			tuning = BlastConfig.get(),
			computeRetreat = false,
		).tier
	}

	/** Returns the overall tactical danger tier across all linked targets in [dimension]. */
	fun dangerStateValue(
		links: DetonatorLinks,
		dimension: String,
		viewerX: Double,
		viewerY: Double,
		viewerZ: Double,
		effectiveHealth: Float = 20.0f,
		difficulty: DifficultyScale = DifficultyScale.NORMAL,
		profileOf: (Int3) -> BlastProfile = { BlastProfile.STANDARD },
	): Float = assessDanger(
		links = links,
		dimension = dimension,
		viewerX = viewerX,
		viewerY = viewerY,
		viewerZ = viewerZ,
		effectiveHealth = effectiveHealth,
		difficulty = difficulty,
		profileOf = profileOf,
	).tier
}
