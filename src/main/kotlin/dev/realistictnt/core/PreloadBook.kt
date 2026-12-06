package dev.realistictnt.core

/**
 * One temporary reservation per key (a player), each with a deadline in ticks. Pure bookkeeping: the caller
 * acquires and releases the real chunk tickets for the values it gets back.
 */
class PreloadBook<K, V>(private val ttlTicks: Long) {
	private class Slot<V>(val value: V, var expiresAt: Long)

	private val slots = LinkedHashMap<K, Slot<V>>()

	val size: Int get() = slots.size

	fun get(key: K): V? = slots[key]?.value

	/**
	 * Stores [value] for [key] and restarts its deadline. Returns the value it replaced, which the caller must
	 * release unless it equals [value] (then nothing changed but the deadline).
	 */
	fun set(key: K, value: V, now: Long): V? {
		val previous = slots.put(key, Slot(value, now + ttlTicks))
		return previous?.value
	}

	/** Removes and returns the value for [key]. */
	fun take(key: K): V? = slots.remove(key)?.value

	/** Removes and returns every entry whose deadline has passed. */
	fun takeExpired(now: Long): List<Pair<K, V>> {
		val out = ArrayList<Pair<K, V>>()
		val it = slots.entries.iterator()
		while (it.hasNext()) {
			val (k, s) = it.next()
			if (now >= s.expiresAt) {
				out.add(k to s.value)
				it.remove()
			}
		}
		return out
	}

	/** Removes and returns every entry for which [drop] is true. */
	fun takeWhere(drop: (K, V) -> Boolean): List<Pair<K, V>> {
		val out = ArrayList<Pair<K, V>>()
		val it = slots.entries.iterator()
		while (it.hasNext()) {
			val (k, s) = it.next()
			if (drop(k, s.value)) {
				out.add(k to s.value)
				it.remove()
			}
		}
		return out
	}
}
