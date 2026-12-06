package dev.realistictnt.core

import kotlin.math.max
import kotlin.math.min

/**
 * Client-side clock slaved to the server's tick count (Claude M17).
 *
 * The visuals used to age on the client's wall clock while the destruction and the tsunami water
 * advance one server tick at a time, so whenever the server ran below 20 TPS the shock ring and the
 * shader wave raced ahead of the real blocks. The server now reports its tick count for every live
 * blast and wave; between reports the client may run ahead by at most [maxLeadTicks], so a stalled
 * server freezes the visuals instead of leaving them behind. The shown age never goes backwards.
 */
class SyncClock(serverTicks: Int, nowNanos: Long, private val maxLeadTicks: Double = MAX_LEAD_TICKS) {
	private var lastServerTicks: Double = serverTicks.toDouble()
	private var receivedNanos: Long = nowNanos
	private var shownTicks: Double = serverTicks.toDouble()

	/** Server ticks as last reported (no extrapolation). */
	val serverTicks: Double get() = lastServerTicks

	fun onServerTicks(ticks: Int, nowNanos: Long) {
		val t = ticks.toDouble()
		if (t < lastServerTicks) return
		lastServerTicks = t
		receivedNanos = nowNanos
	}

	/** Shifts the receipt time while the client is paused, so the lead does not grow over the pause. */
	fun shift(deltaNanos: Long) {
		receivedNanos += deltaNanos
	}

	/** Age in ticks to show at [nowNanos]: monotone, never more than [maxLeadTicks] past the server. */
	fun ticksAt(nowNanos: Long): Double {
		val elapsed = max(0L, nowNanos - receivedNanos).toDouble() / NANOS_PER_TICK
		val target = lastServerTicks + min(elapsed, maxLeadTicks)
		if (target > shownTicks) shownTicks = target
		return shownTicks
	}

	fun secondsAt(nowNanos: Long): Float = (ticksAt(nowNanos) / 20.0).toFloat()

	companion object {
		const val NANOS_PER_TICK: Double = 50_000_000.0

		/** Reports come every tick; 2.5 ticks of lead hides network jitter without outrunning a stall. */
		const val MAX_LEAD_TICKS: Double = 2.5
	}
}

/** Shock-front bookkeeping shared by server (what it reports) and client (what it draws). */
object ShockSync {
	/**
	 * Ticks the visible front trails the server front: block changes made at the end of a tick reach
	 * the client one tick later and then still have to be re-meshed.
	 */
	const val DELIVERY_LAG_TICKS: Double = 2.0

	/**
	 * Radius the destruction has really reached: the shock front, held back by any ring pass (carve,
	 * lift, rim, scorch, fire) that the per-tick budget has left behind it. Each entry is
	 * (start, end, progress) for one pass. Passes that are done, or that the front has not reached
	 * yet, do not hold the front back.
	 */
	fun destructionFront(front: Double, passes: List<DoubleArray>): Double {
		var cap = front
		for (p in passes) {
			val start = p[0]
			val end = p[1]
			val progress = p[2]
			if (end <= start) continue
			val should = min(front, end)
			if (should <= start) continue
			val reached = max(progress, start)
			if (reached + 1e-6 < should) cap = min(cap, reached)
		}
		return max(cap, 0.0)
	}

	/**
	 * Longest the reported front may wait for budgeted block passes, in ticks. A big blast carves for
	 * a minute or more under the per-tick budget; without this cap the ring, sound, shake and push sat
	 * at the crater edge that long. Past it the shock runs on and the terrain catches up behind.
	 */
	const val MAX_HOLD_TICKS: Double = 20.0

	/** [pinned] (the [destructionFront]) but never more than [MAX_HOLD_TICKS] behind the true [front]. */
	fun heldFront(front: Double, pinned: Double, speed: Double): Double =
		max(pinned, front - speed * MAX_HOLD_TICKS / 20.0).coerceIn(0.0, max(front, 0.0))

	/** Visible front: the age front shifted by the delivery lag, never past what the server reported. */
	fun visibleFront(speed: Double, ageTicks: Double, reportedFront: Double?): Double {
		val byAge = speed * max(0.0, ageTicks - DELIVERY_LAG_TICKS) / 20.0
		return if (reportedFront == null) byAge else min(byAge, reportedFront)
	}

	/**
	 * Furthest entity shockwave radius for tick [ageTicks], matching [visibleFront] so knockback and
	 * damage arrive together with the visible shockwave ring instead of leading it.
	 */
	fun entityShockFront(
		speed: Double,
		ageTicks: Int,
		destructionFront: Double,
		range: Double,
		alreadyReached: Double,
	): Double? {
		if (alreadyReached >= range) return null
		val target = min(visibleFront(speed, ageTicks.toDouble(), destructionFront), range)
		return if (target > alreadyReached + 1e-6) target else null
	}
}
