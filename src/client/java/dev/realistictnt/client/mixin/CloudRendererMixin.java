package dev.realistictnt.client.mixin;

import com.mojang.renderpearl.api.commands.RenderPass;
import dev.realistictnt.client.ShockwaveRenderer;
import net.minecraft.client.CloudStatus;
import net.minecraft.client.renderer.CloudRenderer;
import net.minecraft.client.renderer.oit.OitRenderPassProvider;
import net.minecraft.client.renderer.oit.OitStage;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(CloudRenderer.class)
public class CloudRendererMixin {
	@Inject(method = "render", at = @At("HEAD"), cancellable = true)
	private void realisticTnt$hideVanillaClouds(CloudStatus status, RenderPass pass, CallbackInfo ci) {
		if (ShockwaveRenderer.shouldHideVanillaClouds()) {
			ci.cancel();
		}
	}

	@Inject(method = "renderOit", at = @At("HEAD"), cancellable = true)
	private void realisticTnt$hideVanillaCloudsOit(
		CloudStatus status,
		OitStage stage,
		GpuTextureView view,
		OitRenderPassProvider.Parameters params,
		CallbackInfo ci
	) {
		if (ShockwaveRenderer.shouldHideVanillaClouds()) {
			ci.cancel();
		}
	}
}
