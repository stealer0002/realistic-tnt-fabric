package dev.realistictnt.core

import kotlin.math.cos
import kotlin.math.sin

object DroneMath {
	const val FORWARD = 1
	const val BACK = 2
	const val LEFT = 4
	const val RIGHT = 8
	const val UP = 16
	const val DOWN = 32
	const val RELEASE = 64
	const val ATTACK = 65
	const val SHARE = 66
	val payloadTiers = listOf(2, 10, 100, 1000, 10000, 100000, 1000000)

	fun remaining(ticks: Int, rain: Boolean, multiplier: Int = 2) =
		(ticks - if (rain) multiplier else 1).coerceAtLeast(0)

	fun recharge(ticks: Int, capacity: Int, seconds: Int) =
		(ticks.coerceIn(0, capacity) + seconds * 20).coerceAtMost(capacity)

	fun inRange(distanceSquared: Double, range: Int) = distanceSquared <= range.toDouble() * range

	/** Full bars for the first 80%, linear fade over the last fifth. */
	fun signal(distance: Double, range: Int) = (5.0 * (range - distance) / range).coerceIn(0.0, 1.0)

	private fun axis(input: Int, positive: Int, negative: Int) =
		(if (input and positive != 0) 1 else 0) - (if (input and negative != 0) 1 else 0)

	/** Reuse the wind sample as the output buffer. Wind is in blocks/sec, movement in blocks/tick. */
	fun velocity(input: Int, yaw: Float, wind: DoubleArray, multiplier: Double = 1.0) {
		val forward = axis(input, FORWARD, BACK)
		val right = axis(input, RIGHT, LEFT)
		val speed = if (forward != 0 && right != 0) 0.4 / kotlin.math.sqrt(2.0) else 0.4
		val angle = Math.toRadians(yaw.toDouble())
		val x = sin(angle) * speed * multiplier
		val z = cos(angle) * speed * multiplier
		wind[0] = wind[0] / 20 - forward * x - right * z
		wind[1] = wind[1] / 20 + forward * z - right * x
	}

	fun vertical(input: Int) = axis(input, UP, DOWN) * 0.25

	/** Peak motor acceleration in blocks/tick², about one second from hover to full speed. */
	const val THRUST = 0.035

	/**
	 * One physics tick: chase [target] (wind plus stick input) with [response] (0..1 per tick), but never change
	 * velocity faster than the motors allow. Writes the new velocity into [v].
	 */
	fun steer(v: DoubleArray, target: DoubleArray, response: Double, thrust: Double) {
		val dx = (target[0] - v[0]) * response
		val dy = (target[1] - v[1]) * response
		val dz = (target[2] - v[2]) * response
		val step = kotlin.math.sqrt(dx * dx + dy * dy + dz * dz)
		val scale = if (step > thrust) thrust / step else 1.0
		v[0] += dx * scale
		v[1] += dy * scale
		v[2] += dz * scale
	}

	/** Velocity left on an axis after a hit: what the world let through, plus a small bounce off what it stopped. */
	fun rebound(wanted: Double, moved: Double, restitution: Double) =
		if (kotlin.math.abs(wanted - moved) < 1e-4) wanted else moved - (wanted - moved) * restitution
}
