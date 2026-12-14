package dev.realistictnt.client.holo

import dev.realistictnt.FalloutMapRequestPayload
import dev.realistictnt.FireTacticalStrikePayload
import dev.realistictnt.client.FalloutMapClient
import dev.realistictnt.core.FalloutMath
import dev.realistictnt.PreloadTacticalTargetPayload
import dev.realistictnt.SaveTacticalRemotePayload
import dev.realistictnt.TacticalRemoteItem
import dev.realistictnt.core.BlastMath
import dev.realistictnt.core.DeliveryType
import dev.realistictnt.core.OrdnanceEntry
import dev.realistictnt.core.PowerMemory
import dev.realistictnt.core.StrikeFormation
import dev.realistictnt.core.StrikePreview
import dev.realistictnt.core.OrdnanceRegistry
import dev.realistictnt.core.TacticalRemoteState
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.network.chat.Component
import net.minecraft.resources.ResourceLocation
import net.minecraft.world.entity.player.Inventory
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.ItemStack
import net.minecraft.world.phys.Vec3
import java.util.Locale
import kotlin.math.roundToInt

/** Resolves strictly the Tactical Notebook held in the opened hand (no inventory or opposite-hand fallback). */
internal object RemoteAccess {
	fun resolve(offHand: Boolean, player: Player? = Minecraft.getInstance().player): ItemStack? {
		val p = player ?: return null
		val stack = if (offHand) p.offhandItem else p.mainHandItem
		return if (!stack.isEmpty && stack.item is TacticalRemoteItem) stack else null
	}
}

/**
 * Tactical Notebook: the map where the strike target is picked, and the strike configuration. Each change is written to the client stack and sent with
 * [SaveTacticalRemotePayload]. Supports cycling across all registered ordnance entries in
 * [OrdnanceRegistry.ALL].
 */
