package dev.realistictnt.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.sqrt
import java.util.concurrent.atomic.AtomicBoolean

data class Int3(val x: Int, val y: Int, val z: Int)

data class Int2(val x: Int, val z: Int)

data class Trail(
	var x: Double,
	var y: Double,
	var z: Double,
	var vx: Double,
	var vy: Double,
	var vz: Double,
	var age: Int = 0,
) {
	fun advance() {
		vy -= 0.04
		x += vx
		y += vy
		z += vz
		vx *= 0.98
		vy *= 0.98
		vz *= 0.98
		age += 1
	}
}

data class Impact(
	val due: Int,
	val x: Double,
	val y: Double,
	val z: Double,
	val radius: Double,
)

class DebrisImpactTicket(val pendingImpact: Impact) {
	private val claimed = AtomicBoolean(false)

	fun claim(): Boolean = claimed.compareAndSet(false, true)
}

data class Scorched(
	val plants: MutableList<Int3> = mutableListOf(),
	var soil: Pair<Int3, String>? = null,
)

enum class CoverKind {
	AIR,
	FLUID,
	BREAKS,
	HARD,
}

data class Cover(val kind: CoverKind, val breakTier: Int = -1) {
	companion object {
		val AIR = Cover(CoverKind.AIR)
		val FLUID = Cover(CoverKind.FLUID)
		val HARD = Cover(CoverKind.HARD)
		fun breaks(tier: Int) = Cover(CoverKind.BREAKS, tier)
	}
}

data class SuctionTarget(
	val entityId: Int,
	var ticksLeft: Int,
	val perTickImpulse: Double,
)

data class BlastState(
	val id: Long,
	val dimension: String,
	val center: DoubleArray,
	val ground: Double?,
	var ticks: Int,
	var power: Float,
	var yieldTnt: Float,
	var size: Float,
	var big: Boolean,
	var carved: Double = 0.0,
	var scorched: Double = 0.0,
	var lifted: Double = 0.0,
	var rimmed: Double = 0.0,
	var fired: Double = 0.0,
	var slumped: Int = 0,
	val impacts: MutableList<Impact> = mutableListOf(),
	val hit: MutableSet<Int> = HashSet(),
	val seed: Float = 0.0f,
	val trails: MutableList<Trail> = mutableListOf(),
	val scorch: MutableList<Int2> = mutableListOf(),
	var deferredUid: Long = 0L,
	val missedChunks: MutableMap<Long, Int> = HashMap(),
	val buried: Boolean = false,
	/** Claude M17: radius the destruction has really reached this tick (shock front held back by lagging passes). */
	var destructionFront: Double = 0.0,
	/**
	 * Claude M18: share of the per-tick ring caps this blast may use (0.02..1). It adapts to the measured
	 * cost of its passes so a huge blast spreads its work over more ticks instead of freezing the server
	 * for seconds; the synced shock ring waits for the destruction meanwhile.
	 */
	var workScale: Double = 1.0,
	/** Every ring pass has reached its end (the blast is kept alive past its life until then). */
	var passesDone: Boolean = false,
	/** Furthest radius already swept by entity shockwave damage/knockback, synced with [ShockSync.visibleFront]. */
	var shockReached: Double = 0.0,
	/** Claude M31: furthest radius whose windows have been shattered (trails [shockReached] when over budget). */
	var glassReached: Double = 0.0,
	/** Whether tick-0 vanilla explosion damage/knockback was deferred to the synchronized shockwave sweep. */
	var deferVanillaHit: Boolean = big,
	/** Keep aerial bursts shallow in both live and deferred terrain passes. */
	var airburst: Boolean = false,
	/** Shock calibration of this blast (live only, not saved). Ordinary TNT keeps [ShockProfile.STANDARD]. */
	var shock: ShockProfile = ShockProfile.STANDARD,
	/** When true (e.g. high-altitude RDS-37 airburst), crater excavation, rim piling, slump, and ejecta are skipped. */
	var noCrater: Boolean = false,
	/** Blast physics profile ([BlastProfile.STANDARD] or [BlastProfile.THERMOBARIC]). */
	var profile: BlastProfile = BlastProfile.STANDARD,
	/** Active inward suction pulls for thermobaric blasts. */
	val suctions: MutableList<SuctionTarget> = mutableListOf(),
	/** Resumable chunk cursor inside the current [glassReached]..glassTo shell. */
	@Transient var glassScanCursor: Int = 0,
	@Transient var glassScanTarget: Double = -1.0,
	/** Shock shadow of the terrain and buildings around this blast (built on first use, live only). */
	@Transient var shadow: ShockShadowField? = null,
	/** Furthest radius whose buildings the shock front has already hit. */
	@Transient var structReached: Double = 0.0,
	@Transient var structScanCursor: Int = 0,
	@Transient var structScanTarget: Double = -1.0,
) {
	fun origin(): DoubleArray {
		val y = ground ?: (center[1] - size.toDouble() * 0.45)
		return doubleArrayOf(center[0], y, center[2])
	}

	/** Returns true when [passBit] was not yet marked missed for [chunkKey]. */
	fun markChunkMissed(chunkKey: Long, passBit: Int): Boolean {
		val prev = missedChunks[chunkKey] ?: 0
		missedChunks[chunkKey] = prev or passBit
		return (prev and passBit) == 0
	}

	fun isChunkMissed(chunkKey: Long, passBit: Int): Boolean =
		((missedChunks[chunkKey] ?: 0) and passBit) != 0
}

data class FuseState(
	val id: Long,
	val dimension: String,
	val pos: Int3,
	val mass: Long,
	var lo: Int3,
	var hi: Int3,
	val cells: MutableSet<Int3>,
	var total: Int,
	var age: Int = 0,
	var left: Int = total,
	var entityId: Int? = null,
	var gone: Int? = null,
	var sweep: Int = BlastConstants.FIND_TICKS,
	var chunks: MutableList<Int2>,
	var held: Boolean = false,
)

/**
 * Records the pre-blast natural surface Y of each `(x, z)` column the first time any blast pass
 * evaluates it, so subsequent overlapping blasts cap their rim deposits against the original ground.
 */
class RimBaselineTracker(private val maxEntries: Int = 200_000) {
	private val baselines = object : LinkedHashMap<Long, Int>(1024, 0.75f, true) {
		override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, Int>?): Boolean =
			size > maxEntries
	}

	private fun key(x: Int, z: Int): Long =
		(x.toLong() shl 32) or (z.toLong() and 0xFFFF_FFFFL)

	@Synchronized
	fun recordIfAbsent(x: Int, z: Int, surfaceY: Int): Int {
		if (maxEntries <= 0) return surfaceY
		val k = key(x, z)
		val existing = baselines[k]
		if (existing != null) return existing
		baselines[k] = surfaceY
		return surfaceY
	}

	@Synchronized
	fun get(x: Int, z: Int): Int? = baselines[key(x, z)]

	@Synchronized
	fun size(): Int = baselines.size

	@Synchronized
	fun clear() {
		baselines.clear()
	}
}

object BlastMath {
	const val AIRBURST_TERRAIN_DEPTH: Int = 2
	const val SHOCK_RANGE_FACTOR: Float = 3.75f

	fun airburstPointY(hitY: Double): Double = hitY + 3.0

	fun isClearAirburstPoint(isAir: Boolean, fluidEmpty: Boolean): Boolean = isAir && fluidEmpty

	fun sameAirburstMode(existing: Boolean, incoming: Boolean): Boolean = existing == incoming

	/**
	 * Where the scorch and lift passes start. A cratering blast leaves the crater to the carve pass
	 * (from 0.9 of its radius). A no-crater high airburst (RDS-37 dropped) has no carve, so its shock
	 * flattens and scorches from ground zero outward instead of leaving the centre untouched.
	 */
	fun surfacePassStart(radius: Double, noCrater: Boolean): Double = if (noCrater) 0.0 else radius * 0.9

	/**
	 * Blocks the lift pass may clear down from the top of a column. Ordinary airbursts only skim the
	 * top layers; a no-crater high airburst levels everything standing (trees, buildings) down to the
	 * soil, which the lift pass never removes, so the ground stays flat and uncratered.
	 */
	fun liftDepth(airburst: Boolean, noCrater: Boolean): Int =
		if (airburst && !noCrater) AIRBURST_TERRAIN_DEPTH else BlastConstants.LIFT_DEPTH

