package dev.realistictnt.client.holo

import dev.realistictnt.TacticalRemoteItem
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.core.BlockPos
import net.minecraft.network.chat.Component
import net.minecraft.world.phys.Vec3

/**
 * Owns the single open panel, its lifecycle, and its input. Input is handled in
 * START_CLIENT_TICK, which runs before Minecraft.handleKeybinds. While a panel is open and the
 * crosshair is on it, attack and use clicks are consumed and turned into presses on the hovered
 * region. Otherwise vanilla input is left alone.
 */
object HoloPanelController {
	private var active: HoloPanel? = null
	private var openedLevel: ClientLevel? = null

	val current: HoloPanel?
		get() = active

	fun close() {
		val panel = active ?: return
		active = null
		openedLevel = null
		panel.onClose()
	}

	private fun open(client: Minecraft, panel: HoloPanel) {
		close()
		active = panel
		openedLevel = client.level
	}

	/** Shift+Right-click with the remote, sent by the server. */
	fun openTacticalRemote(client: Minecraft, offHand: Boolean) {
		val player = client.player ?: return
		val stack = RemoteAccess.resolve(offHand) ?: run {
			player.sendOverlayMessage(Component.literal("No Tactical Remote found"))
			return
		}
		val (origin, facing) = frontOf(player)
		open(client, TacticalRemotePanel(offHand, origin, facing, TacticalRemoteItem.readState(stack)))
	}

	/** K key: closes an open panel, otherwise opens the remote if the player carries one. */
	fun toggleFromKey(client: Minecraft) {
		if (active != null) {
			close()
			return
		}
		val player = client.player ?: return
		val offHand = player.mainHandItem.item !is TacticalRemoteItem &&
			player.offhandItem.item is TacticalRemoteItem
		val stack = RemoteAccess.resolve(offHand) ?: return
		val (origin, facing) = frontOf(player)
		open(client, TacticalRemotePanel(offHand, origin, facing, TacticalRemoteItem.readState(stack)))
	}

	/** Right-click on a Bomb Assembly Table, sent by the server with the table position. */
	fun openAssembly(client: Minecraft, tablePos: BlockPos) {
		val player = client.player ?: return
		val center = Vec3(tablePos.x + 0.5, tablePos.y + 1.9, tablePos.z + 0.5)
		val toPlayer = Vec3(player.x - (tablePos.x + 0.5), 0.0, player.z - (tablePos.z + 0.5))
		val facing = if (toPlayer.lengthSqr() < 1e-4) frontOf(player).second else toPlayer
		open(client, BombAssemblyPanel(tablePos, center, facing))
	}

	/** Panel centre 2.2 blocks ahead of the eyes, at eye height, and the normal facing back at the player. */
	private fun frontOf(player: LocalPlayer): Pair<Vec3, Vec3> {
		val eye = player.getEyePosition(1.0f)
		val fwd = Vec3.directionFromRotation(0.0f, player.yRot)
		val origin = Vec3(eye.x + fwd.x * HoloLayout.OPEN_DISTANCE, eye.y, eye.z + fwd.z * HoloLayout.OPEN_DISTANCE)
		return origin to Vec3(-fwd.x, 0.0, -fwd.z)
	}

	fun onStartTick(client: Minecraft) {
		val panel = active ?: return
		val player = client.player
		val level = client.level
		if (player == null || level == null || level !== openedLevel ||
			player.isDeadOrDying || player.position().distanceTo(panel.origin) > HoloLayout.MAX_OPEN_RANGE ||
			!panel.stillValid(level)
		) {
			close()
			return
		}
		// A vanilla screen (pause menu, chat, inventory) takes the mouse, so the panel does not take input.
		if (client.gui.screen() != null) {
			panel.hoveredIndex = -1
			return
		}

		val eye = player.getEyePosition(1.0f)
		val dir = player.getViewVector(1.0f)
		val hit = panel.hit(eye, dir, eye)
		if (hit == null) {
			panel.hoveredIndex = -1
			return
		}

		val index = panel.regionAt(hit.x, hit.y)
		panel.hoveredIndex = index
		val options = client.options
		while (options.keyAttack.consumeClick()) {
			if (active === panel) activate(panel, index, 0)
		}
		while (options.keyUse.consumeClick()) {
			if (active === panel) activate(panel, index, 1)
		}
		options.keyAttack.setDown(false)
		options.keyUse.setDown(false)
	}

	private fun activate(panel: HoloPanel, index: Int, button: Int) {
		val region = panel.regions.getOrNull(index) ?: return
		if (!region.enabled) return
		HoloSounds.click()
		region.onClick(button)
	}
}
