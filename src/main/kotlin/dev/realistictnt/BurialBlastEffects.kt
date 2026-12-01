package dev.realistictnt

import dev.realistictnt.core.Int3
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.level.levelgen.Heightmap

/** Small, client-visible surface response for blasts already classified as buried. */
object BurialBlastEffects {
	private const val JET_LAYERS = 3

	/** Vertical particle centers used to make the bounded debris jet read upward despite symmetric puff velocity. */
	internal fun jetLayerHeights(surfaceY: Int, size: Float): List<Int> {
		val layers = (size / 4.0f).toInt().coerceIn(2, JET_LAYERS)
		return (1..layers).map { surfaceY + it }
	}

	fun onBuriedBlast(level: ServerLevel, center: Int3, clusterTopY: Int, size: Float) {
		val x = center.x
		val z = center.z
		// This single center column is the one directly above the buried TNT; getChunkNow
		// inside surfaceHeight avoids loading or generating an unloaded chunk.
		val surfaceY = WorldOps.surfaceHeight(level, Heightmap.Types.WORLD_SURFACE, x, z) ?: return
		if (surfaceY <= clusterTopY) return
		val surfaceState = WorldOps.blockState(level, x, surfaceY - 1, z) ?: return
		if (surfaceState.isAir || !surfaceState.fluidState.isEmpty) return

		BlastEffects.onGroundDust(level, surfaceState, x + 0.5, surfaceY - 0.25, z + 0.5, 1.3)
		val layerHeights = jetLayerHeights(surfaceY, size)
		for (layerY in layerHeights) {
			BlastEffects.onLiftCrumbs(level, surfaceState, x + 0.5, layerY - 0.6, z + 0.5)
		}
		BlastEffects.onEjectaPuff(level, x + 0.5, surfaceY + layerHeights.size + 0.5, z + 0.5)
	}
}