	/**
	 * `ChunkAccess.getHeight` returns `getFirstAvailable - 1` (the Y of the top solid block).
	 * Keep the airburst carve to [AIRBURST_TERRAIN_DEPTH] layers: [topY] down to `topY + 1 - depth`.
	 */
	fun airburstSurfaceFloor(minBuildY: Int, topY: Int): Int =
		max(minBuildY, topY + 1 - BlastMath.AIRBURST_TERRAIN_DEPTH)

	/** `ChunkAccess.getHeight` is the Y of the top solid block; retain that block and one below it. */
	fun keepsAirburstSurfaceBlock(blockY: Int, topY: Int?): Boolean =
		topY != null && blockY >= topY + 1 - AIRBURST_TERRAIN_DEPTH

	private const val TAU: Double = 2.0 * PI

	fun mix(pos: IntArray, salt: ULong): ULong =
		mix(Int3(pos[0], pos[1], pos[2]), salt)

	fun mix(pos: Int3, salt: ULong): ULong {
		var z = (pos.x.toLong().toULong() * 0x9E37_79B9_7F4A_7C15uL) xor
			(pos.y.toLong().toULong() * 0xC2B2_AE3D_27D4_EB4FuL) xor
			(pos.z.toLong().toULong() * 0x1656_67B1_9E37_79F9uL) xor
			salt
		z = (z xor (z shr 30)) * 0xBF58_476D_1CE4_E5B9uL
		z = (z xor (z shr 27)) * 0x94D0_49BB_1331_11EBuL
		return z xor (z shr 31)
	}

	fun unit(seed: ULong, k: ULong): Double {
		var z = seed + (k * 0x9E37_79B9_7F4A_7C15uL)
		z = (z xor (z shr 30)) * 0xBF58_476D_1CE4_E5B9uL
		z = (z xor (z shr 27)) * 0x94D0_49BB_1331_11EBuL
		return ((z xor (z shr 31)) shr 11).toDouble() / (1uL shl 53).toDouble()
	}

	fun yieldOf(radius: Float): Float {
		val r = radius / 4.0f
		return r * r * r
	}

	fun rawVisualSize(yieldTnt: Float): Float =
		BlastConstants.BASE_SIZE * cbrt(max(yieldTnt, 0.05f))

	fun maxVisualSize(tuning: Tuning = BlastConfig.get()): Float =
		tuning.visualMaxRadius.toFloat() / SHOCK_RANGE_FACTOR

	/** Upper bound for any visual size the client accepts from the server, whatever its own config. */
	fun absoluteMaxVisualSize(): Float =
		BlastConstants.ABSOLUTE_VISUAL_MAX_RADIUS.toFloat() / SHOCK_RANGE_FACTOR

	fun visualSize(yieldTnt: Float, tuning: Tuning = BlastConfig.get()): Float =
		min(rawVisualSize(yieldTnt), maxVisualSize(tuning))

	fun timeScale(size: Float): Float =
		sqrt(max(size / BlastConstants.BASE_SIZE, 1.0f))

	fun shockSpeed(size: Float): Float =
		BlastConstants.SHOCK_SPEED * timeScale(size)

	fun lifeSecs(size: Float): Float =
		BlastConstants.LIFE_SECS * timeScale(size)

	fun lifeTicks(size: Float): Int =
		ceil(lifeSecs(size) * 20.0f).toInt()

	fun shockRange(size: Float): Float =
		size * SHOCK_RANGE_FACTOR

	fun rawShockRange(yieldTnt: Float): Double =
		shockRange(rawVisualSize(yieldTnt)).toDouble()

	private fun unclampedShockRange(yieldTnt: Float, size: Float, tuning: Tuning): Double =
		if (size >= maxVisualSize(tuning) - 1e-3f) {
			rawShockRange(yieldTnt)
		} else {
			shockRange(size).toDouble()
		}

	fun destructionShockRange(
		yieldTnt: Float,
		size: Float = visualSize(yieldTnt),
		shock: ShockProfile = ShockProfile.STANDARD,
		tuning: Tuning = BlastConfig.get(),
	): Double {
		val realRange = unclampedShockRange(yieldTnt, size, tuning) * shock.rangeScale
		return min(realRange, tuning.destructionMaxRadius.toDouble())
	}

	/** Shock range used for damage, pushes and reach: the blast size scaled by its [shock] profile. */
	fun shockSize(size: Float, shock: ShockProfile): Float = size * shock.rangeScale.toFloat()

	/** Window-breaking range of a blast: its shock range scaled by its [shock] profile. */
	fun glassRange(size: Float, shock: ShockProfile, tuning: Tuning = BlastConfig.get()): Double =
		min(shockRange(size).toDouble() * shock.glassRangeScale, tuning.destructionMaxRadius.toDouble())

	/** Window-breaking range of a blast using unclamped physical shock range before applying the destruction cap. */
	fun glassRange(yieldTnt: Float, size: Float, shock: ShockProfile, tuning: Tuning = BlastConfig.get()): Double {
		val realRange = unclampedShockRange(yieldTnt, size, tuning)
		return min(realRange * shock.glassRangeScale, tuning.destructionMaxRadius.toDouble())
	}

	/** Claude M31: chance that a window [dist] blocks from the blast shatters when the shock front reaches it. */
	fun glassShatterChance(dist: Double, range: Double, sureFraction: Double = BlastConstants.GLASS_SURE_FRACTION): Double {
		if (range <= 0.0 || dist > range) return 0.0
		val sure = range * sureFraction
		if (dist <= sure) return 1.0
		val t = (dist - sure) / (range - sure)
		return 1.0 - t * (1.0 - BlastConstants.GLASS_EDGE_CHANCE)
	}

	/** Claude M31: whether the window at [pos] breaks for the blast with [seed]; fixed per block and blast. */
	fun glassShatters(
		pos: Int3,
		seed: Float,
		dist: Double,
		range: Double,
		sureFraction: Double = BlastConstants.GLASS_SURE_FRACTION,
	): Boolean {
		val chance = glassShatterChance(dist, range, sureFraction)
		if (chance >= 1.0) return true
		if (chance <= 0.0) return false
		val roll = unit(mix(pos, BlastConstants.GLASS_SALT), seed.toRawBits().toULong())
		return roll < chance
	}

	/** Claude M31: window-like blocks (glass, tinted/stained glass and every glass pane), by registry path. */
	fun isWindowGlass(path: String): Boolean =
		path.endsWith("glass") || path.endsWith("glass_pane")

	fun craterRadius(
		yieldTnt: Float,
		tuning: Tuning = BlastConfig.get(),
		profile: BlastProfile = BlastProfile.STANDARD,
	): Double {
		if (yieldTnt <= 0.0f) return 0.0
		val raw = BlastConstants.CRATER * cbrt(yieldTnt.toDouble())
		return min(raw * ThermobaricProfile.craterScale(profile), tuning.craterMaxRadius.toDouble())
	}

	/**
	 * Uncapped crater scale (CRATER * cbrt(Y)) the tsunami uses for its water sampling ring and wave
	 * start radius, so the wave geometry stays as in 0.1.3 even above the CRATER_MAX_RADIUS cap.
	 * Capped at 512 (the largest crater cap): a megaton nuke put the ring at ~11 km, 1.6 M columns rebuilt
	 * per ring step, which froze the server for minutes after a Castle Bravo or Ivy Mike near water.
	 */
	fun legacyTsunamiCraterRadius(yieldTnt: Float): Double {
		if (yieldTnt <= 0.0f) return 0.0
		return min(BlastConstants.CRATER * cbrt(yieldTnt.toDouble()), 512.0)
	}

	fun rimReach(
		yieldTnt: Float,
		tuning: Tuning = BlastConfig.get(),
		profile: BlastProfile = BlastProfile.STANDARD,
	): Double =
		min(craterRadius(yieldTnt, tuning, profile) * BlastConstants.RIM_REACH, tuning.destructionMaxRadius.toDouble())

	fun scorchEnd(
		yieldTnt: Float,
		tuning: Tuning = BlastConfig.get(),
		profile: BlastProfile = BlastProfile.STANDARD,
	): Double =
		min(craterRadius(yieldTnt, tuning, profile) * 1.7, tuning.destructionMaxRadius.toDouble())

