package dev.realistictnt

import dev.realistictnt.core.BlastConfig
import net.minecraft.commands.Commands
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.level.gamerules.GameRules
import java.util.UUID

/**
 * Server rules for Tactical Remote strikes, so a multiplayer server is not a free 10 Mt launcher. The host of a
 * singleplayer or LAN world is never limited; everyone else needs operator rights (STRIKE_OPS_ONLY) and waits
 * STRIKE_COOLDOWN_SECS between strikes. The tntExplodes game rule turns strikes off for everyone.
 */
object StrikeRules {
	private val lastStrike = HashMap<UUID, Long>()

	private fun isHost(player: ServerPlayer): Boolean =
		player.level().server.isSingleplayerOwner(player.nameAndId())

	fun mayTarget(player: ServerPlayer): Boolean {
		if (isHost(player) || !BlastConfig.get().strikeOpsOnly) return true
		return Commands.hasPermission<net.minecraft.commands.CommandSourceStack>(Commands.LEVEL_GAMEMASTERS).test(player.createCommandSourceStack())
	}

	/** Checks the rules and tells the player why a strike is refused. Records the strike when it passes. */
	fun tryStrike(player: ServerPlayer): Boolean {
		if (!player.level().gameRules.get(GameRules.TNT_EXPLODES)) return refuse(player, "TNT is disabled on this world (tntExplodes)")
		if (!mayTarget(player)) return refuse(player, "Only operators can call strikes on this server")
		if (isHost(player)) return true
		val now = player.level().server.tickCount.toLong()
		val wait = BlastConfig.get().strikeCooldownSecs * 20L
		val prev = lastStrike[player.uuid]
		if (prev != null && now - prev < wait) {
			return refuse(player, "Next strike in ${(wait - (now - prev) + 19) / 20}s")
		}
		return true
	}

	/** Called once the strike is actually in the air. */
	fun noteStrike(player: ServerPlayer) {
		lastStrike[player.uuid] = player.level().server.tickCount.toLong()
	}

	private fun refuse(player: ServerPlayer, why: String): Boolean {
		player.sendOverlayMessage(Component.literal(why).withStyle { it.withColor(0xFF5555) })
		return false
	}
}
