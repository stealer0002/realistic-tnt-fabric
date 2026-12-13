package dev.realistictnt.port.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.realistictnt.ValuedTntBlock;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.TntBlock;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(TntBlock.class)
abstract class TntWorthMixin {
    @WrapOperation(method = "explode(Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/entity/LivingEntity;)V",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Level;addFreshEntity(Lnet/minecraft/world/entity/Entity;)Z"))
    private static boolean realisticTnt$assign(Level level, Entity entity, Operation<Boolean> original,
                                             @Local(argsOnly = true) BlockPos pos) {
        var burnt = ValuedTntBlock.BURNT_STATE.get();
        if (entity instanceof PrimedTnt primed)
            ValuedTntBlock.assign(primed, burnt == null ? level.getBlockState(pos) : burnt);
        return original.call(level, entity);
    }
}
