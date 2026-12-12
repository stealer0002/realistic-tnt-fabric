package dev.realistictnt.core

/** Lets each key through at most once every [intervalTicks]. Pure bookkeeping, keyed by player. */
class RateGate<K>(private val intervalTicks: Long) {
	private val last = HashMap<K, Long>()

	fun tryPass(key: K, now: Long): Boolean {
		val prev = last[key]
		// now < prev: the clock restarted (a new integrated server after quit to title), so let it through.
		if (prev != null && now >= prev && now - prev < intervalTicks) return false
		last[key] = now
		return true
	}

	/** Ticks until [key] may pass again, 0 when it may pass now. */
	fun waitLeft(key: K, now: Long): Long {
		val prev = last[key] ?: return 0
		if (now < prev) return 0
		return (intervalTicks - (now - prev)).coerceAtLeast(0)
	}

	fun forget(key: K) {
		last.remove(key)
	}
}
