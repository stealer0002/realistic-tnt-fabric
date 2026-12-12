package dev.realistictnt.client.holo

import dev.realistictnt.TacticalRemoteItem
import dev.realistictnt.ModContent
import dev.realistictnt.DroneStation
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.core.BlockPos
import net.minecraft.network.chat.Component
import net.minecraft.world.level.ClipContext
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import kotlin.math.max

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

	/**
	 * Closes the open panel, if any. Every close path goes through here (the [X] button, the K key,
	 * LAUNCH, a replaced panel, death, leaving the level, disconnect), so the anthem stops here too.
	 */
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

	/** Shift+Right-click with the remote, sent by the server. */
	fun openTacticalRemote(client: Minecraft, offHand: Boolean) {
		val player = client.player ?: return
		val stack = RemoteAccess.resolve(offHand) ?: run {
			player.sendOverlayMessage(Component.literal("No Tactical Notebook found"))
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

	fun openStation(client: Minecraft, pos: BlockPos) {
		val (center, facing) = frontOf(client.player ?: return, alongLook = true)
		// Keep the bottom of the upright panel clear of the station and surrounding floor.
		val origin = Vec3(center.x, max(center.y, pos.y + 3.0 / 16 + 96 * HoloLayout.PX_BLOCKS), center.z)
		open(client, object : HoloPanel(Component.translatable("block.realistic_tnt.drone_station").string, origin, facing) {
			override val heightPx = 190
			override val widthPx = 300
			override fun stillValid(level: ClientLevel) = level.getBlockState(pos).`is`(ModContent.DRONE_STATION)
			override fun build(ui: HoloUi) {
				val state = client.level?.getBlockState(pos) ?: return
				if (!state.`is`(ModContent.DRONE_STATION)) return
				ui.frame(title)
				val meter = state.getValue(DroneStation.METER)
				ui.text(14, 35, Component.translatable("realistic_tnt.drone.slot").string, HoloColors.CYAN)
				for (i in 0..3) ui.fill(14 + 65 * i, 52, 59, 12, if (meter > i + 1) HoloColors.GREEN else HoloColors.EDGE)
				for (i in 0..5) ui.text(14, 78 + 17 * i,
					ui.ellipsize(Component.translatable("realistic_tnt.drone.help$i").string, 274), HoloColors.TEXT)
			}
		})
	}

	fun openAssembly(client: Minecraft, tablePos: BlockPos) {
		val player = client.player ?: return
		// Same placement as the remote: at eye height in front of the player, so the whole frame
		// (title bar and [X]) is on screen instead of hanging above the table.
		val (origin, facing) = frontOf(player, alongLook = true)
		open(client, BombAssemblyPanel(tablePos, origin, facing))
	}

	/**
	 * Panel centre [HoloLayout.OPEN_DISTANCE] blocks ahead of the eyes, at eye height, with the normal
	 * facing back at the player. If a solid block lies between the eyes and that point, the panel is
	 * moved closer to just in front of the block, but never nearer than [HoloLayout.MIN_OPEN_DISTANCE].
	 */
	private fun frontOf(player: LocalPlayer, alongLook: Boolean = false): Pair<Vec3, Vec3> {
		val eye = player.getEyePosition(1.0f)
		// Horizontal forward by default. With alongLook the panel sits on the crosshair line instead,
		// so a panel opened on a block below eye level stays fully on screen.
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
		// A vanilla screen (pause menu, chat, inventory) takes the mouse, so the panel does not take input.
		if (client.gui.screen() != null) {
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
		// Before the clicks: a press this tick starts a drag that the next tick's pointer call follows.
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
