package dev.realistictnt.core

import java.util.TreeMap

sealed interface ToggleResult {
	data class Linked(val total: Int) : ToggleResult
	data class Unlinked(val total: Int) : ToggleResult
	data class Full(val max: Int) : ToggleResult
}

data class DetonatorLinks(
	private val byDim: TreeMap<String, MutableList<Int3>> = TreeMap()
) {
	private val worthByPos: MutableMap<Pair<String, Int3>, Long> = HashMap()

	fun total(): Int = byDim.values.sumOf { it.size }

	fun isEmpty(): Boolean = total() == 0

	fun contains(dimension: String, pos: Int3): Boolean =
		byDim[dimension]?.contains(pos) == true

	fun worthOf(dimension: String, pos: Int3): Long =
		worthByPos[dimension to pos] ?: 1L

	fun setWorth(dimension: String, pos: Int3, worth: Long): Boolean {
		if (!contains(dimension, pos)) return false
		val clamped = worth.coerceAtLeast(1L)
		val key = dimension to pos
		if (worthByPos[key] == clamped) return false
		worthByPos[key] = clamped
		return true
	}

	fun toggle(dimension: String, pos: Int3, worth: Long = 1L): ToggleResult {
		val list = byDim[dimension]
		if (list != null) {
			val idx = list.indexOf(pos)
			if (idx >= 0) {
				list.removeAt(idx)
				worthByPos.remove(dimension to pos)
				if (list.isEmpty()) {
					byDim.remove(dimension)
				}
				return ToggleResult.Unlinked(total())
			}
		}
		if (total() >= BlastConstants.MAX_LINKS) {
			return ToggleResult.Full(BlastConstants.MAX_LINKS)
		}
		byDim.getOrPut(dimension) { mutableListOf() }.add(pos)
		worthByPos[dimension to pos] = worth.coerceAtLeast(1L)
		return ToggleResult.Linked(total())
	}

	fun positionsIn(dimension: String): List<Int3> =
		byDim[dimension]?.toList() ?: emptyList()

	fun entries(): List<Pair<String, Int3>> = buildList {
		for ((dim, list) in byDim) {
			for (pos in list) {
				add(dim to pos)
			}
		}
	}

	fun byDimension(): Map<String, IntArray> = byDim.mapValues { (_, list) ->
		val flat = IntArray(list.size * 3)
		for (i in list.indices) {
			val p = list[i]
			flat[i * 3] = p.x
			flat[i * 3 + 1] = p.y
			flat[i * 3 + 2] = p.z
		}
		flat
	}

	fun worthsByDimension(): Map<String, LongArray> = byDim.mapValues { (dim, list) ->
		LongArray(list.size) { i -> worthByPos[dim to list[i]] ?: 1L }
	}

	fun clear() {
		byDim.clear()
		worthByPos.clear()
	}

	fun copy(): DetonatorLinks {
		val cloned = TreeMap<String, MutableList<Int3>>()
		for ((dim, list) in byDim) {
			cloned[dim] = list.toMutableList()
		}
		val out = DetonatorLinks(cloned)
		out.worthByPos.putAll(worthByPos)
		return out
	}

	companion object {
		fun fromRawMap(
			raw: Map<String, IntArray>?,
			rawWorths: Map<String, LongArray>? = null,
		): DetonatorLinks {
			val out = DetonatorLinks()
			if (raw == null) return out
			var count = 0
			for ((dim, coords) in raw) {
				if (count >= BlastConstants.MAX_LINKS) break
				val worths = rawWorths?.get(dim)
				val triples = coords.size / 3
				for (i in 0 until triples) {
					if (count >= BlastConstants.MAX_LINKS) break
					val pos = Int3(coords[i * 3], coords[i * 3 + 1], coords[i * 3 + 2])
					val list = out.byDim.getOrPut(dim) { mutableListOf() }
					if (!list.contains(pos)) {
						list.add(pos)
						val w = worths?.getOrNull(i)?.coerceAtLeast(1L) ?: 1L
						out.worthByPos[dim to pos] = w
						count++
					}
				}
			}
			return out
		}

		fun fireSummary(lit: Int, missing: Int, unloaded: Int): String {
			val skipped = mutableListOf<String>()
			if (missing > 0) skipped.add("$missing missing")
			if (unloaded > 0) skipped.add("$unloaded in unloaded chunks")
			return if (lit > 0) {
				if (skipped.isEmpty()) {
					"Detonator: lit $lit TNT (5 s fuse)"
				} else {
					"Detonator: lit $lit TNT (5 s fuse; ${skipped.joinToString(", ")})"
				}
			} else if (skipped.isEmpty()) {
				"Detonator: no TNT linked"
			} else {
				"Detonator: no TNT lit (${skipped.joinToString(", ")})"
			}
		}
	}
}
