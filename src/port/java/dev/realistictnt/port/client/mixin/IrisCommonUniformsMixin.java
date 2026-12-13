package dev.realistictnt.port.client.mixin;

import dev.realistictnt.port.client.IrisCloudUniforms;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Registers Realistic TNT blast-wave uniforms with Iris when shader uniforms are built. */
@Mixin(targets = "net.irisshaders.iris.uniforms.CommonUniforms", remap = false)
public class IrisCommonUniformsMixin {
	@Inject(method = "addNonDynamicUniforms", at = @At("TAIL"), remap = false, require = 0)
	private static void realisticTnt$addCloudUniformsNonDynamic(
		@Coerce Object uniforms,
		@Coerce Object idMap,
		@Coerce Object directives,
		@Coerce Object updateNotifier,
		CallbackInfo ci
	) {
		IrisCloudUniforms.register(uniforms);
	}

	@Inject(method = "addDynamicUniforms", at = @At("TAIL"), remap = false, require = 0)
	private static void realisticTnt$addCloudUniformsDynamic(
		@Coerce Object uniforms,
		@Coerce Object fogMode,
		CallbackInfo ci
	) {
		IrisCloudUniforms.register(uniforms);
	}
}
