package dev.realistictnt

import net.minecraft.core.BlockPos
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.entity.item.PrimedTnt
import net.minecraft.world.level.Explosion
import net.minecraft.world.level.block.TntBlock
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.gamerules.GameRules

class ValuedTntBlock(
	val worth: Long,
	properties: Properties
) : TntBlock(properties) {

	companion object {
		/** State of a valued TNT that fire just burnt away, read by TntBlockMixin while it primes. */
		@JvmField
		val BURNT_STATE: ThreadLocal<BlockState?> = ThreadLocal()
	}

	override fun wasExploded(level: ServerLevel, pos: BlockPos, explosion: Explosion) {
		if (!level.gameRules.get(GameRules.TNT_EXPLODES)) {
			return
		}
		val primed = PrimedTnt(
			level,
			pos.x + 0.5,
			pos.y.toDouble(),
			pos.z + 0.5,
			explosion.indirectSourceEntity
		)
		primed.fuse = PrimedTnt.getRandomShortFuse(primed.fuse, level.random)
		// Set off by a blast: keeps vanilla's short random fuse and is not followed as a mass
		// (Rust: tnt_primed is not raised for TNT set off by a blast).
		spawnPrimed(level, primed)
	}

	internal fun spawnPrimed(level: ServerLevel, primed: PrimedTnt): Boolean {
		primed.blockState = defaultBlockState()
		primed.setAttached(ModAttachments.WORTH, worth)
		return FuseController.withFixedFuseSuppress { level.addFreshEntity(primed) }
	}
}
