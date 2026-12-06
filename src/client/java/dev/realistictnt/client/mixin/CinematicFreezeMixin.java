package dev.realistictnt.client.mixin;

import dev.realistictnt.client.CinematicClient;
import net.minecraft.client.MouseHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** No body look while the cinematic camera runs. */
@Mixin(MouseHandler.class)
public abstract class CinematicFreezeMixin {
	@Inject(method = "turnPlayer", at = @At("HEAD"), cancellable = true)
	private void realisticTnt$noLook(double movementTime, CallbackInfo ci) {
		if (CinematicClient.isActive()) ci.cancel();
	}
}
