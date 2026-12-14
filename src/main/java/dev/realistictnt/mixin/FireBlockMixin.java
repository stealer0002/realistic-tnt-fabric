package dev.realistictnt.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.realistictnt.ValuedTntBlock;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.FireBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * FireBlock.checkBurnOut replaces the burning block with fire/air BEFORE calling TntBlock.prime,
 * so TntBlockMixin can no longer see the valued TNT at that position. Hand it the burnt state so a
 * valued TNT set off by fire keeps its worth (Rust: ValuedTnt::on_caught_fire -> queue_light).
 */
@Mixin(FireBlock.class)
public abstract class FireBlockMixin {
	@WrapOperation(
		method = "checkBurnOut(Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;ILnet/minecraft/util/RandomSource;I)V",
		at = @At(
			value = "INVOKE",
			target = "Lnet/minecraft/world/level/block/TntBlock;explode(Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;)V"
		)
	)
	private void realisticTnt$primeBurntValued(
		Level level,
		BlockPos pos,
		Operation<Void> original,
		@Local BlockState burnt
	) {
		if (!(burnt.getBlock() instanceof ValuedTntBlock)) {
			original.call(level, pos);
			return;
		}
		ValuedTntBlock.BURNT_STATE.set(burnt);
		try {
			original.call(level, pos);
		} finally {
			ValuedTntBlock.BURNT_STATE.remove();
		}
	}
}