	fun reach(center: DoubleArray, blocks: List<Int3>): Float {
		var best = 2.0
		for (p in blocks) {
			val dx = p.x.toDouble() + 0.5 - center[0]
			val dy = p.y.toDouble() + 0.5 - center[1]
			val dz = p.z.toDouble() + 0.5 - center[2]
			val d = sqrt(dx * dx + dy * dy + dz * dz)
			if (d > best) best = d
		}
		return best.toFloat()
	}

	fun distance(a: DoubleArray, b: DoubleArray): Double {
		val dx = a[0] - b[0]
		val dy = a[1] - b[1]
		val dz = a[2] - b[2]
		return sqrt(dx * dx + dy * dy + dz * dz)
	}

	fun columnDistance(center: DoubleArray, x: Int, z: Int): Double {
		val dx = x.toDouble() + 0.5 - center[0]
		val dz = z.toDouble() + 0.5 - center[2]
		return sqrt(dx * dx + dz * dz)
	}

	fun cellOf(pos: DoubleArray): Int3 =
		Int3(floor(pos[0]).toInt(), floor(pos[1]).toInt(), floor(pos[2]).toInt())

	fun joins(blast: BlastState, dimension: String, center: DoubleArray): Boolean =
		blast.dimension == dimension &&
			blast.ticks <= BlastConstants.MERGE_TICKS &&
			distance(blast.center, center) <= craterRadius(blast.yieldTnt, profile = blast.profile) + 6.0

	fun digsOver(blast: BlastState, center: DoubleArray): Boolean =
		blast.big && distance(blast.center, center) <= craterRadius(blast.yieldTnt, profile = blast.profile) * 0.85

	fun tntWorth(name: String): Long? {
		if (name == "minecraft:tnt") return 1L
		return BlastConstants.VALUED_TNT.firstOrNull { it.first == name }?.second
	}

	fun tntCluster(look: (IntArray) -> String, cell: IntArray, cap: Int): Pair<List<Int3>, Long> =
		tntCluster(Int3(cell[0], cell[1], cell[2]), cap) { p -> look(intArrayOf(p.x, p.y, p.z)) }

	fun tntCluster(cell: Int3, cap: Int, look: (Int3) -> String): Pair<List<Int3>, Long> {
		val seen = HashSet<Int3>()
		val queue = ArrayDeque<Pair<Int3, Long>>()
		for (dx in -2..2) {
			for (dy in -2..2) {
				for (dz in -2..2) {
					val pos = Int3(cell.x + dx, cell.y + dy, cell.z + dz)
					if (seen.add(pos)) {
						val worth = tntWorth(look(pos))
						if (worth != null) {
							queue.addLast(pos to worth)
						}
					}
				}
			}
		}
		val found = mutableListOf<Int3>()
		var total = 0L
		while (queue.isNotEmpty()) {
			val (pos, worth) = queue.removeFirst()
			found.add(pos)
			total = saturatingAdd(total, worth)
			if (found.size >= cap) break
			for (dx in -2..2) {
				for (dy in -2..2) {
					for (dz in -2..2) {
						val next = Int3(pos.x + dx, pos.y + dy, pos.z + dz)
						if (seen.add(next)) {
							val nextWorth = tntWorth(look(next))
							if (nextWorth != null) {
								queue.addLast(next to nextWorth)
							}
						}
					}
				}
			}
		}
		return found to total
	}

	fun massOf(cluster: List<Int3>, worth: Long, cell: Int3, lit: Long): Long =
		if (cluster.contains(cell)) worth else saturatingAdd(worth, lit)

	fun sameMass(cells: Set<Int3>, cell: Int3, pos: Int3): Boolean {
		if (abs(cell.x - pos.x) <= 2 && abs(cell.y - pos.y) <= 2 && abs(cell.z - pos.z) <= 2) {
			return true
		}
		for (dx in -2..2) {
			for (dy in -2..2) {
				for (dz in -2..2) {
					if (cells.contains(Int3(pos.x + dx, pos.y + dy, pos.z + dz))) {
						return true
					}
				}
			}
		}
		return false
	}

	private fun saturatingAdd(a: Long, b: Long): Long {
		val res = a + b
		return if (((a xor res) and (b xor res)) < 0L) Long.MAX_VALUE else res
	}

	fun cappedRing(from: Double, to: Double, cap: Double): Double {
		val most = sqrt(from * from + cap / PI)
		return max(min(to, most), from)
	}

	inline fun forEachRingColumn(
		center: DoubleArray,
		from: Double,
		to: Double,
		action: (Int, Int) -> Unit,
	) {
		if (to <= from) return
		val cx = center[0]
		val cz = center[2]
		val from2 = from * from
		val to2 = to * to
		val x0 = floor(cx - to).toInt()
		val x1 = ceil(cx + to).toInt()
		for (x in x0..x1) {
			val dx = x.toDouble() + 0.5 - cx
			val dx2 = dx * dx
			val outer = to2 - dx2
			if (outer < 0.0) continue
			val root = sqrt(outer)
			val z0 = floor(cz - root - 1.0).toInt()
			val z1 = ceil(cz + root + 1.0).toInt()
			if (from > 0.0) {
				val inner = from2 - dx2
				if (inner > 4.0) {
					val iRoot = sqrt(inner)
					val skipLo = floor(cz - 0.5 - iRoot).toInt() + 2
					val skipHi = ceil(cz - 0.5 + iRoot).toInt() - 2
					if (skipLo <= skipHi) {
						val endFirst = min(z1, skipLo - 1)
						for (z in z0..endFirst) {
							val dz = z.toDouble() + 0.5 - cz
							val r2 = dx2 + dz * dz
							if (r2 <= to2 && r2 > from2) action(x, z)
						}
						val startSecond = max(z0, skipHi + 1)
						for (z in startSecond..z1) {
							val dz = z.toDouble() + 0.5 - cz
							val r2 = dx2 + dz * dz
							if (r2 <= to2 && r2 > from2) action(x, z)
						}
						continue
					}
				}
			}
			for (z in z0..z1) {
				val dz = z.toDouble() + 0.5 - cz
				val r2 = dx2 + dz * dz
				if (r2 <= to2 && (r2 > from2 || (from == 0.0 && r2 == 0.0))) {
					action(x, z)
				}
			}
		}
	}

	fun ringColumns(center: DoubleArray, from: Double, to: Double): List<Int2> {
		val out = mutableListOf<Int2>()
		forEachRingColumn(center, from, to) { x, z -> out.add(Int2(x, z)) }
		return out
	}

	fun craterSpan(r: Double, radius: Double, cy: Double, rough: Double, floorY: Int): Pair<Int, Int>? {
		val edge = radius * (0.9 + 0.2 * rough)
		if (r > edge || edge <= 0.0) return null
		val u = r / edge
		val bowl = sqrt(1.0 - u * u)
		val low = max(floor(cy - radius * 0.5 * bowl).toInt(), floorY)
		val high = floor(cy + radius * 0.85 * bowl + 2.0).toInt()
		return if (high >= low) (low to high) else null
	}

	// One above the world's real bottom: a fixed -59 left superflat ground (-63..-61) with no crater at all.
	fun craterFloor(minY: Int): Int = minY + 1

	fun shockDamage(dist: Double, yieldTnt: Float, maxRange: Double): Float {
		if (dist < 0.0 || dist > maxRange || maxRange <= 0.0) return 0.0f
		val y = max(yieldTnt.toDouble(), 1.0e-6)
		val z = dist / cbrt(y)
		if (z <= 1.0e-6) return BlastConstants.SHOCK_DAMAGE_CAP
		val dmg = BlastConstants.SHOCK_DAMAGE_LETHAL_HP *
			(BlastConstants.SHOCK_DAMAGE_LETHAL_Z / z).pow(BlastConstants.SHOCK_DAMAGE_EXPONENT)
		return min(dmg, BlastConstants.SHOCK_DAMAGE_CAP.toDouble()).toFloat()
	}

	fun shockEffect(
		dist: Double,
		yieldTnt: Float,
		size: Float,
		tuning: Tuning = BlastConfig.get(),
		profile: BlastProfile = BlastProfile.STANDARD,
	): Pair<Float, Double>? {
		val realRange = unclampedShockRange(yieldTnt, size, tuning)
		val effectiveRange = min(realRange, tuning.destructionMaxRadius.toDouble())
		if (dist < 0.0 || dist > effectiveRange || effectiveRange <= 0.0) return null
		val damage = shockDamage(dist, yieldTnt, effectiveRange)
		val u = max(0.0, 1.0 - dist / realRange)
		val y = max(yieldTnt, 1.0f).toDouble()
		val push = min(
			BlastConstants.SHOCK_PUSH * u * u * (1.0 + 0.35 * ln(y)) * ThermobaricProfile.pushScale(profile),
			3.9,
		)
		return damage to push
	}

