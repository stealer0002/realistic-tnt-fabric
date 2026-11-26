package dev.realistictnt

import dev.realistictnt.core.BlastState
import dev.realistictnt.core.Int3
import dev.realistictnt.core.Trail
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.level.block.state.BlockState

/**
 * No-op hook points for client/audio/particle effects (to be implemented in the effects pass).
 */
object BlastEffects {
	fun onBlastBurst(level: ServerLevel, center: DoubleArray, power: Float, size: Float, crumbStates: List<BlockState>) {
		// Effects deferred.
	}

	fun onPlumeTick(level: ServerLevel, ticks: Int, base: DoubleArray, power: Float, size: Float) {
		// Effects deferred.
	}

	fun onDustRing(level: ServerLevel, blastId: Long, ticks: Int, base: DoubleArray, size: Float) {
		// Effects deferred.
	}

	fun onTrailTick(level: ServerLevel, trails: MutableList<Trail>) {
		val it = trails.iterator()
		while (it.hasNext()) {
			val trail = it.next()
			trail.advance()
			if (trail.age > dev.realistictnt.core.BlastConstants.TRAIL_TICKS) {
				it.remove()
				continue
			}
			if (trail.age > 2) {
				val cell = dev.realistictnt.core.BlastMath.cellOf(doubleArrayOf(trail.x, trail.y, trail.z))
				if (!dev.realistictnt.core.BlastMath.isAir(WorldOps.blockName(level, cell.x, cell.y, cell.z))) {
					it.remove()
				}
			}
		}
	}

	fun onCraterSlumpPuff(level: ServerLevel, x: Int, topY: Int, z: Int) {
		// Effects deferred.
	}

	fun onEjectaPuff(level: ServerLevel, x: Double, y: Double, z: Double) {
		// Effects deferred.
	}

	fun onLiftCrumbs(level: ServerLevel, state: BlockState, x: Double, y: Double, z: Double) {
		// Effects deferred.
	}

	fun onImpactPuff(level: ServerLevel, x: Double, y: Double, z: Double, radius: Double) {
		// Effects deferred.
	}

	fun onBlastCreated(level: ServerLevel, blast: BlastState) {
		// Server-to-client packet deferred.
	}
}
