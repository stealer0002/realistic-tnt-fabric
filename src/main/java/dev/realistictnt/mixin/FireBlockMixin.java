package dev.realistictnt.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.realistictnt.NuclearWinter;
import dev.realistictnt.ValuedTntBlock;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.FireBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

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
			target = "Lnet/minecraft/world/level/block/TntBlock;prime(Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;)Z"
		)
	)
	private boolean realisticTnt$primeBurntValued(
		Level level,
		BlockPos pos,
		Operation<Boolean> original,
		@Local BlockState burnt
	) {
		if (!(burnt.getBlock() instanceof ValuedTntBlock)) {
			return original.call(level, pos);
		}
		ValuedTntBlock.BURNT_STATE.set(burnt);
		try {
			return original.call(level, pos);
		} finally {
			ValuedTntBlock.BURNT_STATE.remove();
		}
	}

	/**
	 * Counts each block fire burns away, for the soot of a nuclear winter. In 26.3 checkBurnOut calls
	 * BlockState.getBlock() once, right after it has replaced the burnt block with fire or air.
	 */
	@Inject(
		method = "checkBurnOut(Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;ILnet/minecraft/util/RandomSource;I)V",
		at = @At(
			value = "INVOKE",
			target = "Lnet/minecraft/world/level/block/state/BlockState;getBlock()Lnet/minecraft/world/level/block/Block;"
		)
	)
	private void realisticTnt$countBurnt(Level level, BlockPos pos, int chance, net.minecraft.util.RandomSource random, int age, CallbackInfo ci) {
		NuclearWinter.onBurn(level, pos);
	}
}
