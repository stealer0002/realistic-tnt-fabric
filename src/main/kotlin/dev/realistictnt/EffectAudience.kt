package dev.realistictnt

import java.util.IdentityHashMap

/** One instance per effect. A new connection may have the same UUID as a previous viewer. */
internal class EffectAudience<T : Any> {
	private var previous = IdentityHashMap<T, Boolean>()
	private var current = IdentityHashMap<T, Boolean>()

	fun entering(viewer: T): Boolean =
		current.put(viewer, true) == null && !previous.containsKey(viewer)

	/** Advance even with no viewers, so re-entry sends a fresh snapshot. */
	fun endTick() {
		previous.clear()
		val spare = previous
		previous = current
		current = spare
	}
}
