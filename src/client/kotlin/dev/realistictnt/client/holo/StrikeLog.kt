package dev.realistictnt.client.holo

/**
 * Strikes launched from the notebook in this game session, per world + dimension, so the map can
 * mark where earlier bombs fell and the player can re-target one. Cleared on disconnect.
 */
object StrikeLog {
	data class Entry(val x: Int, val z: Int, val code: String, val yieldLabel: String)

	/** Strikes kept per world + dimension; the oldest drops off. */
	const val MAX = 12

	private val byKey = HashMap<String, ArrayDeque<Entry>>()

	fun add(key: String, entry: Entry) {
		val list = byKey.getOrPut(key) { ArrayDeque() }
		list.addLast(entry)
		while (list.size > MAX) list.removeFirst()
	}

	fun of(key: String): List<Entry> = byKey[key]?.toList() ?: emptyList()

	fun clear() = byKey.clear()
}
