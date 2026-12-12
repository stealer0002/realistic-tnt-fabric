package dev.realistictnt.client.mixin;

import dev.realistictnt.client.CinematicClient;
import dev.realistictnt.client.DroneClient;
import net.minecraft.client.player.ClientInput;
import net.minecraft.client.player.KeyboardInput;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.phys.Vec2;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The body stays where it is while the cinematic camera runs: no movement input. */
@Mixin(KeyboardInput.class)
public abstract class CinematicInputMixin {
	@Inject(method = "tick", at = @At("TAIL"))
	private void realisticTnt$freezeBody(CallbackInfo ci) {
		if (!CinematicClient.isActive() && !DroneClient.isActive()) return;
		ClientInput self = (ClientInput) (Object) this;
		self.keyPresses = Input.EMPTY;
		((ClientInputAccessor) self).realisticTnt$setMoveVector(Vec2.ZERO);
	}
}
