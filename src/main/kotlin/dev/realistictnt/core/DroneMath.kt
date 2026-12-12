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
	const val DELIVER = 67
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
}