	fun throwVec(center: DoubleArray, at: DoubleArray, strength: Double): DoubleArray {
		val dx = at[0] - center[0]
		val dy = at[1] - center[1]
		val dz = at[2] - center[2]
		val len = max(sqrt(dx * dx + dy * dy + dz * dz), 0.001)
		val dirX = dx / len
		val dirY = dy / len
		val dirZ = dz / len
		return doubleArrayOf(
			(dirX * strength).coerceIn(-3.9, 3.9),
			(max(dirY, 0.0) * strength + 0.35 * strength).coerceIn(-3.9, 3.9),
			(dirZ * strength).coerceIn(-3.9, 3.9),
		)
	}

	fun pushReach(yieldTnt: Float, size: Float, push: Double, tuning: Tuning = BlastConfig.get()): Double {
		val most = BlastConstants.SHOCK_PUSH * (1.0 + 0.35 * ln(max(yieldTnt, 1.0f).toDouble()))
		if (most <= push) return 0.0
		val realRange = unclampedShockRange(yieldTnt, size, tuning)
		val rawReach = realRange * (1.0 - sqrt(push / most))
		return min(rawReach, tuning.destructionMaxRadius.toDouble())
	}

	fun liftReach(yieldTnt: Float, size: Float, tuning: Tuning = BlastConfig.get()): Double =
		pushReach(yieldTnt, size, BlastConstants.LIFT_PUSH, tuning)

	fun liftsTo(yieldTnt: Float, size: Float, tuning: Tuning = BlastConfig.get()): Double =
		if (yieldTnt >= tuning.liftYield) liftReach(yieldTnt, size, tuning) else 0.0

	/**
	 * Whether a blast sets secondary fires: thermobaric blasts (Trocano) always do, and any blast of at least
	 * [Tuning.thermalPulseYield] does with its thermal pulse (the flash of a nuke sets a city alight, which is
	 * where the soot of a nuclear winter comes from).
	 */
	fun setsFire(yieldTnt: Float, tuning: Tuning = BlastConfig.get(), profile: BlastProfile = BlastProfile.STANDARD): Boolean =
		ThermobaricProfile.setsFire(profile) || yieldTnt >= tuning.thermalPulseYield

	/** Reach of the secondary fires a blast leaves behind; 0 for blasts that set none ([setsFire]). */
	fun fireReach(
		yieldTnt: Float,
		size: Float,
		tuning: Tuning = BlastConfig.get(),
		profile: BlastProfile = BlastProfile.STANDARD,
	): Double {
		if (!setsFire(yieldTnt, tuning, profile)) return 0.0
		val wood = pushReach(yieldTnt, size, tuning.breaksAt[BlastConstants.WOOD], tuning)
		val base = max(craterRadius(yieldTnt, tuning, profile) * BlastConstants.FIRE_REACH, wood * 1.3)
		return min(base * ThermobaricProfile.fireReachScale(profile), tuning.destructionMaxRadius.toDouble())
	}

	fun firesTo(
		yieldTnt: Float,
		size: Float,
		tuning: Tuning = BlastConfig.get(),
		profile: BlastProfile = BlastProfile.STANDARD,
	): Double =
		if (tuning.fire && setsFire(yieldTnt, tuning, profile) && yieldTnt >= BlastConstants.FIRE_YIELD) {
			fireReach(yieldTnt, size, tuning, profile)
		} else {
			0.0
		}

	fun launchVelocity(center: DoubleArray, pos: Int3, power: Double, seed: ULong): DoubleArray {
		val d0 = pos.x.toDouble() + 0.5 - center[0]
		val d1 = pos.y.toDouble() + 0.5 - center[1]
		val d2 = pos.z.toDouble() + 0.5 - center[2]
		val flat = sqrt(d0 * d0 + d2 * d2)
		val dist = max(sqrt(flat * flat + d1 * d1), 0.5)
		val near = (1.0 - dist / (power + 1.0)).coerceIn(0.0, 1.0)
		val (dx, dz) = if (flat > 1e-3) {
			(d0 / flat) to (d2 / flat)
		} else {
			val angle = unit(seed, 9uL) * TAU
			cos(angle) to sin(angle)
		}
		val speed = 0.35 + 0.65 * near
		val vy = 0.35 + 0.55 * near + (d1 / dist) * 0.25 + (unit(seed, 3uL) - 0.5) * 0.2
		return doubleArrayOf(
			dx * speed + (unit(seed, 1uL) - 0.5) * 0.25,
			max(vy, 0.15),
			dz * speed + (unit(seed, 2uL) - 0.5) * 0.25,
		)
	}

	fun shouldThrowDebris(
		yieldTnt: Float,
		roll: ULong,
		debrisPercent: Int = BlastConfig.get().debrisPercent,
	): Boolean {
		if (yieldTnt <= BlastConstants.BIG_YIELD || debrisPercent <= 0) return false
		return (roll % 100uL) < debrisPercent.coerceIn(0, 100).toULong()
	}

	fun debrisVelocity(
		center: DoubleArray,
		pos: Int3,
		power: Double,
		seed: ULong,
		yieldTnt: Float,
		maxSpeed: Double = BlastConfig.get().maxThrowSpeed,
		profile: BlastProfile = BlastProfile.STANDARD,
	): DoubleArray {
		val base = launchVelocity(center, pos, power, seed)
		val scale = min(0.45 + 0.18 * cbrt(max(yieldTnt.toDouble(), 1.0)), 1.45) * ThermobaricProfile.pushScale(profile)
		return doubleArrayOf(
			(base[0] * scale).coerceIn(-maxSpeed, maxSpeed),
			max(base[1] * scale, 0.15).coerceIn(-maxSpeed, maxSpeed),
			(base[2] * scale).coerceIn(-maxSpeed, maxSpeed),
		)
	}

	fun feelsShockwave(kind: String?): Boolean =
		kind != "minecraft:item" &&
			kind != "minecraft:experience_orb" &&
			kind != "minecraft:falling_block"

	fun isAir(name: String): Boolean =
		name == "minecraft:air" || name == "minecraft:cave_air" || name == "minecraft:void_air"

	private val PLANT_EXACT = setOf(
		"fern", "large_fern", "dandelion", "poppy", "blue_orchid", "allium", "azure_bluet",
		"oxeye_daisy", "cornflower", "lily_of_the_valley", "sunflower", "lilac", "rose_bush",
		"peony", "dead_bush", "bush", "firefly_bush", "sweet_berry_bush", "leaf_litter",
		"wildflowers", "pink_petals", "snow",
	)

	fun isPlant(name: String): Boolean {
		if (!name.startsWith("minecraft:")) return false
		val bare = name.removePrefix("minecraft:")
		return bare in PLANT_EXACT ||
			bare.endsWith("_grass") ||
			bare.endsWith("_tulip") ||
			bare.endsWith("_sapling")
	}

	fun isOpen(name: String): Boolean =
		isAir(name) || isPlant(name) || name == "minecraft:fire"

	fun charred(name: String): String? {
		if (!name.startsWith("minecraft:")) return null
		return when (name.removePrefix("minecraft:")) {
			"grass_block", "podzol", "mycelium", "dirt", "rooted_dirt", "moss_block",
			"dirt_path", "farmland" -> "minecraft:coarse_dirt"
			"stone" -> "minecraft:cobblestone"
			else -> null
		}
	}

	fun surface(x: Int, z: Int, top: Int, bottom: Int, look: (Int3) -> String): Pair<Int, String>? {
		var open = false
		for (y in top downTo bottom) {
			val name = look(Int3(x, y, z))
			if (isOpen(name)) {
				open = true
				continue
			}
			return if (open) (y to name) else null
		}
		return null
	}

	fun groundUnder(center: DoubleArray, look: (Int3) -> String): Double? {
		val c = cellOf(center)
		for (y in c.y downTo c.y - 4) {
			if (!isOpen(look(Int3(c.x, y, c.z)))) {
				return (y + 1).toDouble()
			}
		}
		return null
	}

	fun scorchRadius(power: Float): Double = power.toDouble() + 1.5

