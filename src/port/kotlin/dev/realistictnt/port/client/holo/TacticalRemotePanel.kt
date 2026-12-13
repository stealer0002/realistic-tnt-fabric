package dev.realistictnt.port.client.holo

import dev.realistictnt.FalloutMapRequestPayload
import dev.realistictnt.GeigerCounterItem
import dev.realistictnt.SaveTacticalRemotePayload
import dev.realistictnt.TacticalRemoteItem
import dev.realistictnt.core.BlastMath
import dev.realistictnt.core.DeliveryType
import dev.realistictnt.core.FalloutMath
import dev.realistictnt.core.LodMath
import dev.realistictnt.core.OrdnanceEntry
import dev.realistictnt.core.OrdnanceRegistry
import dev.realistictnt.core.PowerMemory
import dev.realistictnt.core.StrikeFormation
import dev.realistictnt.core.StrikePreview
import dev.realistictnt.core.TacticalRemoteState
import dev.realistictnt.port.client.FalloutMapClient
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking
import net.minecraft.client.Minecraft
import net.minecraft.network.chat.Component
import net.minecraft.resources.ResourceLocation
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.ItemStack
import net.minecraft.world.phys.Vec3
import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sqrt

internal object RemoteAccess {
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
 * Tactical Notebook holographic panel for 1.21.1: interactive explored + LOD + fallout map,
 * ordnance catalog, strike settings saved via [SaveTacticalRemotePayload], and anthem playback.
 * Strike launch stays disabled until server delivery entities and FireTacticalStrikePayload land.
 */
class TacticalRemotePanel(
	private val offHand: Boolean,
	origin: Vec3,
	facing: Vec3,
	initial: TacticalRemoteState,
) : HoloPanel("IVY MIKE — TACTICAL NOTEBOOK", origin, facing) {

	companion object {
		@JvmField
		val DEFAULTS: TacticalRemoteState = TacticalRemoteState()
		const val CONFIRM_TICKS = 60L
		private const val RX = 252
		private const val RW = 240
		private const val MAP_X = RX + (RW - StrikeMapView.SIZE_PX) / 2
		private const val MAP_Y = 26
		private const val REFRESH_RADIUS = 8
		private val lastTargets = HashMap<String, Pair<Int, Int>>()

		fun clearTargets() = lastTargets.clear()
	}

	override val widthPx: Int get() = 498
	override val heightPx: Int get() = 298

	private var state: TacticalRemoteState = initial.sanitized()
	private val powerMemory = PowerMemory()

	var resetArmed: Boolean = false
		private set
	private var resetDeadline: Long = 0L

	private fun selectedEntry(): OrdnanceEntry = OrdnanceRegistry.resolveOrDefault(state.selectedId)

	override val title: String
		get() = "${selectedEntry().code} — TACTICAL NOTEBOOK"

	private var mapMode = true
	private val dimension: String = Minecraft.getInstance().level?.dimension()?.location()?.toString() ?: ""
	private val targetKey: String = Minecraft.getInstance().level?.let { ExploredMap.forLevel(it); ExploredMap.key } ?: dimension

	private val mapView: StrikeMapView = Minecraft.getInstance().player.let { p ->
		val t = lastTargets[targetKey]
		StrikeMapView(t?.first?.plus(0.5) ?: p?.x ?: 0.0, t?.second?.plus(0.5) ?: p?.z ?: 0.0)
	}

	private var target: Pair<Int, Int>? = lastTargets[targetKey]

	private fun requestFallout() {
		if (!ClientPlayNetworking.canSend(FalloutMapRequestPayload.TYPE)) return
		val radius = (StrikeMapView.TEX * mapView.blocksPerTexel * 0.75).coerceAtLeast(1000.0)
		ClientPlayNetworking.send(FalloutMapRequestPayload(dimension, mapView.centerX, mapView.centerZ, radius))
	}

	private var falloutAskedAt = 0L
	private var falloutAskedX = Double.NaN
	private var falloutAskedZ = Double.NaN
	private var falloutAskedZoom = -1

	override fun onOpen() {
		requestFallout()
		AnthemPlayer.ensure(anthemSoundId())
		val mc = Minecraft.getInstance()
		val level = mc.level
		val player = mc.player
		if (level != null && player != null) {
			ExploredMap.refreshAround(level, player.blockX shr 4, player.blockZ shr 4, REFRESH_RADIUS)
		}
	}

	private var refreshIndex = 0
	private fun mapped(x: Int, z: Int): Boolean =
		ExploredMap.cache.get(x shr 4, z shr 4) != null || LodMapClient.colorAt(x, z, LodMath.stepFor(mapView.blocksPerTexel)) != 0

	private var hoverOnMap = false
	private var showOverlay = true
	private var pointerX = 0f
	private var pointerY = 0f

	override fun onPointer(hit: HoloHit?, leftDown: Boolean) {
		if (hit != null) {
			pointerX = hit.x
			pointerY = hit.y
		}
		hoverOnMap = hit != null && mapMode && mapView.contains(MAP_X, MAP_Y, hit.x, hit.y)
		if (!mapMode) return
		val click = mapView.pointer(hit, leftDown) ?: return
		val (wx, wz) = mapView.worldAt(MAP_X, MAP_Y, click.first, click.second)
		val snapBlocks = 4.0 * StrikeMapView.TEX * mapView.blocksPerTexel / StrikeMapView.SIZE_PX
		val snap = StrikeLog.of(targetKey).lastOrNull {
			abs(it.x + 0.5 - wx) <= snapBlocks && abs(it.z + 0.5 - wz) <= snapBlocks
		}
		val bx = snap?.x ?: floor(wx).toInt()
		val bz = snap?.z ?: floor(wz).toInt()
		val player = Minecraft.getInstance().player
		if (!mapped(bx, bz)) {
			player?.displayClientMessage(Component.literal("Terrain not mapped yet: wait a moment for the map to load"), true)
			return
		}
		target = bx to bz
		lastTargets[targetKey] = bx to bz
	}

	override fun prepareRender() {
		if (mapMode) mapView.prepareTexture(tick)
	}

	override fun onTick() {
		val mc = Minecraft.getInstance()
		val player = mc.player
		val level = mc.level
		if (mapMode && player != null && level != null) {
			val radius = mc.options.renderDistance().get()
			val span = 2 * radius + 1
			repeat(4) {
				refreshIndex = (refreshIndex + 1) % (span * span)
				ExploredMap.enqueueIfLoaded(
					level,
					(player.blockX shr 4) + refreshIndex % span - radius,
					(player.blockZ shr 4) + refreshIndex / span - radius,
				)
			}
		}
		if (mapMode && level != null) {
			LodMapClient.request(
				dimension,
				mapView.centerX,
				mapView.centerZ,
				StrikeMapView.TEX * mapView.blocksPerTexel / 2.0,
				LodMath.stepFor(mapView.blocksPerTexel),
				level.gameTime,
			)
		}
		if (mapMode) {
			val moved = abs(mapView.centerX - falloutAskedX) > 256.0 * mapView.blocksPerTexel / 4.0 ||
				abs(mapView.centerZ - falloutAskedZ) > 256.0 * mapView.blocksPerTexel / 4.0 ||
				falloutAskedX.isNaN() || mapView.zoom != falloutAskedZoom
			if (tick - falloutAskedAt >= 100L || (moved && tick - falloutAskedAt >= 10L)) {
				requestFallout()
				falloutAskedAt = tick
				falloutAskedX = mapView.centerX
				falloutAskedZ = mapView.centerZ
				falloutAskedZoom = mapView.zoom
			}
		}
		if (resetArmed && tick > resetDeadline) resetArmed = false
		AnthemPlayer.ensure(anthemSoundId())
	}

	override fun anthemSoundId(): String? = selectedEntry().sounds.anthemSoundId

	override fun build(ui: HoloUi) {
		val entry = selectedEntry()
		ui.frame(title)
		infoCard(ui, entry)
		if (mapMode) {
			mapColumn(ui)
			return
		}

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
		val dive = entry.deliveryType == DeliveryType.DIVE
		if (dive || entry.deliveryType == DeliveryType.SURFACE_SHOT) {
			disabledStepRow(ui, 80, "Drop speed")
			disabledStepRow(ui, 98, "Drop altitude")
		} else {
			stepRow(ui, 80, "Drop speed", info = null, value = String.format(Locale.ROOT, "x%.1f", state.dropSpeed)) { dir ->
				applyState(state.copy(dropSpeed = stepFloat(state.dropSpeed, dir, 0.1f, 0.5f, 2.0f)))
			}
			stepRow(ui, 98, "Drop altitude", info = null, value = "${state.dropAltitude} blk") { dir ->
				applyState(state.copy(dropAltitude = (state.dropAltitude + dir * 8).coerceIn(32, 160)))
			}
		}
		toggleRow(ui, 116, Component.translatable("realistic_tnt.cinematic").string, state.cinematic) {
			applyState(state.copy(cinematic = !state.cinematic))
		}
		var below = 18
		if (dive) {
			stepRow(
				ui, 134, Component.translatable("realistic_tnt.formation").string, info = null,
				value = Component.translatable("realistic_tnt.formation.${state.formation}").string.substringBefore(" (") + " (${state.formation})",
			) { dir -> applyState(state.copy(formation = StrikeFormation.step(state.formation, dir))) }
			below = 36
		}
		ui.text(RX + 8, 120 + below, "Target", HoloColors.TEXT)
		ui.text(RX + 52, 120 + below, targetLabel(), HoloColors.AMBER)
		ui.button(RX + RW - 6 - 48, 117 + below, 48, 14, "MAP", HoloColors.BTN_ORANGE, id = "map") { mapMode = true }

		val label = if (resetArmed) "Confirm reset?" else "Reset defaults"
		ui.button(
			RX, 142 + below, 100, 16, label,
			if (resetArmed) HoloColors.BTN_CONFIRM else HoloColors.BTN,
			id = "reset",
			textColor = if (resetArmed) HoloColors.AMBER else HoloColors.TEXT,
		) { onResetClick() }

		launchButton(ui, RX + 108, 140 + below, RW - 108)
		val danger = preview().dangerRadius
		if (danger > 0.0) {
			ui.text(RX + 8, 166 + below, "Danger radius ${distLabel(danger)} (estimate)", HoloColors.DIM)
		}

		ui.text(RX + RW / 2, 272, "LMB select / + · RMB - · K close", HoloColors.DIM, HoloUi.Align.CENTER)
	}

	private fun mapColumn(ui: HoloUi) {
		val player = Minecraft.getInstance().player
		val px = player?.x ?: 0.0
		val pz = player?.z ?: 0.0
		val preview = preview()
		val t = target
		mapView.draw(ui, MAP_X, MAP_Y, px, pz, t)
		if (showOverlay) {
			mapView.drawHistory(ui, MAP_X, MAP_Y, StrikeLog.of(targetKey))
			if (t != null) {
				mapView.drawRings(ui, MAP_X, MAP_Y, t.first + 0.5, t.second + 0.5, preview.rings)
				mapView.drawPredictedPlume(ui, MAP_X, MAP_Y, t.first + 0.5, t.second + 0.5, preview, FalloutMapClient.windHeading)
			}
		}
		addRegion(MAP_X, MAP_Y, StrikeMapView.SIZE_PX, StrikeMapView.SIZE_PX, true, "map") { btn ->
			if (btn == 0) mapView.press(pointerX, pointerY)
		}

		val y = MAP_Y + StrikeMapView.SIZE_PX + 4
		ui.button(RX, y, 18, 16, "-", HoloColors.BTN, id = "map zoom out") { mapView.zoomBy(-1) }
		ui.button(RX + 22, y, 18, 16, "+", HoloColors.BTN, id = "map zoom in") { mapView.zoomBy(1) }
		ui.button(RX + 44, y, 24, 16, "ME", HoloColors.BTN, id = "map center") { mapView.centerOn(px, pz) }
		ui.button(RX + 72, y, 28, 16, "TGT", HoloColors.BTN, enabled = t != null, id = "map target") {
			val tt = target ?: return@button
			mapView.centerOn(tt.first + 0.5, tt.second + 0.5)
			mapView.fitRadius(maxOf(preview.rings.lastOrNull()?.radius ?: 0.0, preview.plumeLength))
		}
		ui.button(
			RX + 104, y, 38, 16, "RINGS", if (showOverlay) HoloColors.BTN_ORANGE else HoloColors.BTN, id = "map overlay",
		) { showOverlay = !showOverlay }
		val span = StrikeMapView.TEX * mapView.blocksPerTexel
		val scale = if (span < 1000) "$span m" else String.format(Locale.ROOT, "%.1f km", span / 1000.0)
		ui.text(RX + 163, y + 4, scale, HoloColors.DIM, HoloUi.Align.CENTER)
		ui.button(RX + RW - 56, y, 56, 16, "SETTINGS", HoloColors.BTN, id = "settings") { mapMode = false }

		val danger = dangerText(preview, px, pz)
		launchButton(ui, RX, y + 20, RW)
		if (danger != null && (tick / 8) % 2 == 0L) {
			ui.text(RX + 4, y + 42, danger, HoloColors.RED, bold = true)
		} else if (danger == null) {
			ui.text(RX + 4, y + 42, "Target: ${targetLabel()}", HoloColors.AMBER)
		}
		falloutLegend(ui)
		if (showOverlay && t != null) ringLegend(ui, preview)
		hoverReadout(ui, preview, px, pz)
		ui.text(RX + RW / 2, y + 54, "Click: target · drag: pan · near X: re-target", HoloColors.DIM, HoloUi.Align.CENTER)
	}

	private fun preview(): StrikePreview.Preview = StrikePreview.of(selectedEntry(), state.effectiveYield())

	private fun dangerText(preview: StrikePreview.Preview, px: Double, pz: Double): String? {
		val t = target ?: return null
		val tx = t.first + 0.5
		val tz = t.second + 0.5
		val dist = hypot(px - tx, pz - tz)
		val zone = StrikePreview.zoneAt(preview, dist)
		if (zone != null && zone != StrikePreview.Zone.GLASS) return "DANGER CLOSE: you're in the ${zone.label.lowercase()} zone"
		if (StrikePreview.underPlume(preview, tx, tz, FalloutMapClient.windHeading, px, pz)) return "DANGER: you're downwind of the fallout"
		return null
	}

	private fun ringLegend(ui: HoloUi, preview: StrikePreview.Preview) {
		var ly = MAP_Y + 14
		for (ring in preview.rings.asReversed()) {
			ui.text(MAP_X + 3, ly, "${ring.zone.label} ${distLabel(ring.radius)}", StrikeMapView.ringColor(ring.zone))
			ly += 9
		}
		if (preview.plumeLength > 0.0) {
			ui.text(MAP_X + 3, ly, "Plume ${distLabel(preview.plumeLength)}", 0xFFD070FF.toInt())
		}
	}

	private fun hoverReadout(ui: HoloUi, preview: StrikePreview.Preview, px: Double, pz: Double) {
		if (!hoverOnMap) return
		val (wx, wz) = mapView.worldAt(MAP_X, MAP_Y, pointerX, pointerY)
		val bx = floor(wx).toInt()
		val bz = floor(wz).toInt()
		val parts = ArrayList<String>()
		parts += "$bx, $bz"
		parts += distLabel(hypot(wx - px, wz - pz))
		var color = HoloColors.TEXT
		if (!mapped(bx, bz)) {
			parts += "loading"
			color = HoloColors.DIM
		} else {
			if (ExploredMap.cache.get(bx shr 4, bz shr 4) == null) parts += "estimated"
			val t = target
			if (t != null) {
				StrikePreview.zoneAt(preview, hypot(wx - t.first - 0.5, wz - t.second - 0.5))?.let {
					parts += it.label.lowercase()
					color = StrikeMapView.ringColor(it)
				}
			}
			val r = FalloutMapClient.rateAt(bx, bz).toDouble()
			if (r >= 0.1) parts += FalloutMath.formatRate(r)
		}
		ui.text(MAP_X + StrikeMapView.SIZE_PX / 2, MAP_Y + StrikeMapView.SIZE_PX - 20, parts.joinToString(" · "), color, HoloUi.Align.CENTER)
	}

	private fun distLabel(blocks: Double): String =
		if (blocks >= 1000.0) String.format(Locale.ROOT, "%.1f km", blocks / 1000.0) else "${blocks.roundToInt()} m"

	private fun falloutLegend(ui: HoloUi) {
		val windText = String.format(
			Locale.ROOT, "Wind %s %.0f km/h", GeigerCounterItem.compass(FalloutMapClient.windHeading),
			FalloutMapClient.windSpeed * 3.6,
		)
		ui.text(MAP_X + 3, MAP_Y + 3, windText, HoloColors.TEXT)
		if (FalloutMapClient.rates.isEmpty() && FalloutMapClient.puffs.isEmpty()) return
		ui.text(MAP_X + StrikeMapView.SIZE_PX - 3, MAP_Y + 3, "☢ FALLOUT", HoloColors.AMBER, HoloUi.Align.RIGHT)
		var lx = MAP_X + 3
		val ly = MAP_Y + StrikeMapView.SIZE_PX - 9
		for ((band, label) in listOf(1 to ".1", 2 to "1", 3 to "10", 4 to "100", 5 to "1k R/h")) {
			ui.fill(lx, ly, 6, 6, FalloutMapClient.tint(band) or (0xFF shl 24), HoloUi.Z_TEXT)
			ui.text(lx + 8, ly - 1, label, HoloColors.TEXT)
			lx += 14 + label.length * 6
		}
		val t = target ?: return
		val r = FalloutMapClient.rateAt(t.first, t.second).toDouble()
		if (r >= 0.1) {
			ui.text(MAP_X + StrikeMapView.SIZE_PX - 3, MAP_Y + 14, "target ${FalloutMath.formatRate(r)}", HoloColors.RED, HoloUi.Align.RIGHT)
		}
	}

	private fun targetLabel(): String {
		val t = target ?: return "none - pick it on the map"
		val player = Minecraft.getInstance().player ?: return "${t.first}, ${t.second}"
		val dx = t.first + 0.5 - player.x
		val dz = t.second + 0.5 - player.z
		val dist = sqrt(dx * dx + dz * dz)
		return "${t.first}, ${t.second} (${distLabel(dist)})"
	}

	/** Launch stays disabled until server strike payload & delivery entities are ported on 1.21.1. */
	private fun launchButton(ui: HoloUi, x: Int, y: Int, w: Int) {
		ui.button(
			x, y, w, 18, "LAUNCH UNAVAILABLE (PORT WIP)", HoloColors.BTN_DISABLED,
			enabled = false, id = "LAUNCH STRIKE", bold = true,
		) {}
	}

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
			x + w / 2, y + 8, "${index + 1}/${all.size} ${entry.code}",
			HoloColors.AMBER, HoloUi.Align.CENTER, bold = true,
		)
		ui.button(x + w - 22, y + 5, 16, 14, "▶", HoloColors.BTN, id = "next_bomb") {
			selectBomb(OrdnanceRegistry.next(state.selectedId))
		}

