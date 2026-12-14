package dev.realistictnt

import net.minecraft.core.BlockPos
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.entity.item.PrimedTnt
import net.minecraft.world.level.Explosion
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.TntBlock
import net.minecraft.world.level.block.state.BlockState

class ValuedTntBlock(
	val worth: Long,
	properties: Properties
) : TntBlock(properties) {

	companion object {
		/** State of a valued TNT that fire just burnt away, read by TntBlockMixin while it primes. */
		@JvmField
		val BURNT_STATE: ThreadLocal<BlockState?> = ThreadLocal()
	}

	override fun wasExploded(level: Level, pos: BlockPos, explosion: Explosion) {
		if (level !is ServerLevel) {
			return
		}
		val primed = PrimedTnt(
			level,
			pos.x + 0.5,
			pos.y.toDouble(),
			pos.z + 0.5,
			explosion.indirectSourceEntity
		)
		primed.blockState = defaultBlockState()
		primed.fuse = level.random.nextInt(primed.fuse / 4) + primed.fuse / 8
		primed.setAttached(ModAttachments.WORTH, worth)
		// Set off by a blast: keeps vanilla's short random fuse and is not followed as a mass
		// (Rust: tnt_primed is not raised for TNT set off by a blast).
		FuseController.withFixedFuseSuppress { level.addFreshEntity(primed) }
	}
}
