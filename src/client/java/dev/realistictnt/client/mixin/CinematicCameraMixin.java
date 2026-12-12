package dev.realistictnt.client.mixin;

import dev.realistictnt.client.CinematicClient;
import dev.realistictnt.client.DroneClient;
import net.minecraft.client.Camera;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Cinematic strike camera: replaces the entity-aligned pose with the director's pose (before the cull
 * frustum and matrices are built) and takes its field of view. Runs before CameraShakeMixin's TAIL
 * injection, which then adds the blast shake on top.
 */
@Mixin(value = Camera.class, priority = 900)
public abstract class CinematicCameraMixin {
	@Shadow private boolean detached;

	@Shadow protected abstract void setPosition(double x, double y, double z);

	@Shadow protected abstract void setRotation(float yRot, float xRot);

	@Inject(method = "alignWithEntity", at = @At("HEAD"), cancellable = true)
	private void realisticTnt$cinematicPose(float partialTick, CallbackInfo ci) {
		double[] pose = DroneClient.frame(partialTick);
		if (pose == null) pose = CinematicClient.frame(partialTick);
		if (pose == null) return;
		this.detached = true;
		this.setPosition(pose[0], pose[1], pose[2]);
		this.setRotation((float) pose[3], (float) pose[4]);
		ci.cancel();
	}

	@Inject(method = "calculateFov", at = @At("RETURN"), cancellable = true)
	private void realisticTnt$cinematicFov(float partialTick, CallbackInfoReturnable<Float> cir) {
		if (DroneClient.isActive()) cir.setReturnValue(DroneClient.fov());
		else if (CinematicClient.isActive()) cir.setReturnValue(CinematicClient.currentFov());
	}
}
