package dev.realistictnt.core

import kotlin.math.max

/**
 * Pure rules for structural collapse: which blocks hold a building up, how far each material can span
 * without a support under it, and the bounded support search run from a block that just lost a neighbour.
 *
 * Support model: a block stands when a path of solid structural blocks leads from it to natural ground
 * ([Kind.ANCHOR]). Going down a column is free (a pillar or wall carries its load), every step sideways or
 * upwards (hanging) costs 1, and the path may cost at most the block's span. So a plank floor spans 5 blocks
 * from the nearest wall, brickwork 7, and anything wider sags in and falls, cascading block by block.
 */
object CollapseMath {
	enum class Kind {
		/** Air, fluids and anything that carries nothing. */
		EMPTY,

		/** Natural ground and unbreakable blocks: always supported, supports everything on it. */
		ANCHOR,

		/** Built blocks: need a path to an anchor. */
		STRUCTURE,

		/** Plants, torches, signs and other attachments: carry nothing and fall with what holds them. */
		LOOSE,
	}

	enum class Verdict { SUPPORTED, FALLS, ISLAND }

	class Result(val verdict: Verdict, val island: LongArray = LongArray(0), val visited: Int = 0)

	const val SPAN_FRAGILE: Int = 2
	const val SPAN_WOOD: Int = 5
	const val SPAN_MASONRY: Int = 7
	const val SPAN_HARD: Int = 8

	/** Search size past which a block is assumed to be supported (keeps a check cheap; errs on standing). */
	const val MAX_SEARCH_NODES: Int = 768

	private val ANCHOR_EXACT = setOf(
		"stone", "granite", "diorite", "andesite", "deepslate", "tuff", "calcite", "dripstone_block",
		"sandstone", "red_sandstone", "netherrack", "basalt", "smooth_basalt", "blackstone", "end_stone",
		"bedrock", "obsidian", "crying_obsidian", "ice", "packed_ice", "blue_ice", "terracotta",
		"amethyst_block", "budding_amethyst", "magma_block", "soul_sand", "soul_soil", "crimson_nylium",
		"warped_nylium", "sculk", "clay", "powder_snow", "mud", "moss_block", "pale_moss_block",
		"gravel", "sand", "red_sand", "suspicious_sand", "suspicious_gravel", "snow_block", "dirt",
		"coarse_dirt", "grass_block", "podzol", "mycelium", "rooted_dirt", "dirt_path", "farmland",
		"raw_iron_block", "raw_copper_block", "raw_gold_block", "glowstone", "reinforced_deepslate",
		"end_portal_frame", "barrier",
	)
	private val COLORS = listOf(
		"white", "orange", "magenta", "light_blue", "yellow", "lime", "pink", "gray", "light_gray",
		"cyan", "purple", "blue", "brown", "green", "red", "black",
	)

	/** Natural ground, by bare block id. Anything not listed is treated as built. */
	fun isNaturalGround(path: String): Boolean {
		if (path in ANCHOR_EXACT) return true
		if (path.endsWith("_ore")) return true
		if (path.startsWith("infested_")) return true
		if (path.endsWith("_terracotta") && !path.endsWith("_glazed_terracotta") &&
			COLORS.any { path == "${it}_terracotta" }) return true
		return false
	}

	/** Natural tree trunks: never broken by the structural sweep (the lift pass handles tree tops). */
	fun isTreeTrunk(path: String): Boolean =
		!path.startsWith("stripped_") && (path.endsWith("_log") || path.endsWith("_wood") ||
			path.endsWith("_stem") || path.endsWith("_hyphae") || path.endsWith("_mushroom_block") ||
			path == "mushroom_stem")

	/** Span (max sideways/hanging steps to a support) of a built block of break [tier] ([Cover.breakTier], -1 = hard). */
	fun spanFor(tier: Int): Int = when (tier) {
		BlastConstants.FRAGILE -> SPAN_FRAGILE
		BlastConstants.WOOD -> SPAN_WOOD
		BlastConstants.MASONRY -> SPAN_MASONRY
		else -> SPAN_HARD
	}

