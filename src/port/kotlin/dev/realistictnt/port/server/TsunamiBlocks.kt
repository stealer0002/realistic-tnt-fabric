package dev.realistictnt

import dev.realistictnt.core.BlastMath
import net.minecraft.core.BlockPos
import net.minecraft.core.SectionPos
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.chunk.LevelChunk
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.levelgen.Heightmap
import org.slf4j.LoggerFactory

internal object TsunamiBlocks {
    private val log = LoggerFactory.getLogger("realistic_tnt")
    val debugOn get() = log.isDebugEnabled
    fun debug(message: () -> String) { if (debugOn) log.debug(message()) }

    fun coverOf(state: BlockState) = BlastMath.coverOf(BuiltInRegistries.BLOCK.getKey(state.block).toString())

    fun blockState(level: ServerLevel, x: Int, y: Int, z: Int): BlockState? {
        if (y !in level.minBuildHeight until level.maxBuildHeight) return null
        return level.chunkSource.getChunkNow(x shr 4, z shr 4)?.getBlockState(BlockPos(x, y, z))
    }

    fun setWaveBlock(level: ServerLevel, x: Int, y: Int, z: Int, state: BlockState): Boolean =
        blockState(level, x, y, z) != null && level.setBlock(BlockPos(x, y, z), state, 18)

    fun setBlockLoadSafe(level: ServerLevel, x: Int, y: Int, z: Int, state: BlockState): Boolean {
        if (blockState(level, x, y, z) == null) return false
        val cs = level.chunkSource
        val edges = cs.getChunkNow((x - 1) shr 4, z shr 4) != null &&
            cs.getChunkNow((x + 1) shr 4, z shr 4) != null &&
            cs.getChunkNow(x shr 4, (z - 1) shr 4) != null && cs.getChunkNow(x shr 4, (z + 1) shr 4) != null
        return level.setBlock(BlockPos(x, y, z), state, if (edges) 3 else 18)
    }

    // Transient wave water must not schedule vanilla fluid ticks before the crest recedes.
    fun writeSectionBlockRaw(level: ServerLevel, chunk: LevelChunk, x: Int, y: Int, z: Int,
                             state: BlockState, old: BlockState, mutablePos: BlockPos.MutableBlockPos) {
        mutablePos.set(x, y, z)
        if (old.hasBlockEntity() && !state.`is`(old.block)) {
            (chunk.getBlockEntity(mutablePos) as? net.minecraft.world.Container)?.let {
                net.minecraft.world.Containers.dropContents(level, mutablePos, it)
            }
            chunk.removeBlockEntity(mutablePos)
        }
        chunk.sections[chunk.getSectionIndex(y)].setBlockState(x and 15, y and 15, z and 15, state, false)
        val pos = mutablePos.immutable()
        level.chunkSource.blockChanged(pos)
        level.chunkSource.lightEngine.checkBlock(pos)
    }

    fun finishChunkSectionBatch(level: ServerLevel, chunk: LevelChunk, wasEmpty: BooleanArray) {
        chunk.sections.forEachIndexed { i, section ->
            if (wasEmpty[i] != section.hasOnlyAir()) {
                level.chunkSource.lightEngine.updateSectionStatus(
                    SectionPos.of(chunk.pos, chunk.getSectionYFromSectionIndex(i)), section.hasOnlyAir())
            }
        }
        chunk.initializeLightSources()
        chunk.setUnsaved(true)
    }

    private val HEIGHTMAP_TYPES = arrayOf(
        Heightmap.Types.WORLD_SURFACE,
        Heightmap.Types.OCEAN_FLOOR,
        Heightmap.Types.MOTION_BLOCKING,
        Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
    )

    fun updateChunkHeightmaps(chunk: LevelChunk, lx: Int, y: Int, lz: Int, state: BlockState) {
        for (type in HEIGHTMAP_TYPES) {
            chunk.getOrCreateHeightmapUnprimed(type).update(lx, y, lz, state)
        }
    }

    fun refreshColumnHeightmapsCleared(chunk: LevelChunk, lx: Int, lz: Int, lowY: Int, highY: Int) {
        val air = Blocks.AIR.defaultBlockState()
        for (type in HEIGHTMAP_TYPES) {
            val hm = chunk.getOrCreateHeightmapUnprimed(type)
            val topTaken = hm.getHighestTaken(lx, lz)
            if (topTaken in lowY..highY) {
                hm.update(lx, topTaken, lz, air)
            }
        }
    }
}
