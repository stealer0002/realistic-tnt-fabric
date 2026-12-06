package dev.realistictnt.mixin;

import dev.realistictnt.CinematicSessions;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * While a player's cinematic camera runs, the chunk tracking view (chunks sent to the client, and the
 * chunk cache centre) is centred on the cinematic anchor instead of the player's body. ChunkMap.tick
 * calls updateChunkTracking for every player each tick, so the view follows the anchor and returns to
 * the body by itself once the session is gone.
 */
@Mixin(ChunkMap.class)
public abstract class ChunkMapCinematicMixin {
	@Shadow @Final ServerLevel level;

	@Redirect(
		method = "updateChunkTracking",
		at = @At(
			value = "INVOKE",
			target = "Lnet/minecraft/server/level/ServerPlayer;chunkPosition()Lnet/minecraft/world/level/ChunkPos;"
		)
	)
	private ChunkPos realisticTnt$anchorOrBody(ServerPlayer player) {
		ChunkPos anchor = CinematicSessions.anchorChunk(player, this.level);
		return anchor != null ? anchor : player.chunkPosition();
	}
}
