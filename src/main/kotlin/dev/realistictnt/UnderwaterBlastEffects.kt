package dev.realistictnt

import dev.realistictnt.core.BlastState
import dev.realistictnt.core.PuffKind
import dev.realistictnt.core.UnderwaterBlastMath
import net.minecraft.core.BlockPos
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.chunk.LevelChunk
import net.minecraft.world.level.material.Fluids
import kotlin.math.floor

/** Visual-only rising bubble and surface plume for blasts inside deep water columns. */
object UnderwaterBlastEffects {
	private data class RisingColumn(
		val blastId: Long,
		val dimension: String,
		val x: Int,
		val z: Int,
		val startY: Double,
		val surfaceY: Double,
		var age: Int = 0,
	)

	private const val MAX_ACTIVE_COLUMNS = 8
	private const val MAX_WATER_SCAN = 128
	private val columns = LinkedHashMap<Long, RisingColumn>()

	fun onBlastCreated(level: ServerLevel, blast: BlastState) {
		if (columns.size >= MAX_ACTIVE_COLUMNS) return
		val x = floor(blast.center[0]).toInt()
		val y = floor(blast.center[1]).toInt()
		val z = floor(blast.center[2]).toInt()
		val start = WorldOps.blockState(level, x, y, z) ?: return
		if (!start.fluidState.`is`(Fluids.WATER)) return

		var waterDepth = 0
		var topWaterY = y
		var reachedWaterSurface = false
		val scanEnd = y + MAX_WATER_SCAN
		for (scanY in y..scanEnd) {
			val state = WorldOps.blockState(level, x, scanY, z) ?: return
			if (!state.fluidState.`is`(Fluids.WATER)) {
				reachedWaterSurface = true
				break
			}
			waterDepth++
			topWaterY = scanY
		}
		if (!reachedWaterSurface || !UnderwaterBlastMath.isDeepEnough(waterDepth)) return
		val aboveSurface = WorldOps.blockState(level, x, topWaterY + 1, z) ?: return
		if (!aboveSurface.isAir && !aboveSurface.`is`(Blocks.ICE) && !aboveSurface.`is`(Blocks.PACKED_ICE) && !aboveSurface.`is`(Blocks.BLUE_ICE)) return

		columns[blast.id] = RisingColumn(
			blastId = blast.id,
			dimension = blast.dimension,
			x = x,
			z = z,
			startY = blast.center[1],
			surfaceY = topWaterY + 1.0,
		)
		WorldOps.debug { "underwater visual started blast=${blast.id} depth=$waterDepth" }
	}

	fun onBlastTick(level: ServerLevel, blast: BlastState) {
		val column = columns[blast.id] ?: return
		val pos = BlockPos(column.x, floor(column.startY).toInt(), column.z)
		if (column.dimension != WorldOps.dimensionId(level) || level.chunkSource.getChunkNow(pos.x shr 4, pos.z shr 4) == null) {
			columns.remove(column.blastId)
			return
		}

		column.age++
		val bubbleY = UnderwaterBlastMath.riseY(column.startY, column.surfaceY, column.age)
		if (UnderwaterBlastMath.emitsBubble(column.age)) {
			BlastEffects.onUnderwaterBubble(level, column.x + 0.5, bubbleY, column.z + 0.5)
		}
		if (bubbleY >= column.surfaceY || column.age >= UnderwaterBlastMath.MAX_RISE_TICKS) {
			BlastEffects.onUnderwaterRupture(level, column.x + 0.5, column.surfaceY, column.z + 0.5)
			columns.remove(column.blastId)
		}
	}

	fun onBlastRemoved(blastId: Long) {
		columns.remove(blastId)
	}

	fun onChunkUnload(level: ServerLevel, chunk: LevelChunk) {
		val dimension = WorldOps.dimensionId(level)
		val chunkPos = chunk.pos
		columns.entries.removeIf { (_, column) ->
			column.dimension == dimension && (column.x shr 4) == chunkPos.x && (column.z shr 4) == chunkPos.z
		}
	}

	fun onLevelUnload(level: ServerLevel) {
		val dimension = WorldOps.dimensionId(level)
		columns.entries.removeIf { it.value.dimension == dimension }
	}

	fun onServerStopping() {
		columns.clear()
	}
}
