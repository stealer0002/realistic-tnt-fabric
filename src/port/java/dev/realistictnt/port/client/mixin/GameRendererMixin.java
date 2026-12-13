package dev.realistictnt.port.client.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.realistictnt.port.client.ShockwaveRenderer;
import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.server.packs.resources.ResourceProvider;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GameRenderer.class)
public class GameRendererMixin {
	@WrapOperation(
		method = "renderLevel",
		at = @At(
			value = "INVOKE",
			target = "Lnet/minecraft/client/renderer/LevelRenderer;renderLevel(Lnet/minecraft/client/DeltaTracker;ZLnet/minecraft/client/Camera;Lnet/minecraft/client/renderer/GameRenderer;Lnet/minecraft/client/renderer/LightTexture;Lorg/joml/Matrix4f;Lorg/joml/Matrix4f;)V"
		)
	)
	private void realisticTnt$wrapRenderLevel(
		LevelRenderer instance,
		DeltaTracker deltaTracker,
		boolean renderBlockOutline,
		Camera camera,
		GameRenderer gameRenderer,
		LightTexture lightTexture,
		Matrix4f frustumMatrix,
		Matrix4f projectionMatrix,
		Operation<Void> original
	) {
		ShockwaveRenderer.beginFrame();
		original.call(instance, deltaTracker, renderBlockOutline, camera, gameRenderer, lightTexture, frustumMatrix, projectionMatrix);
		ShockwaveRenderer.render(gameRenderer, camera, deltaTracker, frustumMatrix, projectionMatrix);
	}

	@Inject(method = "reloadShaders", at = @At("TAIL"))
	private void realisticTnt$reloadShockwaveShader(ResourceProvider resourceProvider, CallbackInfo ci) {
		ShockwaveRenderer.onShadersReloaded();
	}

	@Inject(method = "close", at = @At("HEAD"))
	private void realisticTnt$closeShockwaveRenderer(CallbackInfo ci) {
		ShockwaveRenderer.close();
	}
}
