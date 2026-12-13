package dev.realistictnt.port.client.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.vertex.VertexBuffer;
import dev.realistictnt.port.client.CloudWaveUniforms;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.ShaderInstance;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(LevelRenderer.class)
public class CloudWaveMixin {
	@WrapOperation(
		method = "renderClouds",
		at = @At(
			value = "INVOKE",
			target = "Lcom/mojang/blaze3d/vertex/VertexBuffer;drawWithShader(Lorg/joml/Matrix4f;Lorg/joml/Matrix4f;Lnet/minecraft/client/renderer/ShaderInstance;)V"
		)
	)
	private void realisticTnt$applyCloudWaves(
		VertexBuffer instance,
		Matrix4f modelViewMatrix,
		Matrix4f projectionMatrix,
		ShaderInstance shader,
		Operation<Void> original,
		@Local(argsOnly = true, ordinal = 0) Matrix4f frustumMatrix,
		@Local(argsOnly = true, ordinal = 0) double camX,
		@Local(argsOnly = true, ordinal = 1) double camY,
		@Local(argsOnly = true, ordinal = 2) double camZ
	) {
		CloudWaveUniforms.apply(shader, frustumMatrix, modelViewMatrix, camX, camY, camZ);
		original.call(instance, modelViewMatrix, projectionMatrix, shader);
	}
}
