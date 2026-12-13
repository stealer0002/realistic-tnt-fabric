package dev.realistictnt.port.client.holo

import dev.realistictnt.TacticalRemoteItem
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.core.BlockPos
import net.minecraft.network.chat.Component
import net.minecraft.world.level.ClipContext
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import kotlin.math.max

object HoloPanelController {
	private var active: HoloPanel? = null
	private var openedLevel: ClientLevel? = null

	val current: HoloPanel?
		get() = active

	fun close() {
		AnthemPlayer.stop()
		val panel = active ?: return
		active = null
		openedLevel = null
		panel.onClose()
	}

	private fun open(client: Minecraft, panel: HoloPanel) {
		close()
		active = panel
		openedLevel = client.level
		panel.onOpen()
	}

	fun openTacticalRemote(client: Minecraft, offHand: Boolean) {
		val player = client.player ?: return
		val stack = RemoteAccess.resolve(offHand) ?: run {
			player.displayClientMessage(Component.literal("No Tactical Notebook found"), true)
			return
		}
		val (origin, facing) = frontOf(player)
		open(client, TacticalRemotePanel(offHand, origin, facing, TacticalRemoteItem.readState(stack)))
	}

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

	fun openAssembly(client: Minecraft, tablePos: BlockPos) {
		val player = client.player ?: return
		val (origin, facing) = frontOf(player, alongLook = true)
		open(client, BombAssemblyPanel(tablePos, origin, facing))
	}

	private fun frontOf(player: LocalPlayer, alongLook: Boolean = false): Pair<Vec3, Vec3> {
		val eye = player.getEyePosition(1.0f)
		val fwd = if (alongLook) player.getViewVector(1.0f) else Vec3.directionFromRotation(0.0f, player.yRot)
		var dist = HoloLayout.OPEN_DISTANCE
		val far = eye.add(fwd.scale(dist))
		val hit = player.level().clip(
			ClipContext(eye, far, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player)
		)
		if (hit.type == HitResult.Type.BLOCK) {
			dist = max(HoloLayout.MIN_OPEN_DISTANCE, eye.distanceTo(hit.location) - 0.3)
		}
		val origin = eye.add(fwd.scale(dist))
		val horiz = if (alongLook && (fwd.x * fwd.x + fwd.z * fwd.z) > 1e-4) fwd else Vec3.directionFromRotation(0.0f, player.yRot)
		return origin to Vec3(-horiz.x, 0.0, -horiz.z)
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
		panel.advanceTick()
		if (client.screen != null) {
			panel.hoveredIndex = -1
			panel.onPointer(null, false)
			return
		}

		val eye = player.getEyePosition(1.0f)
		val dir = player.getViewVector(1.0f)
		val hit = panel.hit(eye, dir, eye)
		if (hit == null) {
			panel.hoveredIndex = -1
			panel.onPointer(null, client.mouseHandler.isLeftPressed)
			return
		}

		val index = panel.regionAt(hit.x, hit.y)
		panel.hoveredIndex = index
		panel.onPointer(hit, client.mouseHandler.isLeftPressed)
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
		panel.flash(index)
		HoloSounds.click()
		region.onClick(button)
	}
}
