package dev.realistictnt

import dev.realistictnt.core.Int3
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.level.levelgen.Heightmap

/** Small, client-visible surface response for blasts already classified as buried. */
object BurialBlastEffects {
	private const val MAX_COLUMNS = 64
	private const val MAX_JETS = 8

	fun onBuriedBlast(level: ServerLevel, center: Int3, clusterTopY: Int, size: Float) {
		val radius = (size * 0.75f).toInt().coerceIn(2, 8)
		val step = if (radius <= 4) 1 else 2
		var scanned = 0
		var dusted = 0
		var jets = 0
		for (dx in -radius..radius step step) {
			for (dz in -radius..radius step step) {
				if (dx * dx + dz * dz > radius * radius || scanned >= MAX_COLUMNS) continue
				scanned++
				val x = center.x + dx
				val z = center.z + dz
				// getChunkNow inside surfaceHeight avoids loading or generating distant chunks.
				val surfaceY = WorldOps.surfaceHeight(level, Heightmap.Types.WORLD_SURFACE, x, z) ?: continue
				if (surfaceY <= clusterTopY) continue
				val surfaceState = WorldOps.blockState(level, x, surfaceY - 1, z) ?: continue
				if (surfaceState.isAir || !surfaceState.fluidState.isEmpty) continue
				if (dusted < 24) {
					BlastEffects.onGroundDust(level, surfaceState, x + 0.5, surfaceY.toDouble(), z + 0.5, 1.3)
					dusted++
				}
				if (jets < MAX_JETS && scanned % 7 == 0) {
					BlastEffects.onLiftCrumbs(level, surfaceState, x + 0.5, surfaceY.toDouble(), z + 0.5)
					BlastEffects.onEjectaPuff(level, x + 0.5, surfaceY.toDouble() + 0.2, z + 0.5)
					jets++
				}
			}
		}
	}
}