	fun scorchColumns(center: DoubleArray, power: Float): List<Int2> {
		val radius = scorchRadius(power)
		val cx = floor(center[0]).toInt()
		val cz = floor(center[2]).toInt()
		val span = ceil(radius).toInt()
		fun away(col: Int2): Double {
			val dx = col.x.toDouble() + 0.5 - center[0]
			val dz = col.z.toDouble() + 0.5 - center[2]
			return dx * dx + dz * dz
		}
		val columns = mutableListOf<Int2>()
		val r2 = radius * radius
		for (x in cx - span..cx + span) {
			for (z in cz - span..cz + span) {
				val col = Int2(x, z)
				if (away(col) <= r2) {
					columns.add(col)
				}
			}
		}
		columns.sortWith { a, b -> away(b).compareTo(away(a)) }
		return columns
	}

	fun scorchTarget(x: Int, z: Int, top: Int, bottom: Int, look: (Int3) -> String): Scorched {
		val found = Scorched()
		var open = false
		for (y in top downTo bottom) {
			val name = look(Int3(x, y, z))
			if (isPlant(name)) {
				found.plants.add(Int3(x, y, z))
				open = true
			} else if (isOpen(name)) {
				open = true
			} else {
				if (open) {
					val into = charred(name)
					if (into != null) {
						found.soil = Int3(x, y, z) to into
					}
				} else {
					found.plants.clear()
				}
				return found
			}
		}
		found.plants.clear()
		return found
	}

	private val DEBRIS_EXACT = setOf(
		"dirt", "coarse_dirt", "rooted_dirt", "grass_block", "podzol", "mycelium", "mud",
		"clay", "sand", "red_sand", "gravel", "stone", "cobblestone", "mossy_cobblestone",
		"andesite", "diorite", "granite", "deepslate", "cobbled_deepslate", "tuff",
		"netherrack", "blackstone", "basalt", "sandstone", "red_sandstone", "terracotta",
		"snow_block", "stone_bricks", "bricks",
	)
	private val DEBRIS_SUFFIXES = listOf("_planks", "_log", "_wood", "_leaves", "_terracotta")

	fun isDebris(name: String): Boolean {
		if (!name.startsWith("minecraft:")) return false
		val bare = name.removePrefix("minecraft:")
		return bare in DEBRIS_EXACT || DEBRIS_SUFFIXES.any { bare.endsWith(it) }
	}

	fun baked(name: String): String? {
		val bare = name.removePrefix("minecraft:")
		val into = when (bare) {
			"sand", "red_sand", "suspicious_sand", "sandstone", "red_sandstone" -> "glass"
			"stone", "granite", "diorite", "andesite", "tuff", "deepslate", "calcite",
			"cobblestone", "mossy_cobblestone", "cobbled_deepslate" -> "blackstone"
			"stone_bricks" -> "cracked_stone_bricks"
			"dirt", "grass_block", "podzol", "mycelium", "rooted_dirt", "coarse_dirt",
			"moss_block" -> "coarse_dirt"
			"clay" -> "terracotta"
			"mud" -> "packed_mud"
			"gravel" -> "tuff"
			"netherrack" -> "magma_block"
			"snow", "snow_block", "powder_snow", "ice", "packed_ice", "blue_ice" -> return null
			else -> if (bare.endsWith("_leaves")) return null else return name
		}
		return "minecraft:$into"
	}

	fun standsOnGround(name: String): Boolean {
		val bare = name.removePrefix("minecraft:")
		return bare in setOf(
			"air", "cave_air", "short_grass", "tall_grass", "fern", "large_fern", "snow", "vine"
		) ||
			bare.endsWith("_log") ||
			bare.endsWith("_wood") ||
			bare.endsWith("_stem") ||
			bare.endsWith("_leaves") ||
			bare.endsWith("_sapling") ||
			bare.endsWith("_flower") ||
			bare.endsWith("_tulip")
	}

	fun isFluidOrIce(name: String): Boolean {
		val bare = name.removePrefix("minecraft:")
		return bare in setOf(
			"water", "lava", "bubble_column", "ice", "packed_ice", "blue_ice", "frosted_ice",
			"seagrass", "tall_seagrass", "kelp", "kelp_plant"
		)
	}

	fun rimPeak(radius: Double): Double =
		if (!radius.isFinite() || radius <= BlastConstants.RIM_MIN_RADIUS) 0.0
		else min((radius - BlastConstants.RIM_MIN_RADIUS).pow(0.56) * 0.34, BlastConstants.RIM_MAX_PEAK)

	/** Maximum block height a single explosion's crater rim can deposit on one column. */
	fun maxSingleRimHeight(radius: Double): Int {
		val peak = rimPeak(radius)
		if (peak <= 0.0) return 0
		return ceil(peak * 1.4).toInt()
	}

	/**
	 * Caps the rim blocks deposited on a column so repeated/overlapping explosions never stack
	 * walls above `originalBaselineY + min(wantedHeight, maxSingleRim)`, nor pile more than
	 * `min(wantedHeight, maxSingleRim)` blocks when `currentGroundY < originalBaselineY`.
	 */
	fun cappedRimDeposit(
		currentGroundY: Int,
		originalBaselineY: Int,
		wantedHeight: Int,
		maxSingleRim: Int,
	): Int {
		val cappedWanted = min(wantedHeight, maxSingleRim)
		if (cappedWanted <= 0) return 0
		return min(cappedWanted, (originalBaselineY + cappedWanted) - currentGroundY).coerceAtLeast(0)
	}

	/** Materials placed by crater rim piling. */
	fun isRimDepositMaterial(name: String): Boolean {
		val bare = name.removePrefix("minecraft:")
		return bare == "coarse_dirt" || bare == "dirt" || bare == "gravel" || bare == "cobblestone"
	}

	private val NATURAL_BURIED_SURFACES = setOf(
		"grass_block", "podzol", "mycelium", "sand", "red_sand",
		"moss_block", "pale_moss_block", "dirt_path", "farmland",
		"snow_block", "mud", "clay", "terracotta",
	)

	/**
	 * Fallback baseline lookup for an untracked column whose top block is loose rim material:
	 * if consecutive rim-deposit blocks sit directly over a buried natural topsoil/surface block
	 * (such as `grass_block` or `sand`), return that buried surface's Y; otherwise keep [groundY].
	 */
	fun fallbackRimBaseline(groundY: Int, minY: Int = -64, columnBlockName: (Int) -> String): Int {
		if (!isRimDepositMaterial(columnBlockName(groundY))) return groundY
		val scanLow = max(minY, groundY - 16)
		for (y in (groundY - 1) downTo scanLow) {
			val name = columnBlockName(y)
			if (isRimDepositMaterial(name)) continue
			val bare = name.removePrefix("minecraft:")
			return if (bare in NATURAL_BURIED_SURFACES) y else groundY
		}
		return groundY
	}

	fun smoothstep(t: Double): Double {
		val c = t.coerceIn(0.0, 1.0)
		return c * c * (3.0 - 2.0 * c)
	}

	fun valueNoise2d(x: Double, z: Double, scale: Double, salt: ULong): Double {
		val sx = x / scale
		val sz = z / scale
		val ix = floor(sx).toInt()
		val iz = floor(sz).toInt()
		val fx = smoothstep(sx - ix.toDouble())
		val fz = smoothstep(sz - iz.toDouble())
		val v00 = unit(mix(Int3(ix, 0, iz), salt), 0uL)
		val v10 = unit(mix(Int3(ix + 1, 0, iz), salt), 0uL)
		val v01 = unit(mix(Int3(ix, 0, iz + 1), salt), 0uL)
		val v11 = unit(mix(Int3(ix + 1, 0, iz + 1), salt), 0uL)
		val vx0 = v00 + (v10 - v00) * fx
		val vx1 = v01 + (v11 - v01) * fx
		return vx0 + (vx1 - vx0) * fz
	}

	private val ANGULAR_FREQS = listOf(2.0 to 0.35, 3.0 to 0.30, 5.0 to 0.22, 7.0 to 0.13)

	fun angularNoise(theta: Double, salt: ULong): Double {
		var sum = 0.0
		for ((i, pair) in ANGULAR_FREQS.withIndex()) {
			val (freq, weight) = pair
			val phase = unit(salt, i.toULong()) * TAU
			sum += weight * (0.5 + 0.5 * sin(freq * theta + phase))
		}
		return sum.coerceIn(0.0, 1.0)
	}

