package dev.realistictnt.client.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.commands.RenderPass;
import dev.realistictnt.client.ShockwaveRenderer;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LevelTargetBundle;
import com.mojang.renderpearl.api.textures.FilterMode;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import java.util.Optional;
import java.util.OptionalDouble;

@Mixin(LevelRenderer.class)
public class OpaqueDepthMixin {
	@Shadow @Final private LevelTargetBundle targets;

	@Inject(method = "lambda$addMainPass$0", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/client/renderer/LevelRenderer;executeSolid(Lnet/minecraft/client/renderer/chunk/ChunkSectionsToRender;Lnet/minecraft/client/renderer/chunk/ChunkSectionsToRender$ImprovedFogTextures;Lnet/minecraft/client/renderer/feature/FeatureRenderDispatcher$PreparedFrame;Lcom/mojang/renderpearl/api/commands/RenderPass;Z)V",
		shift = At.Shift.AFTER))
	private void realisticTnt$captureDepth(CallbackInfo ci, @Local RenderTarget target, @Local LocalRef<RenderPass> active) {
		if (!ShockwaveRenderer.needsOpaqueDepth()) return;
		active.get().close();
		active.set(null);
		ShockwaveRenderer.captureOpaqueDepth(target);
		RenderPass resumed = RenderSystem.getDevice().createCommandEncoder().createRenderPass(
			() -> "realistic_tnt:resume_world", net.minecraft.client.renderer.RenderPassLayouts.COLOR_DEPTH, target.getColorTextureView(), Optional.empty(),
			target.getDepthTextureView(), OptionalDouble.empty());
		active.set(resumed);
		RenderSystem.bindDefaultUniforms(resumed);
		// The terrain shaders after this split still sample the water mask the vanilla pass had bound.
		resumed.setUniform("WaterMaskSampler", this.targets.waterMask.get().getColorTextureView(),
			RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST));
	}
}
