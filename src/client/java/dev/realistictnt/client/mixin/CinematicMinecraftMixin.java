package dev.realistictnt.client.mixin;

import dev.realistictnt.client.CinematicClient;
import dev.realistictnt.client.DroneClient;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Clicks must not hit blocks or entities in front of the body while the camera is elsewhere. */
@Mixin(Minecraft.class)
public abstract class CinematicMinecraftMixin {
	@Inject(method = "startAttack", at = @At("HEAD"), cancellable = true)
	private void realisticTnt$noAttack(CallbackInfoReturnable<Boolean> cir) {
		if (DroneClient.isActive()) DroneClient.attack();
		if (CinematicClient.isActive() || DroneClient.isActive()) cir.setReturnValue(false);
	}

	@Inject(method = "continueAttack", at = @At("HEAD"), cancellable = true)
	private void realisticTnt$noContinueAttack(boolean down, CallbackInfo ci) {
		if (CinematicClient.isActive() || DroneClient.isActive()) ci.cancel();
	}

	@Inject(method = "startUseItem", at = @At("HEAD"), cancellable = true)
	private void realisticTnt$noUse(CallbackInfo ci) {
		if (CinematicClient.isActive() || DroneClient.isActive()) ci.cancel();
	}

	@Inject(method = "pickBlockOrEntity", at = @At("HEAD"), cancellable = true)
	private void realisticTnt$noPick(CallbackInfo ci) {
		if (CinematicClient.isActive() || DroneClient.isActive()) ci.cancel();
	}

	@Inject(method = "pauseGame", at = @At("HEAD"), cancellable = true)
	private void realisticTnt$escExitsCinematic(boolean pauseOnly, CallbackInfo ci) {
		if (CinematicClient.isActive() || DroneClient.isActive()) {
			DroneClient.end(true);
			CinematicClient.end(true);
			ci.cancel();
		}
	}
}
