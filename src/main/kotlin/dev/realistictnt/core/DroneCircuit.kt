package dev.realistictnt.core

/** One lap runs gold → emerald → diamond → the original gold block. */
class DroneCircuit {
	var stage = 0
		private set
	private var start = 0L
	private var origin = 0L

	fun reset() { stage = 0 }

	fun cross(gate: Int, position: Long, now: Long): Long {
		if (stage == 0 && gate == 1) {
			origin = position
			start = now
			stage = 1
		} else if (gate == stage + 1 && stage in 1..2) {
			stage++
		} else if (stage == 3 && gate == 1 && origin == position) {
			val elapsed = now - start
			start = now
			stage = 1
			return elapsed
		}
		return 0
	}
}
