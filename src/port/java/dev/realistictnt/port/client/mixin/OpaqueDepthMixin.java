package dev.realistictnt.port.client.mixin;

import dev.realistictnt.port.client.ShockwaveRenderer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.RenderType;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Captures pre-translucent opaque world depth right before translucent terrain renders so the
 * shockwave post-pass can properly depth-test fireballs, clouds, and tsunamis behind glass/water.
 */
@Mixin(LevelRenderer.class)
public class OpaqueDepthMixin {
	@Inject(method = "renderSectionLayer", at = @At("HEAD"))
	private void realisticTnt$captureOpaqueDepth(
		RenderType renderType,
		double camX,
		double camY,
		double camZ,
		Matrix4f frustumMatrix,
		Matrix4f projectionMatrix,
		CallbackInfo ci
	) {
		if (renderType == RenderType.translucent() && ShockwaveRenderer.needsOpaqueDepth()) {
			ShockwaveRenderer.captureOpaqueDepth(Minecraft.getInstance().getMainRenderTarget());
		}
	}
}
