package dev.realistictnt

import net.minecraft.core.BlockPos
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.level.block.state.BlockState

/**
 * Hook for anything that cares about blocks the fire eats (the nuclear winter adds soot from it).
 * Fired once for every block that fire consumes, on the server thread.
 */
object FireEvents {
	fun interface BurnListener {
		/** [burnt] is the block that burned away at [pos]; [firestorm] is true inside a firestorm. */
		fun onBurn(level: ServerLevel, pos: BlockPos, burnt: BlockState, firestorm: Boolean)
	}

	private val listeners = ArrayList<BurnListener>()

	@JvmStatic
	fun register(listener: BurnListener) {
		listeners += listener
	}

	internal fun fire(level: ServerLevel, pos: BlockPos, burnt: BlockState, firestorm: Boolean) {
		for (l in listeners) l.onBurn(level, pos, burnt, firestorm)
	}

	/** Blocks consumed per second in [level], averaged over the last ~30 s. */
	@JvmStatic
	fun burnRate(level: ServerLevel): Double = FireEngine.burnRate(level)

	/** Whether the chunk at [pos] is burning as a firestorm. */
	@JvmStatic
	fun isFirestorm(level: ServerLevel, pos: BlockPos): Boolean = FireEngine.isFirestorm(level, pos)
}
