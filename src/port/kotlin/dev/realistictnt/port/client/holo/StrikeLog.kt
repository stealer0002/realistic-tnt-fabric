package dev.realistictnt.port.client.holo

object StrikeLog {
	data class Entry(val x: Int, val z: Int, val code: String, val yieldLabel: String)

	const val MAX = 12

	private val byKey = HashMap<String, ArrayDeque<Entry>>()

	fun add(key: String, entry: Entry) {
		val list = byKey.getOrPut(key) { ArrayDeque() }
		list.addLast(entry)
		while (list.size > MAX) list.removeFirst()
	}

	private var pending: Pair<String, Entry>? = null

	fun expect(key: String, entry: Entry) {
		pending = key to entry
	}

	fun onLaunched(x: Int, z: Int) {
		val (key, entry) = pending ?: return
		if (entry.x != x || entry.z != z) return
		pending = null
		add(key, entry)
	}

	fun of(key: String): List<Entry> = byKey[key]?.toList() ?: emptyList()

	fun clear() {
		byKey.clear()
		pending = null
	}
}
