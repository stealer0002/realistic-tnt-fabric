package dev.realistictnt

import dev.realistictnt.core.BlastConfig
import net.minecraft.commands.Commands
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.resources.Identifier
import net.minecraft.world.item.Item
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.level.gamerules.GameRules
import java.util.UUID

/**
 * Server rules for Tactical Remote strikes, so a multiplayer server is not a free 10 Mt launcher. The host of a
 * singleplayer or LAN world is never limited; everyone else needs operator rights (STRIKE_OPS_ONLY) and waits
 * STRIKE_COOLDOWN_SECS between strikes. The tntExplodes game rule turns strikes off for everyone.
 * Outside creative every strike uses up the bombs it drops (one per aircraft) from the player's inventory.
 */
object StrikeRules {
	private val lastStrike = HashMap<UUID, Long>()

	private fun isHost(player: ServerPlayer): Boolean =
		player.level().server.isSingleplayerOwner(player.nameAndId())

	fun mayTarget(player: ServerPlayer): Boolean {
		if (isHost(player) || !BlastConfig.get().strikeOpsOnly) return true
		return Commands.hasPermission<net.minecraft.commands.CommandSourceStack>(Commands.LEVEL_GAMEMASTERS).test(player.createCommandSourceStack())
	}

	/** Check at detonation too, in case the rules changed during flight. */
	fun tryStrike(player: ServerPlayer): Boolean {
		if (!player.level().gameRules.get(GameRules.TNT_EXPLODES)) return refuse(player, "TNT is disabled on this world (tntExplodes)")
		return canLaunch(player)
	}

	fun canLaunch(player: ServerPlayer): Boolean {
		if (!mayTarget(player)) return refuse(player, "Only operators can call strikes on this server")
		if (isHost(player)) return true
		val now = player.level().server.tickCount.toLong()
		val wait = BlastConfig.get().strikeCooldownSecs * 20L
		val prev = lastStrike[player.uuid]
		if (prev != null && now >= prev && now - prev < wait) {
			return refuse(player, "Next strike in ${(wait - (now - prev) + 19) / 20}s")
		}
		return true
	}

	/** Called once the strike is actually in the air. */
	fun noteStrike(player: ServerPlayer) {
		lastStrike[player.uuid] = player.level().server.tickCount.toLong()
	}

	private fun bombItem(blockId: String): Item? {
		val id = Identifier.tryParse(blockId) ?: return null
		return if (BuiltInRegistries.ITEM.containsKey(id)) BuiltInRegistries.ITEM.getValue(id) else null
	}

	private fun countOf(player: ServerPlayer, item: Item): Int {
		val inv = player.inventory
		var n = 0
		for (slot in 0 until inv.containerSize) {
			val st = inv.getItem(slot)
			if (st.`is`(item)) n += st.count
		}
		return n
	}

	/** True when the player carries [count] of the bomb (always in creative); tells them otherwise. */
	fun hasBombs(player: ServerPlayer, blockId: String, displayName: String, count: Int): Boolean {
		if (player.isCreative) return true
		val item = bombItem(blockId) ?: return true
		if (countOf(player, item) >= count) return true
		return refuse(player, "You need ${count}x $displayName in your inventory")
	}

	fun takeBombs(player: ServerPlayer, blockId: String, count: Int) {
		if (player.isCreative) return
		val item = bombItem(blockId) ?: return
		var left = count
		val inv = player.inventory
		for (slot in 0 until inv.containerSize) {
			if (left <= 0) break
			val st = inv.getItem(slot)
			if (!st.`is`(item)) continue
			val n = minOf(left, st.count)
			st.shrink(n)
			left -= n
		}
		inv.setChanged()
	}

	private fun refuse(player: ServerPlayer, why: String): Boolean {
		player.sendOverlayMessage(Component.literal(why).withStyle { it.withColor(0xFF5555) })
		return false
	}
}