	fun rimHeight(r: Double, inner: Double, crest: Double, outer: Double, peak: Double): Double {
		if (peak <= 0.0 || r <= inner || r >= outer || crest <= inner || outer <= crest) {
			return 0.0
		}
		return if (r < crest) {
			peak * smoothstep((r - inner) / (crest - inner))
		} else {
			peak * (1.0 - (r - crest) / (outer - crest)).pow(2.3)
		}
	}

	fun rimColumnRaw(dx: Double, dz: Double, radius: Double, blastId: ULong): Double {
		val peak = rimPeak(radius)
		if (peak <= 0.0) return 0.0
		val r = sqrt(dx * dx + dz * dz)
		if (r > radius * BlastConstants.RIM_REACH) return 0.0
		val theta = atan2(dz, dx)
		val angLobe = angularNoise(theta, blastId xor 0xA11CEuL)
		val angReach = angularNoise(theta, blastId xor 0xBEEFuL)
		val broadScale = (radius * 0.28).coerceIn(5.0, 22.0)
		val detailScale = (radius * 0.10).coerceIn(2.5, 8.0)
		val broad = valueNoise2d(dx, dz, broadScale, blastId xor 0x1111uL)
		val detail = valueNoise2d(dx, dz, detailScale, blastId xor 0x2222uL)
		val inner = radius * (1.00 + 0.07 * detail)
		val crest = inner + radius * (0.06 + 0.05 * broad)
		val outer = min(
			crest + radius * (0.14 + 0.22 * (0.6 * angReach + 0.4 * broad)),
			radius * BlastConstants.RIM_REACH
		)
		val env = rimHeight(r, inner, crest, outer, peak)
		val shape = 0.50 * angLobe + 0.35 * broad + 0.15 * detail
		val amp = ((shape - 0.26) / 0.74).coerceIn(0.0, 1.0)
		return env * amp * (0.85 + 0.55 * detail)
	}

	fun slumpTicks(radius: Double): Int =
		min(60.0 + radius * 1.5, 600.0).toInt()

	fun predict(
		at: DoubleArray,
		velocity: DoubleArray,
		ground: Double,
		tick: Int,
		center: DoubleArray,
		yieldTnt: Float,
		profile: BlastProfile = BlastProfile.STANDARD,
	): Impact? {
		val flight = Trail(at[0], at[1], at[2], velocity[0], velocity[1], velocity[2], 0)
		while (flight.age < 300) {
			flight.advance()
			if (flight.vy < 0.0 && flight.y <= ground) {
				val speed = sqrt(flight.vx * flight.vx + flight.vy * flight.vy + flight.vz * flight.vz)
				val dx = flight.x - center[0]
				val dz = flight.z - center[2]
				val r = sqrt(dx * dx + dz * dz)
				if (speed < BlastConstants.IMPACT_SPEED || r < craterRadius(yieldTnt, profile = profile) * 1.1) {
					return null
				}
				return Impact(
					due = tick + max(flight.age - 1, 0),
					x = flight.x,
					y = flight.y,
					z = flight.z,
					radius = min(1.0 + speed * 0.8, 3.0),
				)
			}
		}
		return null
	}

	/** Large debris uses the existing impact path only when its predicted crater stays small and bounded. */
	fun isLargeDebrisImpact(impact: Impact): Boolean =
		impact.x.isFinite() && impact.y.isFinite() && impact.z.isFinite() &&
		impact.radius.isFinite() && impact.radius in BlastConstants.LARGE_DEBRIS_IMPACT_RADIUS..3.0

	/**
	 * A qualifying simulated trajectory belongs to a full FallingBlockEntity, not a particle crumb.
	 * Give that block the minimum small-crater radius while keeping the existing 2..3 block bound.
	 */
	internal fun impactForLargeFallingBlock(predicted: Impact?): Impact? {
		if (predicted == null) return null
		if (!predicted.x.isFinite() || !predicted.y.isFinite() || !predicted.z.isFinite() ||
			!predicted.radius.isFinite() || predicted.radius !in 1.0..3.0
		) return null
		return predicted.copy(radius = max(predicted.radius, BlastConstants.LARGE_DEBRIS_IMPACT_RADIUS))
			.takeIf(::isLargeDebrisImpact)
	}

	private val FRAGILE_EXACT = setOf(
		"short_grass", "grass", "tall_grass", "fern", "large_fern", "dead_bush", "bush",
		"firefly_bush", "short_dry_grass", "tall_dry_grass", "vine", "snow", "sweet_berry_bush",
		"sugar_cane", "bamboo", "bamboo_sapling", "cactus", "cactus_flower", "moss_carpet", "azalea",
		"flowering_azalea", "hanging_roots", "glow_lichen", "pink_petals", "wildflowers",
		"leaf_litter", "dandelion", "poppy", "blue_orchid", "allium", "azure_bluet", "oxeye_daisy",
		"cornflower", "lily_of_the_valley", "sunflower", "lilac", "rose_bush", "peony", "torchflower",
		"pitcher_plant", "wither_rose", "open_eyeblossom", "closed_eyeblossom", "brown_mushroom",
		"red_mushroom", "wheat", "carrots", "potatoes", "beetroots", "melon", "pumpkin",
		"carved_pumpkin", "jack_o_lantern", "lily_pad", "glass", "glass_pane", "tinted_glass",
		"cocoa", "big_dripleaf", "big_dripleaf_stem", "small_dripleaf", "spore_blossom", "torch",
		"wall_torch", "soul_torch", "soul_wall_torch", "redstone_torch", "redstone_wall_torch",
		"lantern", "soul_lantern", "flower_pot", "cobweb", "ice", "frosted_ice", "hay_block",
		"ladder", "scaffolding", "rail", "powered_rail", "detector_rail", "activator_rail",
		"tripwire", "tripwire_hook", "lever", "candle", "sea_pickle", "weeping_vines",
		"weeping_vines_plant", "twisting_vines", "twisting_vines_plant", "crimson_roots",
		"warped_roots", "nether_sprouts", "crimson_fungus", "warped_fungus", "kelp_block",
	)
	private val FRAGILE_ENDS = listOf(
		"_leaves", "_sapling", "_tulip", "_stained_glass", "_stained_glass_pane", "_wool",
		"_carpet", "_candle", "_coral", "_coral_fan", "_coral_wall_fan",
	)
	private val WOOD_EXACT = setOf(
		"bamboo_block", "stripped_bamboo_block", "bamboo_mosaic", "bamboo_mosaic_stairs",
		"bamboo_mosaic_slab", "crafting_table", "bookshelf", "composter", "note_block", "loom",
		"cartography_table", "fletching_table", "smithing_table", "dried_kelp_block", "target",
		"mushroom_stem",
	)
	private val WOOD_ENDS = listOf("_log", "_wood", "_stem", "_hyphae", "_mushroom_block")
	private val WOODS = listOf(
		"oak", "spruce", "birch", "jungle", "acacia", "dark_oak", "mangrove", "cherry", "pale_oak",
		"bamboo", "crimson", "warped",
	)
	private val WOOD_PARTS = setOf(
		"planks", "stairs", "slab", "fence", "fence_gate", "door", "trapdoor", "pressure_plate",
		"button",
	)
	private val SOIL_EXACT = setOf(
		"grass_block", "dirt", "coarse_dirt", "podzol", "mycelium", "rooted_dirt", "mud", "sand",
		"red_sand", "gravel", "snow_block", "moss_block", "dirt_path", "farmland", "clay",
		"pale_moss_block", "suspicious_sand", "suspicious_gravel",
	)
	private val MASONRY_EXACT = setOf(
		"bricks", "cobblestone", "mossy_cobblestone", "cobbled_deepslate", "stone_bricks",
		"mossy_stone_bricks", "cracked_stone_bricks", "chiseled_stone_bricks", "mud_bricks",
		"packed_mud", "terracotta", "cut_sandstone", "chiseled_sandstone", "smooth_sandstone",
		"cut_red_sandstone", "chiseled_red_sandstone", "smooth_red_sandstone", "smooth_stone",
		"quartz_block", "quartz_bricks", "quartz_pillar", "smooth_quartz", "chiseled_quartz_block",
		"purpur_block", "purpur_pillar", "prismarine", "prismarine_bricks", "dark_prismarine",
		"polished_andesite", "polished_diorite", "polished_granite", "polished_deepslate",
		"polished_blackstone", "polished_tuff", "polished_basalt", "chiseled_deepslate",
		"chiseled_tuff", "chiseled_polished_blackstone", "infested_stone_bricks", "glowstone",
		"sea_lantern", "bone_block",
	)
	private val MASONRY_ENDS = listOf(
		"_bricks", "_tiles", "_concrete", "_concrete_powder", "_terracotta", "_stairs", "_slab", "_wall",
	)
	private val HOLDING = listOf(
		"_sign", "_hanging_sign", "_bed", "_banner", "_shulker_box", "chest", "barrel", "furnace",
		"smoker", "hopper", "dispenser", "dropper", "lectern", "jukebox", "beehive", "bee_nest",
		"spawner", "beacon", "bell", "campfire", "brewing_stand", "enchanting_table",
		"chiseled_bookshelf", "decorated_pot", "crafter", "_head", "_skull",
	)

