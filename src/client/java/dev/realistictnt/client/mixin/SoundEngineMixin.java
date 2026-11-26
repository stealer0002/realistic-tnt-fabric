package dev.realistictnt.client.mixin;

import dev.realistictnt.client.ClientBlastManager;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.SoundEngine;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(SoundEngine.class)
public class SoundEngineMixin {
	@Inject(
		method = "play",
		at = @At(
			value = "INVOKE",
			target = "Lnet/minecraft/client/resources/sounds/SoundInstance;getOrResolve(Lnet/minecraft/client/sounds/SoundManager;)Lnet/minecraft/client/sounds/WeighedSoundEvents;",
			shift = At.Shift.AFTER
		),
		cancellable = true
	)
	private void realisticTnt$suppressVanillaBoom(SoundInstance sound, CallbackInfoReturnable<SoundEngine.PlayResult> cir) {
		if (ClientBlastManager.shouldDropVanillaExplode(sound)) {
			cir.setReturnValue(SoundEngine.PlayResult.NOT_STARTED);
		}
	}

	@Inject(
		method = "calculateVolume(Lnet/minecraft/client/resources/sounds/SoundInstance;)F",
		at = @At("RETURN"),
		cancellable = true
	)
	private void realisticTnt$applyMuffle(SoundInstance sound, CallbackInfoReturnable<Float> cir) {
		float mult = ClientBlastManager.muffleMultiplier(sound);
		if (mult < 1.0f) {
			cir.setReturnValue(cir.getReturnValueF() * mult);
		}
	}
}
