package dev.realistictnt.client.mixin;

import dev.realistictnt.client.CinematicClient;
import dev.realistictnt.client.ClientPerfProfiler;
import dev.realistictnt.client.ShockwaveRenderer;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.state.GameRenderState;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GameRenderer.class)
public class GameRendererMixin {
	@Shadow @Final private GameRenderState gameRenderState;

	@Unique
	private final Matrix4f realisticTnt$lastLevelProj = new Matrix4f();

	@Inject(method = "render", at = @At("HEAD"))
	private void realisticTnt$onFrameStart(CallbackInfo ci) {
		ClientPerfProfiler.onFrameStart();
	}

	@Inject(method = "render", at = @At("RETURN"))
	private void realisticTnt$onFrameEnd(CallbackInfo ci) {
		ClientPerfProfiler.onFrameEnd();
	}

	@ModifyArg(
		method = "renderLevel",
		at = @At(
			value = "INVOKE",
			target = "Lnet/minecraft/client/renderer/ProjectionMatrixBuffer;getBuffer(Lorg/joml/Matrix4f;)Lcom/mojang/renderpearl/api/buffers/GpuBufferSlice;"
		),
		index = 0
	)
	private Matrix4f realisticTnt$captureProjMatrix(Matrix4f proj) {
		ShockwaveRenderer.beginFrame();
		this.realisticTnt$lastLevelProj.set(proj);
		CinematicClient.onLevelProjection(this.realisticTnt$lastLevelProj);
		return proj;
	}

	@Inject(
		method = "renderLevel",
		at = @At(
			value = "INVOKE",
			target = "Lnet/minecraft/client/renderer/LevelRenderer;render(Lcom/mojang/blaze3d/resource/GraphicsResourceAllocator;ZLnet/minecraft/client/renderer/state/level/CameraRenderState;Lcom/mojang/renderpearl/api/buffers/GpuBufferSlice;Lorg/joml/Vector4f;ZZ)V",
			shift = At.Shift.AFTER
		)
	)
	private void realisticTnt$renderShockwave(CallbackInfo ci) {
		CinematicClient.onFrameRendered(
			this.realisticTnt$lastLevelProj,
			this.gameRenderState.levelRenderState.cameraRenderState.viewRotationMatrix
		);
		ShockwaveRenderer.render((GameRenderer) (Object) this, this.gameRenderState.levelRenderState, this.realisticTnt$lastLevelProj);
	}

	/** No first-person hand while the cinematic camera is away from the body. */
	@Inject(method = "renderItemInHand", at = @At("HEAD"), cancellable = true)
	private void realisticTnt$noHandInCinematic(
		net.minecraft.client.renderer.state.level.CameraRenderState camera,
		net.minecraft.client.renderer.state.level.PlayerRenderState player,
		com.mojang.renderpearl.api.textures.GpuTextureView target,
		CallbackInfo ci
	) {
		if (dev.realistictnt.client.CinematicClient.isActive()) ci.cancel();
	}

	@Inject(method = "close", at = @At("HEAD"))
	private void realisticTnt$closeShockwaveRenderer(CallbackInfo ci) {
		ShockwaveRenderer.close();
	}
}
