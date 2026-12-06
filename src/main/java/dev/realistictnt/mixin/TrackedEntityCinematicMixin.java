package dev.realistictnt.mixin;

import dev.realistictnt.CinematicSessions;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Entity tracking distance of a player in a cinematic is measured from the anchor instead of the body,
 * so aircraft, bombs and parachutes around the shot are sent to the client.
 */
@Mixin(targets = "net.minecraft.server.level.ChunkMap$TrackedEntity")
public abstract class TrackedEntityCinematicMixin {
	@Shadow @Final Entity entity;

	@Redirect(
		method = "updatePlayer",
		at = @At(
			value = "INVOKE",
			target = "Lnet/minecraft/server/level/ServerPlayer;position()Lnet/minecraft/world/phys/Vec3;"
		)
	)
	private Vec3 realisticTnt$anchorOrBody(ServerPlayer player) {
		if (this.entity.level() instanceof ServerLevel level) {
			Vec3 anchor = CinematicSessions.anchorPos(player, level);
			if (anchor != null) return anchor;
		}
		return player.position();
	}
}
