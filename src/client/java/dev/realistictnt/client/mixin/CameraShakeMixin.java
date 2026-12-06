package dev.realistictnt.client.mixin;

import dev.realistictnt.client.CinematicClient;
import dev.realistictnt.client.ClientBlastManager;
import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.joml.Vector3fc;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Camera.class)
public abstract class CameraShakeMixin {
	@Shadow @Final private static Vector3fc FORWARDS;
	@Shadow @Final private static Vector3fc UP;
	@Shadow @Final private static Vector3fc LEFT;

	@Shadow private Vec3 position;
	@Shadow private float xRot;
	@Shadow private float yRot;
	@Shadow @Final private Quaternionf rotation;
	@Shadow @Final private Vector3f forwards;
	@Shadow @Final private Vector3f up;
	@Shadow @Final private Vector3f left;
	@Shadow private int matrixPropertiesDirty;

	@Shadow protected abstract void setPosition(double x, double y, double z);

	@Inject(method = "update", at = @At("TAIL"))
	private void realisticTnt$applyShake(DeltaTracker deltaTracker, CallbackInfo ci) {
		if (CinematicClient.isActive()) return;
		float[] shake = ClientBlastManager.computeCameraShake((Camera) (Object) this);
		if (shake == null) return;

		float dPitch = shake[0];
		float dYaw = shake[1];
		float dRoll = shake[2];
		float dY = shake[3];

		this.setPosition(this.position.x, this.position.y + dY, this.position.z);

		float degToRad = 0.017453292f;
		this.rotation.rotationYXZ(
			(float) Math.PI - (this.yRot + dYaw) * degToRad,
			-(this.xRot + dPitch) * degToRad,
			dRoll * degToRad
		);
		FORWARDS.rotate(this.rotation, this.forwards);
		UP.rotate(this.rotation, this.up);
		LEFT.rotate(this.rotation, this.left);
		this.matrixPropertiesDirty |= 3;
	}
}
