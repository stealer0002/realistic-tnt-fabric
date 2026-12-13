package dev.realistictnt.port.client.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.sugar.Local;
import dev.realistictnt.port.client.IrisCloudCompat;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Map;

/** Hooks Iris' GLSL transform pipeline to inject cloud-density shockwaves and track cached packs. */
@Mixin(targets = "net.irisshaders.iris.pipeline.transform.TransformPatcher", remap = false)
public class IrisTransformPatcherMixin {
	@ModifyReturnValue(method = "transformInternal", at = @At("RETURN"), remap = false, require = 0)
	private static Map<?, ?> realisticTnt$patchFragmentClouds(
		Map<?, ?> result,
		@Local(argsOnly = true) String name
	) {
		return IrisCloudCompat.onTransformInternal(name, result);
	}

	@Inject(method = "transform", at = @At("RETURN"), remap = false, require = 0)
	private static void realisticTnt$onTransformReturn(
		String name,
		String vertex,
		String geometry,
		String tessControl,
		String tessEval,
		String fragment,
		@Coerce Object parameters,
		CallbackInfoReturnable<Map<?, ?>> cir
	) {
		IrisCloudCompat.onTransformReturn(name, cir.getReturnValue());
	}
}
