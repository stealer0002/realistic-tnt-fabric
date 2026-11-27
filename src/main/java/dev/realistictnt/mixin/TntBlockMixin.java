package dev.realistictnt.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.realistictnt.ModAttachments;
import dev.realistictnt.ValuedTntBlock;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.TntBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(TntBlock.class)
public abstract class TntBlockMixin {
	@WrapOperation(
		method = "prime(Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/world/item/ItemStack;)Z",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Level;addFreshEntity(Lnet/minecraft/world/entity/Entity;)Z")
	)
	private static boolean realisticTnt$attachValuedWorth(
		Level level,
		Entity entity,
		Operation<Boolean> original,
		Level primeLevel,
		BlockPos pos,
		LivingEntity owner,
		ItemStack stack
	) {
		if (entity instanceof PrimedTnt primed) {
			BlockState state = level.getBlockState(pos);
			if (!(state.getBlock() instanceof ValuedTntBlock)) {
				// Set off by fire: FireBlock already replaced the block (see FireBlockMixin).
				BlockState burnt = ValuedTntBlock.BURNT_STATE.get();
				if (burnt != null) {
					state = burnt;
				}
			}
			if (state.getBlock() instanceof ValuedTntBlock valued) {
				primed.setBlockState(valued.defaultBlockState());
				primed.setAttached(ModAttachments.WORTH, valued.getWorth());
			}
		}
		return original.call(level, entity);
	}
}