class TacticalRemotePanel(
	private val offHand: Boolean,
	origin: Vec3,
	facing: Vec3,
	initial: TacticalRemoteState,
	private val openedSlot: Int = if (offHand) {
		Inventory.SLOT_OFFHAND
	} else {
		Minecraft.getInstance().player?.inventory?.selected ?: -1
	},
) : HoloPanel("IVY MIKE — TACTICAL NOTEBOOK", origin, facing) {

	companion object {
		/** The values a fresh remote starts with. The reset button restores these. */
		@JvmField
		val DEFAULTS: TacticalRemoteState = TacticalRemoteState()

		/** Ticks the reset button stays armed for a second click (3 s at 20 ticks per second). */
		const val CONFIRM_TICKS = 60L

		/** Settings column: left edge and width, in panel pixels. */
		private const val RX = 252
		private const val RW = 240

		/** Map position in panel pixels (right column, centred). */
		private const val MAP_X = RX + (RW - StrikeMapView.SIZE_PX) / 2
		private const val MAP_Y = 26

		/** Chunks around the player re-sampled when the notebook opens, so fresh craters show. */
		private const val REFRESH_RADIUS = 8

		/** Last picked target (block X, Z) per world + dimension, kept while the game runs. */
		private val lastTargets = HashMap<String, Pair<Int, Int>>()

		/** Forgets the picked targets (on disconnect), so another world never opens armed. */
		fun clearTargets() = lastTargets.clear()
	}

	override val widthPx: Int get() = 498
	override val heightPx: Int get() = 298

	private var state: TacticalRemoteState = initial.sanitized()

	/**
	 * Recent states written by this panel instance. Server inventory sync replaces the client [ItemStack]
	 * instance on every save, so comparing stack references would false-close on save; checking slot +
	 * strict hand + expected state catches hotbar switches and swaps to a different notebook stack.
	 */
	private val expectedStates: ArrayDeque<TacticalRemoteState> = ArrayDeque<TacticalRemoteState>(8).apply {
		addLast(state)
	}

	private val powerMemory = PowerMemory()

	override fun stillValid(level: ClientLevel): Boolean {
		val player = Minecraft.getInstance().player ?: return false
		if (!offHand && player.inventory.selected != openedSlot) return false
		val held = RemoteAccess.resolve(offHand, player) ?: return false
		return TacticalRemoteItem.readState(held).sanitized() in expectedStates
	}

	/** True between the first and second click of the reset button. */
	var resetArmed: Boolean = false
		private set
	private var resetDeadline: Long = 0L

	private fun selectedEntry(): OrdnanceEntry = OrdnanceRegistry.resolveOrDefault(state.selectedId)

	override val title: String
		get() = "${selectedEntry().code} — TACTICAL NOTEBOOK"

	/** True while the right column shows the map, false for the settings. The map comes first. */
	private var mapMode = true

	private val dimension: String =
		Minecraft.getInstance().level?.dimension()?.location()?.toString() ?: ""

	/** Key of [lastTargets]: the world and dimension of the explored-map cache. */
	private val targetKey: String = Minecraft.getInstance().level?.let { ExploredMap.forLevel(it); ExploredMap.key } ?: dimension

	private val mapView: StrikeMapView = Minecraft.getInstance().player.let { p ->
		val t = lastTargets[targetKey]
		StrikeMapView(t?.first?.plus(0.5) ?: p?.x ?: 0.0, t?.second?.plus(0.5) ?: p?.z ?: 0.0)
	}

	private var target: Pair<Int, Int>? = lastTargets[targetKey]

	/** Tells the server to start loading the chunks around the target, so the strike finds them ready. */
	private fun preloadTarget() {
		val t = target ?: return
		if (ClientPlayNetworking.canSend(PreloadTacticalTargetPayload.TYPE)) {
			ClientPlayNetworking.send(PreloadTacticalTargetPayload(dimension, t.first + 0.5, t.second + 0.5))
		}
	}

	/** Asks the server for the fallout around the map's view, so hot zones are tinted on it. */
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
		preloadTarget()
		AnthemPlayer.ensure(anthemSoundId())
		val mc = Minecraft.getInstance()
		val level = mc.level
		val player = mc.player
		if (level != null && player != null) {
			ExploredMap.refreshAround(level, player.blockX shr 4, player.blockZ shr 4, REFRESH_RADIUS)
		}
	}

	private var refreshIndex = 0

	/** True when the map knows the terrain at (x, z): explored, or estimated from the world generator. */
	private fun mapped(x: Int, z: Int): Boolean =
		ExploredMap.cache.get(x shr 4, z shr 4) != null || LodMapClient.colorAt(x, z, dev.realistictnt.core.LodMath.stepFor(mapView.blocksPerTexel)) != 0
	private var hoverOnMap = false

	/** Damage rings, predicted plume and earlier strikes on the map. */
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
		// A click right next to an earlier strike re-targets that exact spot.
		val snapBlocks = 4.0 * StrikeMapView.TEX * mapView.blocksPerTexel / StrikeMapView.SIZE_PX
		val snap = StrikeLog.of(targetKey).lastOrNull {
			kotlin.math.abs(it.x + 0.5 - wx) <= snapBlocks && kotlin.math.abs(it.z + 0.5 - wz) <= snapBlocks
		}
		val bx = snap?.x ?: kotlin.math.floor(wx).toInt()
		val bz = snap?.z ?: kotlin.math.floor(wz).toInt()
		val player = Minecraft.getInstance().player
		if (!mapped(bx, bz)) {
			player?.displayClientMessage(Component.literal("Terrain not mapped yet: wait a moment for the map to load"), true)
			return
		}
		target = bx to bz
		lastTargets[targetKey] = bx to bz
		preloadTarget()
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
			// Refresh a bounded slice of loaded terrain per tick, including edits while the map stays open.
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
			LodMapClient.request(dimension, mapView.centerX, mapView.centerZ, StrikeMapView.TEX * mapView.blocksPerTexel / 2.0,
				dev.realistictnt.core.LodMath.stepFor(mapView.blocksPerTexel), level.gameTime)
		}
		// Fallout moves with the wind: refresh every 5 s, or soon after the view was panned or zoomed.
		if (mapMode) {
			val moved = kotlin.math.abs(mapView.centerX - falloutAskedX) > 256.0 * mapView.blocksPerTexel / 4.0 ||
				kotlin.math.abs(mapView.centerZ - falloutAskedZ) > 256.0 * mapView.blocksPerTexel / 4.0 ||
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
		// Follows the selected bomb: switches anthems when the bomb's anthem changes, and is a no-op otherwise.
		AnthemPlayer.ensure(anthemSoundId())
	}

	/** The selected ordnance decides the anthem (newer bombs carry a recording from their own era). */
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
		// A dive bomber flies its own profile and a surface shot does not fly, so speed and altitude do not apply.
		val dive = entry.deliveryType == DeliveryType.DIVE
		if (dive || entry.deliveryType == DeliveryType.SURFACE_SHOT) {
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
		// A dive-bomber strike also picks its Luftwaffe formation; the rows below make room for it.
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
		// The strike range row is gone: the target comes from the map, at any distance.
		ui.text(RX + 8, 120 + below, "Target", HoloColors.TEXT)
		ui.text(RX + 52, 120 + below, targetLabel(), HoloColors.AMBER)
		ui.button(RX + RW - 6 - 48, 117 + below, 48, 14, "MAP", HoloColors.BTN_ORANGE, id = "map") { mapMode = true }

		// Reset is two-step: the first click arms it, a second click within CONFIRM_TICKS resets.
		val label = if (resetArmed) "Confirm reset?" else "Reset defaults"
		ui.button(
			RX, 142 + below, 100, 16, label,
			if (resetArmed) HoloColors.BTN_CONFIRM else HoloColors.BTN,
			id = "reset",
			textColor = if (resetArmed) HoloColors.AMBER else HoloColors.TEXT,
		) { onResetClick() }

		val player = Minecraft.getInstance().player
		launchButton(ui, RX + 108, 140 + below, RW - 108, dangerText(preview(), player?.x ?: 0.0, player?.z ?: 0.0) != null)
		val danger = preview().dangerRadius
		if (danger > 0.0) {
			ui.text(RX + 8, 166 + below, "Danger radius ${distLabel(danger)} (estimate)", HoloColors.DIM)
		}

		ui.text(RX + RW / 2, 272, "LMB select / + · RMB - · K close", HoloColors.DIM, HoloUi.Align.CENTER)
	}

	/** Right column in map mode: the map with its overlays, the view buttons, the way back to the settings, LAUNCH. */
	private fun mapColumn(ui: HoloUi) {
		val player = Minecraft.getInstance().player
		val px = player?.x ?: 0.0
		val pz = player?.z ?: 0.0
		val preview = preview()
		val t = target
		mapView.draw(ui, tick, MAP_X, MAP_Y, px, pz, t)
		if (showOverlay) {
			mapView.drawHistory(ui, MAP_X, MAP_Y, StrikeLog.of(targetKey))
			if (t != null) {
				mapView.drawRings(ui, MAP_X, MAP_Y, t.first + 0.5, t.second + 0.5, preview.rings)
				mapView.drawPredictedPlume(ui, MAP_X, MAP_Y, t.first + 0.5, t.second + 0.5, preview, FalloutMapClient.windHeading)
			}
		}
		addRegion(MAP_X, MAP_Y, StrikeMapView.SIZE_PX, StrikeMapView.SIZE_PX, true, "map") { btn ->
			// The crosshair position comes from the pointer hook, which runs just before the click.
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
		launchButton(ui, RX, y + 20, RW, danger != null)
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

	/** Damage preview of the current bomb and power, from the same formulas as the blast. */
	private fun preview(): StrikePreview.Preview = StrikePreview.of(selectedEntry(), state.effectiveYield())

	/** Warning when the player would be inside the blast or under the plume of their own strike, else null. */
	private fun dangerText(preview: StrikePreview.Preview, px: Double, pz: Double): String? {
		val t = target ?: return null
		val tx = t.first + 0.5
		val tz = t.second + 0.5
		val dist = kotlin.math.hypot(px - tx, pz - tz)
		val zone = StrikePreview.zoneAt(preview, dist)
		if (zone != null && zone != StrikePreview.Zone.GLASS) return "DANGER CLOSE: you're in the ${zone.label.lowercase()} zone"
		if (StrikePreview.underPlume(preview, tx, tz, FalloutMapClient.windHeading, px, pz)) return "DANGER: you're downwind of the fallout"
		return null
	}

	/** Ring radii in their colours over the map's top-left corner, under the wind line. */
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

	/** Coordinates, distance and danger under the pointer, at the bottom of the map. */
	private fun hoverReadout(ui: HoloUi, preview: StrikePreview.Preview, px: Double, pz: Double) {
		if (!hoverOnMap) return
		val (wx, wz) = mapView.worldAt(MAP_X, MAP_Y, pointerX, pointerY)
		val bx = kotlin.math.floor(wx).toInt()
		val bz = kotlin.math.floor(wz).toInt()
		val parts = ArrayList<String>()
		parts += "$bx, $bz"
		parts += distLabel(kotlin.math.hypot(wx - px, wz - pz))
		var color = HoloColors.TEXT
		if (!mapped(bx, bz)) {
			parts += "loading"
			color = HoloColors.DIM
		} else {
			if (ExploredMap.cache.get(bx shr 4, bz shr 4) == null) parts += "estimated"
			val t = target
			if (t != null) {
				StrikePreview.zoneAt(preview, kotlin.math.hypot(wx - t.first - 0.5, wz - t.second - 0.5))?.let {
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

	/** Wind and fallout legend over the map's top edge, plus the rate at the target when it is hot. */
	private fun falloutLegend(ui: HoloUi) {
		val windText = String.format(
			Locale.ROOT, "Wind %s %.0f km/h", dev.realistictnt.GeigerCounterItem.compass(FalloutMapClient.windHeading),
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
		val dist = kotlin.math.sqrt(dx * dx + dz * dz)
		return "${t.first}, ${t.second} (${distLabel(dist)})"
	}

	/** Primary action: taller, red, bold. Disabled until a target is picked on the map. */
	private fun launchButton(ui: HoloUi, x: Int, y: Int, w: Int, dangerClose: Boolean = false) {
		val ready = target != null
		val label = when {
			!ready -> "PICK A TARGET"
			dangerClose -> "! LAUNCH - DANGER CLOSE !"
			else -> "> LAUNCH STRIKE <"
		}
		ui.button(
			x, y, w, 18, label, HoloColors.BTN_RED,
			enabled = ready, id = "LAUNCH STRIKE", bold = true,
		) { launch() }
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
			formation = d.formation,
			cinematic = d.cinematic,
		)
	}

	private fun applyState(newState: TacticalRemoteState) {
		val level = Minecraft.getInstance().level
		if (level == null || !stillValid(level)) {
			HoloPanelController.close()
			return
		}
		val held = RemoteAccess.resolve(offHand) ?: run {
			HoloPanelController.close()
			return
		}
		state = newState.sanitized()
		if (expectedStates.lastOrNull() != state) {
			expectedStates.addLast(state)
			while (expectedStates.size > 8) expectedStates.removeFirst()
		}
		powerMemory.remember(state.selectedId, state.powerMult)
		TacticalRemoteItem.writeState(held, state)
		if (ClientPlayNetworking.canSend(SaveTacticalRemotePayload.TYPE)) {
			ClientPlayNetworking.send(SaveTacticalRemotePayload(offHand, state))
		}
	}

	/** Saves the configuration, sends the strike onto the map target and closes the panel. */
	private fun launch() {
		val t = target ?: return
		val level = Minecraft.getInstance().level
		if (level == null || !stillValid(level)) {
			HoloPanelController.close()
			return
		}
		applyState(state)
		if (HoloPanelController.current !== this) return
		val entry = selectedEntry()
		StrikeLog.expect(targetKey, StrikeLog.Entry(t.first, t.second, entry.code, BlastMath.formatYield(state.effectiveYield())))
		if (ClientPlayNetworking.canSend(FireTacticalStrikePayload.TYPE)) {
			ClientPlayNetworking.send(FireTacticalStrikePayload(offHand, dimension, t.first + 0.5, t.second + 0.5))
		}
		HoloPanelController.close()
	}
}
