package dev.realistictnt.port.mixin;

import dev.realistictnt.port.Blasts;
import net.minecraft.world.entity.item.PrimedTnt;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(PrimedTnt.class)
abstract class PrimedTntMixin {
    @Inject(method = "explode()V", at = @At("HEAD"), cancellable = true)
    private void realisticTnt$fold(CallbackInfo ci) {
        if (Blasts.fold((PrimedTnt)(Object)this)) ci.cancel();
    }
}
