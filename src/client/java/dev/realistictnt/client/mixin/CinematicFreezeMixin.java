package dev.realistictnt.client.mixin;

import dev.realistictnt.client.CinematicClient;
import dev.realistictnt.client.DroneClient;
import net.minecraft.client.MouseHandler;
import net.minecraft.client.player.LocalPlayer;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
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

	// Reuse vanilla sensitivity, smoothing and inversion without rotating the pilot.
	@WrapOperation(method = "turnPlayer", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/client/player/LocalPlayer;turn(DD)V"))
	private void realisticTnt$droneLook(LocalPlayer player, double dx, double dy, Operation<Void> original) {
		if (DroneClient.isActive()) DroneClient.turn(dx, dy);
		else original.call(player, dx, dy);
	}
}
