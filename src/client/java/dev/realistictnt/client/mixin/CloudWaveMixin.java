package dev.realistictnt.client.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.buffers.Std140Builder;
import dev.realistictnt.client.ClientBlastManager;
import net.minecraft.client.renderer.CloudRenderer;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(CloudRenderer.class)
public class CloudWaveMixin {
	@ModifyExpressionValue(method = "<clinit>", at = @At(value = "INVOKE",
		target = "Lcom/mojang/blaze3d/buffers/Std140SizeCalculator;get()I"))
	private static int realisticTnt$waveBufferSize(int size) {
		return ((size + 15) & ~15) + 6 * 16;
	}

	@ModifyExpressionValue(method = "prepare(ILnet/minecraft/client/CloudStatus;FILnet/minecraft/world/phys/Vec3;JF)V",
		at = @At(value = "INVOKE", ordinal = 1,
		target = "Lcom/mojang/blaze3d/buffers/Std140Builder;putVec3(FFF)Lcom/mojang/blaze3d/buffers/Std140Builder;"))
	private Std140Builder realisticTnt$cloudWaves(Std140Builder builder, @Local(argsOnly = true) Vec3 camera) {
		ClientBlastManager.writeCloudWaves(builder, camera);
		return builder;
	}
}
