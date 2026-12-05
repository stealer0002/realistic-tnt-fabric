package dev.realistictnt.client.holo

import dev.realistictnt.SaveTacticalRemotePayload
import dev.realistictnt.TacticalRemoteItem
import dev.realistictnt.core.BlastMath
import dev.realistictnt.core.DeliveryType
import dev.realistictnt.core.OrdnanceEntry
import dev.realistictnt.core.PowerMemory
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
 * [SaveTacticalRemotePayload]. Supports cycling across all registered ordnance entries in
 * [OrdnanceRegistry.ALL].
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
		private const val RX = 252
		private const val RW = 240
	}

	override val widthPx: Int get() = 498
	override val heightPx: Int get() = 298

	private var state: TacticalRemoteState = initial.sanitized()

	private val powerMemory = PowerMemory()

	/** True between the first and second click of the reset button. */
	var resetArmed: Boolean = false
		private set
	private var resetDeadline: Long = 0L

	private fun selectedEntry(): OrdnanceEntry = OrdnanceRegistry.resolveOrDefault(state.selectedId)

	override val title: String
		get() = "${selectedEntry().code} — TACTICAL REMOTE"

	override fun onOpen() {
		AnthemPlayer.ensure(anthemCountry())
	}

	override fun onTick() {
		if (resetArmed && tick > resetDeadline) resetArmed = false
		// Follows the selected bomb: switches anthems when the country changes, and is a no-op otherwise.
		AnthemPlayer.ensure(anthemCountry())
	}

	/** The selected ordnance's country decides the anthem. Unknown ids fall back to the default bomb. */
	override fun anthemCountry(): String? = selectedEntry().country

	override fun build(ui: HoloUi) {
		val entry = selectedEntry()
		ui.frame(title)
		infoCard(ui, entry)

		if (entry.supportsParachute) {
			toggleRow(ui, 26, "Parachute", state.parachute) { applyState(state.copy(parachute = !state.parachute)) }
		} else {
			disabledToggleRow(ui, 26, "Parachute", "N/A")
		}
		toggleRow(ui, 44, "Warning siren", state.siren) { applyState(state.copy(siren = !state.siren)) }

		stepRow(
			ui, 62, "Power",
			info = BlastMath.formatYield(state.effectiveYield()),
			value = String.format(Locale.ROOT, "x%.1f", state.powerMult),
		) { dir ->
			applyState(state.copy(powerMult = stepFloat(state.powerMult, dir, 0.1f, entry.minPowerMult, entry.maxPowerMult)))
		}
		// A dive bomber flies its own profile, so speed and altitude do not apply to it.
		val dive = entry.deliveryType == DeliveryType.DIVE
		if (dive) {
			disabledStepRow(ui, 80, "Drop speed")
			disabledStepRow(ui, 98, "Drop altitude")
		} else {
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

		ui.text(RX + RW / 2, 272, "LMB select / + · RMB - · K close", HoloColors.DIM, HoloUi.Align.CENTER)
	}

	/** Left column: bomb selector, thumbnail, flag, name, full specs, and optional historical note. */
	private fun infoCard(ui: HoloUi, entry: OrdnanceEntry) {
		val x = 6
		val y = 26
		val w = 240
		val h = 266
		ui.fill(x, y, w, h, HoloColors.CARD_BG)
		ui.frameRect(x, y, w, h, 1, HoloColors.EDGE)

		val all = OrdnanceRegistry.ALL
		val index = all.indexOfFirst { it.id == entry.id }.coerceAtLeast(0)
		ui.button(x + 6, y + 5, 16, 14, "◀", HoloColors.BTN, id = "prev_bomb") {
			selectBomb(OrdnanceRegistry.prev(state.selectedId))
		}
		ui.text(
			x + w / 2,
			y + 8,
			"${index + 1}/${all.size} ${entry.code}",
			HoloColors.AMBER,
			HoloUi.Align.CENTER,
			bold = true,
		)
		ui.button(x + w - 22, y + 5, 16, 14, "▶", HoloColors.BTN, id = "next_bomb") {
			selectBomb(OrdnanceRegistry.next(state.selectedId))
		}

		val cardTex = Identifier.fromNamespaceAndPath("realistic_tnt", entry.cardTexture)
		ui.image(x + (w - 96) / 2, y + 22, 96, 54, cardTex)

		val flagPath = entry.flagTexture
		if (flagPath != null) {
			ui.image(x + 8, y + 80, 38, 20, Identifier.fromNamespaceAndPath("realistic_tnt", flagPath))
		}
		ui.text(x + 52, y + 86, entry.countryLabel, HoloColors.TEXT)

		ui.text(x + 8, y + 104, entry.displayName, HoloColors.AMBER, bold = true)
		ui.text(x + 8, y + 115, entry.subtitle, HoloColors.DIM)
		ui.fill(x + 8, y + 126, w - 16, 1, HoloColors.CYAN_DIM)

		val specs = entry.cardSpecs.map { it.label to it.value } + (
			"In game" to String.format(
				Locale.ROOT,
				"%s x%.1f",
				BlastMath.formatYield(state.effectiveYield()),
				state.powerMult,
			)
		)
		var sy = y + 131
		val valueX = x + 60
		for ((specLabel, value) in specs) {
			ui.text(x + 8, sy, specLabel, HoloColors.DIM)
			ui.text(valueX, sy, value, HoloColors.TEXT)
			sy += 10
		}

		val note = entry.contextNote
		if (!note.isNullOrBlank()) {
			sy += 4
			for (line in wrapText(ui, note, w - 16)) {
				ui.text(x + 8, sy, line, HoloColors.DIM)
				sy += 9
			}
		}
	}

	private fun wrapText(ui: HoloUi, text: String, maxWidth: Int): List<String> {
		val words = text.split(' ').filter { it.isNotEmpty() }
		if (words.isEmpty()) return emptyList()
		val lines = ArrayList<String>()
		val current = StringBuilder()
		for (word in words) {
			if (current.isEmpty()) {
				current.append(word)
			} else {
				val candidate = "$current $word"
				if (ui.width(candidate) <= maxWidth) {
					current.append(' ').append(word)
				} else {
					lines.add(current.toString())
					current.setLength(0)
					current.append(word)
				}
			}
		}
		if (current.isNotEmpty()) {
			lines.add(current.toString())
		}
		return lines
	}

	private fun selectBomb(next: OrdnanceEntry) {
		powerMemory.remember(state.selectedId, state.powerMult)
		val clampedPower = powerMemory.restore(next, state.powerMult)
		val nextParachute = if (next.supportsParachute) {
			if (!selectedEntry().supportsParachute) DEFAULTS.parachute else state.parachute
		} else {
			false
		}
		applyState(state.copy(selectedId = next.id, powerMult = clampedPower, parachute = nextParachute))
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

	/** Disabled toggle row keeping the region id registered so automated checks still find it. */
	private fun disabledToggleRow(ui: HoloUi, y: Int, label: String, valueLabel: String) {
		ui.text(RX + 8, y + 4, label, HoloColors.DIM)
		ui.button(
			RX + RW - 6 - 48, y + 1, 48, 14, valueLabel,
			HoloColors.BTN,
			enabled = false,
			id = "$label toggle",
		) {}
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
		if (info != null) ui.text(RX + 90, y + 4, info, HoloColors.DIM)
		ui.text(RX + 168, y + 4, value, HoloColors.AMBER, HoloUi.Align.CENTER)
		ui.button(RX + 196, y + 1, 16, 14, "-", HoloColors.BTN, id = "$label [-]") { step(-1) }
		ui.button(RX + 216, y + 1, 16, 14, "+", HoloColors.BTN, id = "$label [+]") { step(1) }
	}

	/** Greyed-out step row (N/A), keeping the button ids registered like [disabledToggleRow]. */
	private fun disabledStepRow(ui: HoloUi, y: Int, label: String) {
		ui.text(RX + 8, y + 4, label, HoloColors.DIM)
		ui.text(RX + 168, y + 4, "N/A", HoloColors.DIM, HoloUi.Align.CENTER)
		ui.button(RX + 196, y + 1, 16, 14, "-", HoloColors.BTN, enabled = false, id = "$label [-]") {}
		ui.button(RX + 216, y + 1, 16, 14, "+", HoloColors.BTN, enabled = false, id = "$label [+]") {}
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
		val entry = selectedEntry()
		return state.copy(
			parachute = if (entry.supportsParachute) d.parachute else false,
			siren = d.siren,
			powerMult = d.powerMult.coerceIn(entry.minPowerMult, entry.maxPowerMult),
			dropSpeed = d.dropSpeed,
			dropAltitude = d.dropAltitude,
			strikeRange = d.strikeRange,
			cooldownTicks = d.cooldownTicks,
		)
	}

	private fun applyState(newState: TacticalRemoteState) {
		state = newState.sanitized()
		powerMemory.remember(state.selectedId, state.powerMult)
		RemoteAccess.resolve(offHand)?.let { TacticalRemoteItem.writeState(it, state) }
		ClientPlayNetworking.send(SaveTacticalRemotePayload(offHand, state))
	}

	/**
	 * Saves the configuration, closes the panel, and arms the remote. The server already fires on a
	 * plain right-click with the remote, so no strike is sent from here.
	 */
	private fun armAndClose() {
		val entry = selectedEntry()
		applyState(state)
		HoloPanelController.close()
		Minecraft.getInstance().player?.sendOverlayMessage(
			Component.literal("${entry.displayName} armed — aim and right-click to drop")
		)
	}
}