		val cardTex = ResourceLocation.fromNamespaceAndPath("realistic_tnt", entry.cardTexture)
		ui.image(x + (w - 96) / 2, y + 22, 96, 54, cardTex)

		val flagPath = entry.flagTexture
		if (flagPath != null) {
			ui.image(x + 8, y + 80, 38, 20, ResourceLocation.fromNamespaceAndPath("realistic_tnt", flagPath))
		}
		ui.text(x + 52, y + 86, entry.countryLabel, HoloColors.TEXT)

		ui.text(x + 8, y + 104, entry.displayName, HoloColors.AMBER, bold = true)
		ui.text(x + 8, y + 115, entry.subtitle, HoloColors.DIM)
		ui.fill(x + 8, y + 126, w - 16, 1, HoloColors.CYAN_DIM)

		val specs = entry.cardSpecs.map { it.label to it.value } + (
			"In game" to String.format(Locale.ROOT, "%s x%.1f", BlastMath.formatYield(state.effectiveYield()), state.powerMult)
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
		if (current.isNotEmpty()) lines.add(current.toString())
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

	private fun toggleRow(ui: HoloUi, y: Int, label: String, on: Boolean, toggle: () -> Unit) {
		ui.row(RX - 4, y, RW + 4, 16, "row:$label") { toggle() }
		ui.text(RX + 8, y + 4, label, HoloColors.TEXT)
		ui.button(
			RX + RW - 6 - 48, y + 1, 48, 14, if (on) "ON" else "OFF",
			if (on) HoloColors.BTN_ORANGE else HoloColors.BTN,
			id = "$label toggle",
		) { toggle() }
	}

	private fun disabledToggleRow(ui: HoloUi, y: Int, label: String, valueLabel: String) {
		ui.text(RX + 8, y + 4, label, HoloColors.DIM)
		ui.button(
			RX + RW - 6 - 48, y + 1, 48, 14, valueLabel,
			HoloColors.BTN, enabled = false, id = "$label toggle",
		) {}
	}

	private fun stepRow(ui: HoloUi, y: Int, label: String, info: String?, value: String, step: (Int) -> Unit) {
		ui.row(RX - 4, y, RW + 4, 16, "row:$label") { btn -> step(if (btn == 1) -1 else 1) }
		ui.text(RX + 8, y + 4, label, HoloColors.TEXT)
		if (info != null) ui.text(RX + 90, y + 4, info, HoloColors.DIM)
		ui.text(RX + 168, y + 4, value, HoloColors.AMBER, HoloUi.Align.CENTER)
		ui.button(RX + 196, y + 1, 16, 14, "-", HoloColors.BTN, id = "$label [-]") { step(-1) }
		ui.button(RX + 216, y + 1, 16, 14, "+", HoloColors.BTN, id = "$label [+]") { step(1) }
	}

	private fun disabledStepRow(ui: HoloUi, y: Int, label: String) {
		ui.text(RX + 8, y + 4, label, HoloColors.DIM)
		ui.text(RX + 168, y + 4, "N/A", HoloColors.DIM, HoloUi.Align.CENTER)
		ui.button(RX + 196, y + 1, 16, 14, "-", HoloColors.BTN, enabled = false, id = "$label [-]") {}
		ui.button(RX + 216, y + 1, 16, 14, "+", HoloColors.BTN, enabled = false, id = "$label [+]") {}
	}

	private fun stepFloat(value: Float, dir: Int, step: Float, lo: Float, hi: Float): Float =
		(((value + dir * step) * 10.0f).roundToInt() / 10.0f).coerceIn(lo, hi)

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
			formation = d.formation,
			cinematic = d.cinematic,
		)
	}

	private fun applyState(newState: TacticalRemoteState) {
		state = newState.sanitized()
		powerMemory.remember(state.selectedId, state.powerMult)
		RemoteAccess.resolve(offHand)?.let { TacticalRemoteItem.writeState(it, state) }
		if (ClientPlayNetworking.canSend(SaveTacticalRemotePayload.TYPE)) {
			ClientPlayNetworking.send(SaveTacticalRemotePayload(offHand, state))
		}
	}
}
