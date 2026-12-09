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
	// addNonDynamicUniforms exists in Iris 1.11 and 1.12; addDynamicUniforms is gone in 1.12, which left the pack clouds deaf to blasts.
	@Inject(method = "addNonDynamicUniforms", at = @At("TAIL"), remap = false, require = 0)
	private static void realisticTnt$addCloudUniforms(
		@Coerce Object uniforms,
		@Coerce Object idMap,
		@Coerce Object directives,
		@Coerce Object updateNotifier,
		CallbackInfo ci
	) {
		IrisCloudUniforms.register(uniforms);
	}
}
