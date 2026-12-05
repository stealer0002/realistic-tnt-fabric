package dev.realistictnt.client.holo

import dev.realistictnt.SaveTacticalRemotePayload
import dev.realistictnt.TacticalRemoteItem
import dev.realistictnt.core.TacticalRemoteState
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking
import net.minecraft.client.Minecraft
import net.minecraft.network.chat.Component
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.ItemStack
import net.minecraft.world.phys.Vec3
import java.util.Locale
import kotlin.math.roundToInt

/** Finds the Tactical Remote the player is using, the same way the old screen did. */
internal object RemoteAccess {
	/** Preferred hand first, then the other hand, then the first remote in the inventory. */
	fun resolve(offHand: Boolean): ItemStack? {
		val player: Player = Minecraft.getInstance().player ?: return null
		val primary = if (offHand) player.offhandItem else player.mainHandItem
		if (primary.item is TacticalRemoteItem) return primary
		val secondary = if (offHand) player.mainHandItem else player.offhandItem
		if (secondary.item is TacticalRemoteItem) return secondary
		val inv = player.inventory
		for (slot in 0 until inv.containerSize) {
			val stack = inv.getItem(slot)
			if (!stack.isEmpty && stack.item is TacticalRemoteItem) return stack
		}
		return null
	}
}

/**
 * Tactical Remote configuration. Each change is written to the client stack and sent with
 * [SaveTacticalRemotePayload], as the old screen did. The airburst and burst-height fields are
 * not shown; they are carried through unchanged by using [TacticalRemoteState.copy].
 */
class TacticalRemotePanel(
	private val offHand: Boolean,
	origin: Vec3,
	facing: Vec3,
	initial: TacticalRemoteState,
) : HoloPanel("GBU-43/B MOAB — TACTICAL REMOTE", origin, facing) {

	private var state: TacticalRemoteState = initial.sanitized()

	override fun build(ui: HoloUi) {
		ui.frame(title)

		toggleRow(ui, 30, "Parachute", state.parachute) { applyState(state.copy(parachute = !state.parachute)) }
		toggleRow(ui, 51, "Warning siren", state.siren) { applyState(state.copy(siren = !state.siren)) }

		stepRow(
			ui, 72, "Power",
			info = String.format(Locale.ROOT, "%,d TNT", state.effectiveYield().roundToInt()),
			value = String.format(Locale.ROOT, "x%.1f", state.powerMult),
		) { dir ->
			applyState(state.copy(powerMult = stepFloat(state.powerMult, dir, 0.1f, 0.5f, 4.0f)))
		}
		stepRow(
			ui, 93, "Drop speed",
			info = null,
			value = String.format(Locale.ROOT, "x%.1f", state.dropSpeed),
		) { dir ->
			applyState(state.copy(dropSpeed = stepFloat(state.dropSpeed, dir, 0.1f, 0.5f, 2.0f)))
		}
		stepRow(ui, 114, "Drop altitude", info = null, value = "${state.dropAltitude} blk") { dir ->
			applyState(state.copy(dropAltitude = (state.dropAltitude + dir * 8).coerceIn(32, 160)))
		}
		stepRow(ui, 135, "Strike range", info = null, value = "${state.strikeRange} blk") { dir ->
			applyState(state.copy(strikeRange = (state.strikeRange + dir * 16).coerceIn(64, 320)))
		}
		stepRow(
			ui, 156, "Cooldown",
			info = null,
			value = String.format(Locale.ROOT, "%.1f s", state.cooldownTicks / 20.0f),
		) { dir ->
			applyState(state.copy(cooldownTicks = (state.cooldownTicks + dir * 10).coerceIn(0, 200)))
		}

		ui.button(10, 182, 92, 18, "Reset defaults", HoloColors.BTN) {
			applyState(resetState())
		}
		ui.button(110, 182, 168, 18, "LAUNCH STRIKE", HoloColors.BTN_RED) {
			armAndClose()
		}
	}

	private fun toggleRow(ui: HoloUi, y: Int, label: String, on: Boolean, toggle: () -> Unit) {
		ui.row(6, y, 276, 19) { toggle() }
		ui.text(12, y + 5, label, HoloColors.TEXT)
		ui.button(212, y + 2, 56, 15, if (on) "ON" else "OFF", if (on) HoloColors.BTN_ORANGE else HoloColors.BTN) {
			toggle()
		}
	}

	/** Row with [-] and [+] buttons. Clicking the row itself steps +1 with left and -1 with right. */
	private fun stepRow(
		ui: HoloUi,
		y: Int,
		label: String,
		info: String?,
		value: String,
		step: (Int) -> Unit,
	) {
		ui.row(6, y, 276, 19) { btn -> step(if (btn == 1) -1 else 1) }
		ui.text(12, y + 5, label, HoloColors.TEXT)
		if (info != null) ui.text(104, y + 5, info, HoloColors.DIM)
		ui.text(200, y + 5, value, HoloColors.AMBER, HoloUi.Align.CENTER)
		ui.button(222, y + 2, 18, 15, "-", HoloColors.BTN) { step(-1) }
		ui.button(244, y + 2, 18, 15, "+", HoloColors.BTN) { step(1) }
	}

	private fun stepFloat(value: Float, dir: Int, step: Float, lo: Float, hi: Float): Float {
		val next = ((value + dir * step) * 10.0f).roundToInt() / 10.0f
		return next.coerceIn(lo, hi)
	}

	private fun resetState(): TacticalRemoteState {
		val d = TacticalRemoteState()
		return state.copy(
			parachute = d.parachute,
			siren = d.siren,
			powerMult = d.powerMult,
			dropSpeed = d.dropSpeed,
			dropAltitude = d.dropAltitude,
			strikeRange = d.strikeRange,
			cooldownTicks = d.cooldownTicks,
		)
	}

	private fun applyState(newState: TacticalRemoteState) {
		state = newState.sanitized()
		RemoteAccess.resolve(offHand)?.let { TacticalRemoteItem.writeState(it, state) }
		ClientPlayNetworking.send(SaveTacticalRemotePayload(offHand, state))
	}

	/**
	 * Saves the configuration, closes the panel, and arms the remote. The server already fires on a
	 * plain right-click with the remote, so no strike is sent from here.
	 */
	private fun armAndClose() {
		applyState(state)
		HoloPanelController.close()
		Minecraft.getInstance().player?.sendOverlayMessage(
			Component.literal("MOAB armed — aim and right-click to drop")
		)
	}
}
