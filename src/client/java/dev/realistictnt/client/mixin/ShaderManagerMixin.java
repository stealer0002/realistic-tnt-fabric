package dev.realistictnt.client.mixin;

import dev.realistictnt.client.ShockwaveRenderer;
import net.minecraft.client.renderer.ShaderManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ShaderManager.class)
public class ShaderManagerMixin {
	@Inject(method = "apply", at = @At("TAIL"))
	private void realisticTnt$onShadersReloaded(CallbackInfo ci) {
		ShockwaveRenderer.onShadersReloaded();
	}
}
