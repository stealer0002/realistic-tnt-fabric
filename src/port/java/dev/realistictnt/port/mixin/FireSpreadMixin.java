package dev.realistictnt.port.mixin;

import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import dev.realistictnt.FireEngine;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.FireBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Realistic fire (see {@link FireEngine}): wind-blown embers and smoke once per fire tick, and charring
 * plus burn events whenever checkBurnOut eats a block. Kept apart from FireBlockMixin on purpose.
 */
@Mixin(FireBlock.class)
public abstract class FireSpreadMixin {
	private static final String CHECK_BURN_OUT =
		"checkBurnOut(Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;ILnet/minecraft/util/RandomSource;I)V";

	// The first checkBurnOut call only runs when vanilla decided this fire spreads this tick (gamerules, rain...).
	@Inject(
		method = "tick",
		at = @At(
			value = "INVOKE",
			target = "Lnet/minecraft/world/level/block/FireBlock;" + CHECK_BURN_OUT,
			ordinal = 0
		)
	)
	private void realisticTnt$windSpread(BlockState state, ServerLevel level, BlockPos pos, RandomSource random, CallbackInfo ci) {
		FireEngine.onFireTick(level, pos, random);
	}

	@Inject(method = CHECK_BURN_OUT, at = @At("HEAD"))
	private void realisticTnt$rememberFuel(
		Level level, BlockPos pos, int chance, RandomSource random, int age, CallbackInfo ci,
		@Share("fuel") LocalRef<BlockState> fuel
	) {
		fuel.set(level.getBlockState(pos));
	}

	@Inject(method = CHECK_BURN_OUT, at = @At("RETURN"))
	private void realisticTnt$afterBurn(
		Level level, BlockPos pos, int chance, RandomSource random, int age, CallbackInfo ci,
		@Share("fuel") LocalRef<BlockState> fuel
	) {
		if (level instanceof ServerLevel server) FireEngine.afterBurnCheck(server, pos, fuel.get());
	}

    @com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation(method = CHECK_BURN_OUT,
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/block/TntBlock;explode(Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;)V"))
    private void realisticTnt$burnt(Level level, BlockPos pos,
            com.llamalad7.mixinextras.injector.wrapoperation.Operation<Void> original,
            @Share("fuel") LocalRef<BlockState> fuel) {
        dev.realistictnt.ValuedTntBlock.BURNT_STATE.set(fuel.get());
        try {
            original.call(level, pos);
        } finally {
            dev.realistictnt.ValuedTntBlock.BURNT_STATE.remove();
        }
    }
}
