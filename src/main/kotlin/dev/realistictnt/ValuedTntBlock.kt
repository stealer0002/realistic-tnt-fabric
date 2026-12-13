package dev.realistictnt

import net.minecraft.core.BlockPos
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.item.PrimedTnt
import net.minecraft.world.level.Level
import net.minecraft.world.level.Explosion
import net.minecraft.world.level.block.TntBlock
import net.minecraft.world.level.block.state.BlockState

class ValuedTntBlock(val worth: Long, properties: Properties) : TntBlock(properties) {
    override fun wasExploded(level: Level, pos: BlockPos, explosion: Explosion) {
        if (level !is ServerLevel) return
        val primed = make(level, pos, defaultBlockState(), explosion.indirectSourceEntity)
        primed.fuse = level.random.nextInt(primed.fuse / 4) + primed.fuse / 8
        level.addFreshEntity(primed)
    }

    companion object {
        @JvmField val BURNT_STATE = ThreadLocal<BlockState>()

        @JvmStatic fun assign(entity: PrimedTnt, state: BlockState) {
            val block = state.block as? ValuedTntBlock ?: return
            entity.blockState = state
            entity.setAttached(ModAttachments.WORTH, block.worth)
        }

        fun make(level: ServerLevel, pos: BlockPos, state: BlockState, owner: LivingEntity?): PrimedTnt =
            PrimedTnt(level, pos.x + 0.5, pos.y.toDouble(), pos.z + 0.5, owner).also { assign(it, state) }
    }
}
