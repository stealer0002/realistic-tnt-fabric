package dev.realistictnt.mixin;

import dev.realistictnt.WorldOps;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(FallingBlockEntity.class)
public abstract class FallingBlockImpactMixin {
	@Redirect(
		method = "tick",
		at = @At(
			value = "INVOKE",
			target = "Lnet/minecraft/world/level/Level;setBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;I)Z"
		)
	)
	private boolean realisticTnt$afterLandingPlacement(Level level, BlockPos pos, BlockState state, int flags) {
		boolean placed = level.setBlock(pos, state, flags);
		if (placed) {
			WorldOps.INSTANCE.onTrackedDebrisLanding((FallingBlockEntity) (Object) this, pos);
		}
		return placed;
	}
}
