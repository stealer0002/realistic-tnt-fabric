package dev.realistictnt.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * ThreadedLevelLightEngine.lightChunk ends with setLightCorrect(true) on the light thread. On a live LevelChunk
 * that marks it unsaved, which touches ChunkMap's non-thread-safe unsaved set off the server thread
 * (C2ME throws "Async chunk modification"). Hop that one call back to the server thread.
 */
@Mixin(ChunkAccess.class)
public abstract class ChunkLightCorrectMixin {
	@WrapOperation(
		method = "setLightCorrect(Z)V",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/chunk/ChunkAccess;setUnsaved(Z)V")
	)
	private void realisticTnt$markUnsavedOnServerThread(ChunkAccess chunk, boolean unsaved, Operation<Void> original) {
		if (chunk instanceof LevelChunk lc && lc.getLevel() instanceof ServerLevel sl && !sl.getServer().isSameThread()) {
			sl.getServer().execute(() -> original.call(chunk, unsaved));
			return;
		}
		original.call(chunk, unsaved);
	}
}
