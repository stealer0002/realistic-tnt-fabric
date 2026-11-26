package dev.realistictnt

import net.minecraft.core.BlockPos
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.entity.item.PrimedTnt
import net.minecraft.world.level.Explosion
import net.minecraft.world.level.block.TntBlock
import net.minecraft.world.level.gamerules.GameRules

class ValuedTntBlock(
	val worth: Long,
	properties: Properties
) : TntBlock(properties) {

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
		primed.blockState = defaultBlockState()
		primed.fuse = PrimedTnt.getRandomShortFuse(primed.fuse, level.random)
		primed.setAttached(ModAttachments.WORTH, worth)
		level.addFreshEntity(primed)
	}
}
