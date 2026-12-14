package dev.realistictnt.client.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.realistictnt.client.ClientBlastManager;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.SoundEngine;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(SoundEngine.class)
public class SoundEngineMixin {
	@Inject(
		method = "play",
		at = @At(
			value = "INVOKE",
			target = "Lnet/minecraft/client/resources/sounds/SoundInstance;resolve(Lnet/minecraft/client/sounds/SoundManager;)Lnet/minecraft/client/sounds/WeighedSoundEvents;",
			shift = At.Shift.AFTER
		),
		cancellable = true
	)
	private void realisticTnt$suppressVanillaBoom(SoundInstance sound, CallbackInfo ci) {
		if (ClientBlastManager.shouldDropVanillaExplode(sound)) {
			ci.cancel();
		}
	}

	// In 1.21.1 play() calls calculateVolume(float, SoundSource) instead of calculateVolume(SoundInstance).
	@ModifyExpressionValue(
		method = "play(Lnet/minecraft/client/resources/sounds/SoundInstance;)V",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/client/sounds/SoundEngine;calculateVolume(FLnet/minecraft/sounds/SoundSource;)F")
	)
	private float realisticTnt$initialMuffle(float volume, SoundInstance sound) {
		return volume * ClientBlastManager.muffleMultiplier(sound);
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
