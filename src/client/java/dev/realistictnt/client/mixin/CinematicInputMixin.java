package dev.realistictnt.client.mixin;

import dev.realistictnt.client.CinematicClient;
import net.minecraft.client.player.Input;
import net.minecraft.client.player.KeyboardInput;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The body stays where it is while the cinematic camera runs: no movement input. */
@Mixin(KeyboardInput.class)
public abstract class CinematicInputMixin {
	@Inject(method = "tick", at = @At("TAIL"))
	private void realisticTnt$freezeBody(boolean isSneaking, float sneakSlowDownFactor, CallbackInfo ci) {
		if (!CinematicClient.isActive()) return;
		Input self = (Input) (Object) this;
		self.leftImpulse = 0.0f;
		self.forwardImpulse = 0.0f;
		self.up = false;
		self.down = false;
		self.left = false;
		self.right = false;
		self.jumping = false;
		self.shiftKeyDown = false;
	}
}
