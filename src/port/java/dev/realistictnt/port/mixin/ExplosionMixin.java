package dev.realistictnt.port.mixin;

import dev.realistictnt.port.WaveEvent;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Explosion.class)
abstract class ExplosionMixin {
    @Shadow @Final private Level level;
    @Shadow @Final private double x, y, z;
    @Shadow @Final private float radius;

    // Vanilla owns damage, block updates, sound and particles. Observe only the server pass.
    @Inject(method = "explode()V", at = @At("RETURN"))
    private void realisticTnt$wave(CallbackInfo ci) {
        if (level instanceof ServerLevel server && radius > 0) {
            WaveEvent.EVENT.invoker().onWave(server, x, y, z, radius);
        }
    }
}