	/**
	 * Claude M18: memoized. coverOf is a pure function of the block name, but it builds strings for every
	 * wood type on each call, and the lift pass calls it for 40 blocks of every column it tears up.
	 */
	private val coverCache = java.util.concurrent.ConcurrentHashMap<String, Cover>()

	fun coverOf(fullName: String): Cover = coverCache.getOrPut(fullName) { coverOfUncached(fullName) }

	/**
	 * Fallback for a block from another mod that no tag placed: its blast resistance picks the tier, measured
	 * against vanilla (glass 0.3, planks 3, stone and bricks 6, obsidian 1200).
	 */
	fun coverByResistance(resistance: Float): Cover = when {
		!resistance.isFinite() || resistance < 0.0f -> Cover.HARD
		resistance < 1.0f -> Cover.breaks(BlastConstants.FRAGILE)
		resistance <= 3.0f -> Cover.breaks(BlastConstants.WOOD)
		resistance <= 6.0f -> Cover.breaks(BlastConstants.MASONRY)
		else -> Cover.HARD
	}

	private fun coverOfUncached(fullName: String): Cover {
		if (!fullName.startsWith("minecraft:")) return Cover.HARD
		val name = fullName.removePrefix("minecraft:")
		if (HOLDING.any { name.endsWith(it) }) return Cover.HARD
		val woodenPart = WOODS.any { wood ->
			name.startsWith("${wood}_") && name.removePrefix("${wood}_") in WOOD_PARTS
		}
		return when {
			name == "air" || name == "cave_air" || name == "void_air" || name == "light" -> Cover.AIR
			name == "water" || name == "lava" || name == "bubble_column" ||
				name == "seagrass" || name == "tall_seagrass" || name == "kelp" || name == "kelp_plant" -> Cover.FLUID
			name in SOIL_EXACT -> Cover.breaks(BlastConstants.SOIL)
			name in FRAGILE_EXACT || FRAGILE_ENDS.any { name.endsWith(it) } -> Cover.breaks(BlastConstants.FRAGILE)
			name in WOOD_EXACT || WOOD_ENDS.any { name.endsWith(it) } || woodenPart -> Cover.breaks(BlastConstants.WOOD)
			name in MASONRY_EXACT || MASONRY_ENDS.any { name.endsWith(it) } -> Cover.breaks(BlastConstants.MASONRY)
			else -> Cover.HARD
		}
	}

	private val LIGHT_WOOD_SUFFIXES = listOf("_planks", "_slab", "_fence", "_fence_gate", "_trapdoor", "_stairs")
	private val LIGHT_EXACT = setOf(
		"snow_block", "moss_block", "pale_moss_block", "bookshelf", "crafting_table",
		"bamboo_block", "stripped_bamboo_block", "bamboo_mosaic", "bamboo_mosaic_stairs",
		"bamboo_mosaic_slab", "note_block", "composter", "loom", "cartography_table",
		"fletching_table", "smithing_table", "dried_kelp_block", "target",
	)

	private val FOLIAGE_EXACT = setOf(
		"short_grass", "grass", "tall_grass", "fern", "large_fern", "dead_bush", "bush",
		"firefly_bush", "short_dry_grass", "tall_dry_grass", "vine", "sweet_berry_bush",
		"sugar_cane", "bamboo", "bamboo_sapling", "cactus_flower", "moss_carpet", "pale_moss_carpet",
		"azalea", "flowering_azalea", "hanging_roots", "glow_lichen", "pink_petals", "wildflowers",
		"leaf_litter", "dandelion", "poppy", "blue_orchid", "allium", "azure_bluet", "oxeye_daisy",
		"cornflower", "lily_of_the_valley", "sunflower", "lilac", "rose_bush", "peony", "torchflower",
		"pitcher_plant", "wither_rose", "open_eyeblossom", "closed_eyeblossom", "brown_mushroom",
		"red_mushroom", "wheat", "carrots", "potatoes", "beetroots", "lily_pad", "cocoa",
		"big_dripleaf", "big_dripleaf_stem", "small_dripleaf", "spore_blossom", "weeping_vines",
		"weeping_vines_plant", "twisting_vines", "twisting_vines_plant", "crimson_roots",
		"warped_roots", "nether_sprouts", "crimson_fungus", "warped_fungus", "pale_hanging_moss",
	)
	private val FOLIAGE_ENDS = listOf("_leaves", "_sapling", "_tulip")

	/**
	 * Leaves and plants. The shock front shreds them where they stand (block particles only);
	 * they are never thrown as falling blocks, which looked like floating leaf and grass cubes.
	 */
	fun isFoliage(name: String): Boolean {
		val bare = name.removePrefix("minecraft:")
		return bare in FOLIAGE_EXACT || FOLIAGE_ENDS.any { bare.endsWith(it) }
	}

	fun isLightBlock(name: String): Boolean {
		if (!name.startsWith("minecraft:") || !mayFly(name)) return false
		val cover = coverOf(name)
		if (cover.kind == CoverKind.AIR || cover.kind == CoverKind.FLUID || cover.kind == CoverKind.HARD) {
			return false
		}
		if (cover.breakTier == BlastConstants.FRAGILE) return true
		val bare = name.removePrefix("minecraft:")
		return bare in LIGHT_EXACT || LIGHT_WOOD_SUFFIXES.any { bare.endsWith(it) }
	}

	fun isGroundCover(name: String): Boolean {
		if (!name.startsWith("minecraft:") || isOpen(name) || tntWorth(name) != null) return false
		val cover = coverOf(name)
		return when (cover.kind) {
			CoverKind.BREAKS -> cover.breakTier == BlastConstants.SOIL || cover.breakTier == BlastConstants.MASONRY
			CoverKind.HARD -> {
				val bare = name.removePrefix("minecraft:")
				!isLightBlock(name) &&
					!bare.endsWith("_log") &&
					!bare.endsWith("_wood") &&
					!bare.endsWith("_stem") &&
					!bare.endsWith("_hyphae")
			}
			CoverKind.AIR, CoverKind.FLUID -> false
		}
	}

	fun isBuriedBlast(centerCell: Int3, clusterTopY: Int, look: (Int3) -> String): Boolean {
		val above1 = look(Int3(centerCell.x, clusterTopY + 1, centerCell.z))
		val above2 = look(Int3(centerCell.x, clusterTopY + 2, centerCell.z))
		if (!isGroundCover(above1) && !isGroundCover(above2)) {
			return false
		}
		var solidCount = 0
		for (dx in -1..1) {
			for (dz in -1..1) {
				val p1 = Int3(centerCell.x + dx, clusterTopY + 1, centerCell.z + dz)
				val n1 = look(p1)
				val solid = if (tntWorth(n1) != null) {
					isGroundCover(look(Int3(centerCell.x + dx, clusterTopY + 2, centerCell.z + dz)))
				} else {
					isGroundCover(n1)
				}
				if (solid) solidCount++
			}
		}
		return solidCount >= 5
	}

	fun tornOff(
		blocks: List<Cover>,
		base: Int,
		push: Double,
		tuning: Tuning = BlastConfig.get(),
		buried: Boolean = false,
	): Pair<Int, Int>? {
		val bottom = base - blocks.size
		var top: Int? = null
		var low: Int? = null
		for (i in blocks.indices.reversed()) {
			val y = bottom + i
			val cover = blocks[i]
			when (cover.kind) {
				CoverKind.AIR -> {}
				CoverKind.BREAKS -> {
					if (cover.breakTier == BlastConstants.SOIL && !buried) {
						break
					}
					if (push >= tuning.breaksAt[cover.breakTier]) {
						if (top == null) top = y
						low = y
						if (cover.breakTier == BlastConstants.SOIL) break
					} else {
						break
					}
				}
				CoverKind.FLUID, CoverKind.HARD -> break
			}
		}
		return if (low != null && top != null) (low to top) else null
	}

