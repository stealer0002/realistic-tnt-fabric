package dev.realistictnt.client.mixin;

import dev.realistictnt.client.IrisCloudUniforms;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Registers Realistic TNT blast-wave uniforms with Iris when dynamic uniforms are added. */
@Mixin(targets = "net.irisshaders.iris.uniforms.CommonUniforms", remap = false)
public class IrisCommonUniformsMixin {
	@Inject(method = "addDynamicUniforms", at = @At("TAIL"), remap = false, require = 0)
	private static void realisticTnt$addCloudUniforms(
		@Coerce Object uniforms,
		@Coerce Object fogMode,
		CallbackInfo ci
	) {
		IrisCloudUniforms.register(uniforms);
	}
}
