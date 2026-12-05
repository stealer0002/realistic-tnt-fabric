package dev.realistictnt.client.holo

import dev.realistictnt.SaveTacticalRemotePayload
import dev.realistictnt.TacticalRemoteItem
import dev.realistictnt.core.OrdnanceRegistry
import dev.realistictnt.core.TacticalRemoteState
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking
import net.minecraft.client.Minecraft
import net.minecraft.network.chat.Component
import net.minecraft.resources.Identifier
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
 *
 * Layout (panel pixels, 432 x 264): a bomb info card on the left (x 6..176) with the Ivy Mike texture,
 * the US flag, the name and the specs; the settings column on the right (x 184..426) with seven
 * 16 px rows on an 18 px pitch from y = 26, then the reset and launch buttons and a footer hint.
 */
class TacticalRemotePanel(
	private val offHand: Boolean,
	origin: Vec3,
	facing: Vec3,
	initial: TacticalRemoteState,
) : HoloPanel("IVY MIKE — TACTICAL REMOTE", origin, facing) {

	companion object {
		/** The values a fresh remote starts with. The reset button restores these. */
		@JvmField
		val DEFAULTS: TacticalRemoteState = TacticalRemoteState()

		/** Ticks the reset button stays armed for a second click (3 s at 20 ticks per second). */
		const val CONFIRM_TICKS = 60L

		/** Settings column: left edge and width, in panel pixels. */
		private const val RX = 184
		private const val RW = 242

		private val MOAB_TEXTURE: Identifier =
			Identifier.fromNamespaceAndPath("realistic_tnt", "textures/gui/moab_thumb.png")

		/** Flag colours. */
		private val FLAG_RED = 0xFFB22234.toInt()
		private val FLAG_WHITE = 0xFFFFFFFF.toInt()
		private val FLAG_BLUE = 0xFF3C3B6E.toInt()
	}

	override val widthPx: Int get() = 432
	override val heightPx: Int get() = 264

	private var state: TacticalRemoteState = initial.sanitized()

	/** True between the first and second click of the reset button. */
	var resetArmed: Boolean = false
		private set
	private var resetDeadline: Long = 0L

	override fun onOpen() {
		AnthemPlayer.ensure(anthemCountry())
	}

	override fun onTick() {
		if (resetArmed && tick > resetDeadline) resetArmed = false
		// Follows the selected bomb: switches anthems when the country changes, and is a no-op otherwise.
		AnthemPlayer.ensure(anthemCountry())
	}

	/** The selected ordnance's country decides the anthem. Unknown ids fall back to the default bomb. */
	override fun anthemCountry(): String? = OrdnanceRegistry.resolveOrDefault(state.selectedId).country

	override fun build(ui: HoloUi) {
		ui.frame(title)
		infoCard(ui)

		toggleRow(ui, 26, "Parachute", state.parachute) { applyState(state.copy(parachute = !state.parachute)) }
		toggleRow(ui, 44, "Warning siren", state.siren) { applyState(state.copy(siren = !state.siren)) }

		stepRow(
			ui, 62, "Power",
			info = String.format(Locale.ROOT, "%,d TNT", state.effectiveYield().roundToInt()),
			value = String.format(Locale.ROOT, "x%.1f", state.powerMult),
		) { dir ->
			applyState(state.copy(powerMult = stepFloat(state.powerMult, dir, 0.1f, 0.5f, 4.0f)))
		}
		stepRow(
			ui, 80, "Drop speed",
			info = null,
			value = String.format(Locale.ROOT, "x%.1f", state.dropSpeed),
		) { dir ->
			applyState(state.copy(dropSpeed = stepFloat(state.dropSpeed, dir, 0.1f, 0.5f, 2.0f)))
		}
		stepRow(ui, 98, "Drop altitude", info = null, value = "${state.dropAltitude} blk") { dir ->
			applyState(state.copy(dropAltitude = (state.dropAltitude + dir * 8).coerceIn(32, 160)))
		}
		stepRow(ui, 116, "Strike range", info = null, value = "${state.strikeRange} blk") { dir ->
			applyState(state.copy(strikeRange = (state.strikeRange + dir * 16).coerceIn(64, 320)))
		}
		stepRow(
			ui, 134, "Cooldown",
			info = null,
			value = String.format(Locale.ROOT, "%.1f s", state.cooldownTicks / 20.0f),
		) { dir ->
			applyState(state.copy(cooldownTicks = (state.cooldownTicks + dir * 10).coerceIn(0, 200)))
		}

		// Reset is two-step: the first click arms it, a second click within CONFIRM_TICKS resets.
		val label = if (resetArmed) "Confirm reset?" else "Reset defaults"
		ui.button(
			RX, 160, 100, 16, label,
			if (resetArmed) HoloColors.BTN_CONFIRM else HoloColors.BTN,
			id = "reset",
			textColor = if (resetArmed) HoloColors.AMBER else HoloColors.TEXT,
		) { onResetClick() }

		// Primary action: taller, red, bold.
		ui.button(
			RX + 108, 158, RW - 108, 18, "> LAUNCH STRIKE <", HoloColors.BTN_RED,
			id = "LAUNCH STRIKE", bold = true,
		) { armAndClose() }

		ui.text(RX + RW / 2, 232, "LMB select / + · RMB - · K close", HoloColors.DIM, HoloUi.Align.CENTER)
	}

	/** Left column: texture, flag, name, and the bomb specs. Values are English only. */
	private fun infoCard(ui: HoloUi) {
		val x = 6
		val y = 26
		val w = 170
		val h = 232
		ui.fill(x, y, w, h, HoloColors.CARD_BG)
		ui.frameRect(x, y, w, h, 1, HoloColors.EDGE)

		ui.image(x + (w - 96) / 2, y + 8, 96, 54, MOAB_TEXTURE)

		flag(ui, 14, 96)
		ui.text(58, 101, "USA", HoloColors.TEXT)

		ui.text(14, 122, "Ivy Mike", HoloColors.AMBER, bold = true)
		ui.text(14, 133, ui.ellipsize("Atomic device", 146), HoloColors.DIM)
		ui.fill(14, 144, 142, 1, HoloColors.CYAN_DIM)

		val yield = state.effectiveYield().roundToInt()
		val specs = listOf(
			"Type" to "Thermonuclear",
			"Country" to "United States",
			"Test" to "Operation Ivy",
			"Date" to "1 Nov 1952",
			"Site" to "Enewetak Atoll",
			"Real yield" to "10.4 Mt",
			"Mass" to "~74 t",
			"In game" to String.format(Locale.ROOT, "%,d TNT x%.1f", yield, state.powerMult),
		)
		var sy = 142
		for ((label, value) in specs) {
			ui.text(14, sy, label, HoloColors.DIM)
			ui.text(74, sy, ui.ellipsize(value, 94), HoloColors.TEXT)
			sy += 10
		}
	}

	/** US flag, drawn with fills: 13 stripes, a blue canton over the top seven, and a dot grid of stars. */
	private fun flag(ui: HoloUi, x: Int, y: Int) {
		val w = 38
		val h = 20
		val stripes = 13
		for (i in 0 until stripes) {
			val y0 = i * h / stripes
			val y1 = (i + 1) * h / stripes
			ui.fill(x, y + y0, w, y1 - y0, if (i % 2 == 0) FLAG_RED else FLAG_WHITE, HoloUi.Z_HOVER)
		}
		val cw = w * 2 / 5
		val ch = 7 * h / stripes
		ui.fill(x, y, cw, ch, FLAG_BLUE, HoloUi.Z_HOVER + 0.01f)
		for (row in 0 until 5) {
			for (col in 0 until 5) {
				ui.fill(x + 2 + col * 3, y + 2 + row * 2, 1, 1, FLAG_WHITE, HoloUi.Z_HOVER + 0.02f)
			}
		}
	}

	/** Toggle row: the whole row flips the setting, and so does the ON/OFF button. */
	private fun toggleRow(ui: HoloUi, y: Int, label: String, on: Boolean, toggle: () -> Unit) {
		ui.row(RX - 4, y, RW + 4, 16, "row:$label") { toggle() }
		ui.text(RX + 8, y + 4, label, HoloColors.TEXT)
		ui.button(
			RX + RW - 6 - 48, y + 1, 48, 14, if (on) "ON" else "OFF",
			if (on) HoloColors.BTN_ORANGE else HoloColors.BTN,
			id = "$label toggle",
		) { toggle() }
	}

	/** Row with [-] and [+] buttons (16 x 14 px, 4 px apart). Clicking the row steps +1 with left and -1 with right. */
	private fun stepRow(
		ui: HoloUi,
		y: Int,
		label: String,
		info: String?,
		value: String,
		step: (Int) -> Unit,
	) {
		ui.row(RX - 4, y, RW + 4, 16, "row:$label") { btn -> step(if (btn == 1) -1 else 1) }
		ui.text(RX + 8, y + 4, label, HoloColors.TEXT)
		if (info != null) ui.text(RX + 92, y + 4, info, HoloColors.DIM)
		ui.text(RX + 170, y + 4, value, HoloColors.AMBER, HoloUi.Align.CENTER)
		ui.button(RX + 200, y + 1, 16, 14, "-", HoloColors.BTN, id = "$label [-]") { step(-1) }
		ui.button(RX + 220, y + 1, 16, 14, "+", HoloColors.BTN, id = "$label [+]") { step(1) }
	}

	private fun stepFloat(value: Float, dir: Int, step: Float, lo: Float, hi: Float): Float {
		val next = ((value + dir * step) * 10.0f).roundToInt() / 10.0f
		return next.coerceIn(lo, hi)
	}

	private fun onResetClick() {
		if (resetArmed && tick <= resetDeadline) {
			resetArmed = false
			applyState(resetState())
		} else {
			resetArmed = true
			resetDeadline = tick + CONFIRM_TICKS
		}
	}

	private fun resetState(): TacticalRemoteState {
		val d = DEFAULTS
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
			Component.literal("Ivy Mike armed — aim and right-click to drop")
		)
	}
}