	fun mayFly(name: String): Boolean {
		val bare = name.removePrefix("minecraft:")
		return !(bare.endsWith("_door") || bare in setOf(
			"tall_grass", "large_fern", "sunflower", "lilac", "rose_bush", "peony",
			"pitcher_plant", "tall_dry_grass", "small_dripleaf", "big_dripleaf"
		))
	}

	fun fuseTicks(yieldTnt: Float, tuning: Tuning = BlastConfig.get()): Int {
		val clamped = min(yieldTnt, BlastConstants.MAX_YIELD)
		val reach = min(rawShockRange(clamped), tuning.destructionMaxRadius.toDouble())
		val farther = max(reach - shockRange(BlastConstants.BASE_SIZE).toDouble(), 0.0)
		val ticks = BlastConstants.FUSE_TICKS.toDouble() + farther / tuning.escapeSpeed.toDouble() * 20.0
		return min(ticks, Short.MAX_VALUE.toDouble()).roundToInt()
	}

	fun boundsOf(cluster: List<Int3>, cell: Int3): Pair<Int3, Int3> {
		var loX = cell.x; var loY = cell.y; var loZ = cell.z
		var hiX = cell.x; var hiY = cell.y; var hiZ = cell.z
		for (p in cluster) {
			if (p.x < loX) loX = p.x
			if (p.y < loY) loY = p.y
			if (p.z < loZ) loZ = p.z
			if (p.x > hiX) hiX = p.x
			if (p.y > hiY) hiY = p.y
			if (p.z > hiZ) hiZ = p.z
		}
		return Int3(loX, loY, loZ) to Int3(hiX, hiY, hiZ)
	}

	fun inBox(lo: Int3, hi: Int3, pos: Int3, margin: Int): Boolean =
		pos.x in (lo.x - margin)..(hi.x + margin) &&
			pos.y in (lo.y - margin)..(hi.y + margin) &&
			pos.z in (lo.z - margin)..(hi.z + margin)

	fun holdArea(cell: Int3, cluster: List<Int3>, mass: Long, tuning: Tuning = BlastConfig.get()): List<Int2> {
		val seen = HashSet<Int2>()
		val out = mutableListOf<Int2>()
		fun add(chunk: Int2) {
			if (seen.add(chunk)) out.add(chunk)
		}
		val cx = cell.x shr 4
		val cz = cell.z shr 4
		for (dx in -1..1) {
			for (dz in -1..1) {
				add(Int2(cx + dx, cz + dz))
			}
		}
		val ofMass = HashSet<Int2>()
		for (p in cluster) {
			ofMass.add(Int2(p.x shr 4, p.z shr 4))
		}
		val sortedMass = ofMass.sortedWith(compareBy<Int2> { it.x }.thenBy { it.z })
		for (c in sortedMass) {
			for (dx in -1..1) {
				for (dz in -1..1) {
					add(Int2(c.x + dx, c.z + dz))
				}
			}
		}
		val yieldTnt = min(mass.toFloat(), BlastConstants.MAX_YIELD)
		val size = visualSize(yieldTnt, tuning)
		val reach = maxOf(
			scorchEnd(yieldTnt, tuning),
			rimReach(yieldTnt, tuning),
			liftsTo(yieldTnt, size, tuning),
			firesTo(yieldTnt, size, tuning)
		) + 16.0
		val r = ceil(reach / 16.0).toInt().coerceIn(1, tuning.holdChunks)
		for (dx in -r..r) {
			for (dz in -r..r) {
				if (dx * dx + dz * dz <= r * r) {
					add(Int2(cx + dx, cz + dz))
				}
			}
		}
		return out
	}

	fun stillDigging(b: BlastState, tuning: Tuning = BlastConfig.get()): Pair<DoubleArray, Double>? {
		val radius = craterRadius(b.yieldTnt, tuning, b.profile)
		val scorched = if (tuning.scorch) scorchEnd(b.yieldTnt, tuning, b.profile) else 0.0
		val lifted = liftsTo(b.yieldTnt, b.size, tuning)
		val fired = firesTo(b.yieldTnt, b.size, tuning, b.profile)
		val rimmed = if (b.noCrater) 0.0 else rimReach(b.yieldTnt, tuning, b.profile)
		val dug = b.noCrater || b.carved >= radius * 1.1
		val slumping = !b.noCrater && radius >= 6.0 && b.slumped < slumpTicks(radius)
		var landing = 0.0
		for (imp in b.impacts) {
			val dx = imp.x - b.center[0]
			val dz = imp.z - b.center[2]
			val d = sqrt(dx * dx + dz * dz) + imp.radius
			if (d > landing) landing = d
		}
		val busy = !dug || slumping || b.impacts.isNotEmpty() ||
			b.scorched < scorched || b.lifted < lifted || b.rimmed < rimmed || b.fired < fired
		if (!busy) return null
		return b.center to (maxOf(rimmed, scorched, lifted, fired, landing) + 16.0)
	}

	fun countdownSecs(left: Int, tps: Float): Int {
		val safeTps = if (tps.isFinite()) max(tps, 1.0f) else 20.0f
		return ceil(max(left, 0).toFloat() / safeTps).toInt()
	}

	fun keptRate(rate: Float, mspt: Double): Float {
		if (!rate.isFinite() || rate <= 0.0f) return 20.0f
		return if (mspt.isFinite() && mspt * rate.toDouble() > 1000.0) {
			(1000.0 / mspt).toFloat()
		} else {
			rate
		}
	}

	fun grouped(n: Long): String {
		val absStr = if (n == Long.MIN_VALUE) "9223372036854775808" else abs(n).toString()
		val sb = StringBuilder(absStr.length + absStr.length / 3 + 1)
		if (n < 0) sb.append('-')
		for (i in absStr.indices) {
			if (i > 0 && (absStr.length - i) % 3 == 0) sb.append(',')
			sb.append(absStr[i])
		}
		return sb.toString()
	}

	private fun formatUnitValue(value: Double, unit: String): String {
		if (value >= 100.0) {
			return "${value.roundToLong()} $unit"
		}
		val tenths = (value * 10.0).roundToLong()
		if (tenths >= 1000L) {
			return "${(tenths + 5L) / 10L} $unit"
		}
		return if (tenths % 10L == 0L) {
			"${tenths / 10L} $unit"
		} else {
			"${tenths / 10L}.${tenths % 10L} $unit"
		}
	}

	fun formatYield(yieldKg: Double): String {
		if (!yieldKg.isFinite() || yieldKg <= 0.0) return "0 kg"
		return when {
			yieldKg < 1_000.0 -> formatUnitValue(yieldKg, "kg")
			yieldKg < 1_000_000.0 -> formatUnitValue(yieldKg / 1_000.0, "t")
			yieldKg < 1_000_000_000.0 -> formatUnitValue(yieldKg / 1_000_000.0, "kt")
			else -> formatUnitValue(yieldKg / 1_000_000_000.0, "Mt")
		}
	}

	fun formatYield(yieldKg: Float): String = formatYield(yieldKg.toDouble())

	fun formatYield(yieldKg: Long): String = formatYield(yieldKg.toDouble())

	fun countdownText(mass: Long, secs: Int, tuning: Tuning = BlastConfig.get()): String {
		val yieldTnt = min(mass.toFloat(), BlastConstants.MAX_YIELD)
		val size = visualSize(yieldTnt, tuning)
		val reach = destructionShockRange(yieldTnt, size, ShockProfile.STANDARD, tuning).roundToLong()
		return "${formatYield(mass)}: explodes in $secs s, reach ${grouped(reach)} blocks"
	}

	fun wentOffText(mass: Long, dist: Double, tuning: Tuning = BlastConfig.get()): String {
		val yieldTnt = min(mass.toFloat(), BlastConstants.MAX_YIELD)
		val size = visualSize(yieldTnt, tuning)
		val reach = destructionShockRange(yieldTnt, size, ShockProfile.STANDARD, tuning)
		val massStr = formatYield(mass)
		if (dist > reach) {
			return "$massStr went off! You are out of its reach (${grouped(reach.roundToLong())} blocks)"
		}
		val secs = ceil(dist / shockSpeed(size).toDouble()).toLong()
		return if (secs <= 0L) {
			"$massStr went off!"
		} else {
			"$massStr went off! The shockwave reaches you in $secs s"
		}
	}
}
