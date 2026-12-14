package dev.realistictnt.client.mixin;

import dev.realistictnt.client.CinematicClient;
import net.minecraft.client.Camera;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.BlockGetter;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Cinematic strike camera: replaces the entity-aligned pose with the director's pose (before the cull
 * frustum and matrices are built). Runs at priority 900 before CameraShakeMixin's default-priority
 * TAIL injection, which then adds the blast shake on top. (FOV override lives in GameRendererMixin.getFov.)
 */
@Mixin(value = Camera.class, priority = 900)
public abstract class CinematicCameraMixin {
	@Shadow private boolean detached;

	@Shadow protected abstract void setPosition(double x, double y, double z);

	@Shadow protected abstract void setRotation(float yRot, float xRot);

	@Inject(method = "setup", at = @At("TAIL"))
	private void realisticTnt$cinematicPose(
		BlockGetter level,
		Entity entity,
		boolean detached,
		boolean thirdPersonReverse,
		float partialTick,
		CallbackInfo ci
	) {
		double[] pose = CinematicClient.frame(partialTick);
		if (pose == null) return;
		this.detached = true;
		this.setPosition(pose[0], pose[1], pose[2]);
		this.setRotation((float) pose[3], (float) pose[4]);
	}
}