	/**
	 * Chance that a built block of break threshold [threshold] gives way under [push]: none below 90% of the
	 * threshold, sure at 125%, so a wall on the edge of the range is torn open in places, not erased.
	 */
	fun breakChance(push: Double, threshold: Double): Double {
		if (threshold <= 0.0) return 1.0
		val t = (push / threshold - 0.9) / 0.35
		return t.coerceIn(0.0, 1.0)
	}

	fun pack(x: Int, y: Int, z: Int): Long =
		((x.toLong() and 0x3FFFFFF) shl 38) or ((z.toLong() and 0x3FFFFFF) shl 12) or (y.toLong() and 0xFFF)

	fun unpackX(p: Long): Int = (p shr 38).toInt()
	fun unpackY(p: Long): Int = ((p shl 52) shr 52).toInt()
	fun unpackZ(p: Long): Int = ((p shl 26) shr 38).toInt()

	private val SIDES = arrayOf(intArrayOf(1, 0, 0), intArrayOf(-1, 0, 0), intArrayOf(0, 0, 1), intArrayOf(0, 0, -1))

	/**
	 * Support search from the [Kind.STRUCTURE] block at ([x], [y], [z]) with path budget [span] (0-1 BFS).
	 *
	 * - [Verdict.SUPPORTED]: an anchor (or a column that can't be read, [kindAt] returning null) is reachable, or
	 *   the search grew past [maxNodes].
	 * - [Verdict.ISLAND]: the whole connected structure was explored without reaching ground and nothing was cut
	 *   by the span: every block in [Result.island] floats and can come down together.
	 * - [Verdict.FALLS]: no support within the span; only this block is known to fall (its neighbours are checked
	 *   again after it goes).
	 */
	fun search(
		x: Int,
		y: Int,
		z: Int,
		span: Int,
		kindAt: (Int, Int, Int) -> Kind?,
		maxNodes: Int = MAX_SEARCH_NODES,
		minY: Int = -2048,
	): Result {
		val start = pack(x, y, z)
		val best = HashMap<Long, Int>()
		val deque = ArrayDeque<Long>()
		best[start] = 0
		deque.addFirst(start)
		var pruned = false
		val budget = max(0, span)
		while (deque.isNotEmpty()) {
			val p = deque.removeFirst()
			val cost = best[p]!!
			val px = unpackX(p)
			val py = unpackY(p)
			val pz = unpackZ(p)
			// Down (free), sides and up (cost 1).
			for (dir in 0 until 6) {
				val nx: Int
				val ny: Int
				val nz: Int
				val step: Int
				when (dir) {
					0 -> { nx = px; ny = py - 1; nz = pz; step = 0 }
					5 -> { nx = px; ny = py + 1; nz = pz; step = 1 }
					else -> {
						val d = SIDES[dir - 1]
						nx = px + d[0]; ny = py; nz = pz + d[2]; step = 1
					}
				}
				if (ny < minY) return Result(Verdict.SUPPORTED, visited = best.size)
				val kind = kindAt(nx, ny, nz) ?: return Result(Verdict.SUPPORTED, visited = best.size)
				when (kind) {
					Kind.ANCHOR -> return Result(Verdict.SUPPORTED, visited = best.size)
					Kind.EMPTY, Kind.LOOSE -> continue
					Kind.STRUCTURE -> {
						val nc = cost + step
						val key = pack(nx, ny, nz)
						val seen = best[key]
						if (seen != null && seen <= nc) continue
						if (nc > budget) {
							pruned = true
							continue
						}
						best[key] = nc
						if (best.size > maxNodes) return Result(Verdict.SUPPORTED, visited = best.size)
						if (step == 0) deque.addFirst(key) else deque.addLast(key)
					}
				}
			}
		}
		if (pruned) return Result(Verdict.FALLS, visited = best.size)
		return Result(Verdict.ISLAND, best.keys.toLongArray(), best.size)
	}
}
