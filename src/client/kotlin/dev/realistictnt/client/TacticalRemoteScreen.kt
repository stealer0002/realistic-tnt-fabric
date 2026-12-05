package dev.realistictnt.client

import com.mojang.blaze3d.platform.InputConstants
import dev.realistictnt.FireTacticalStrikePayload
import dev.realistictnt.ModContent
import dev.realistictnt.RealisticTnt
import dev.realistictnt.SaveTacticalRemotePayload
import dev.realistictnt.TacticalRemoteItem
import dev.realistictnt.core.OrdnanceEntry
import dev.realistictnt.core.OrdnanceRegistry
import dev.realistictnt.core.OrdnanceSpec
import dev.realistictnt.core.TacticalRemoteState
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking
import net.minecraft.client.KeyMapping
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.Font
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.input.KeyEvent
import net.minecraft.client.input.MouseButtonEvent
import net.minecraft.client.renderer.RenderPipelines
import net.minecraft.client.resources.sounds.SimpleSoundInstance
import net.minecraft.network.chat.Component
import net.minecraft.resources.Identifier
import net.minecraft.sounds.SoundEvents
import net.minecraft.world.item.ItemStack
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.math.sqrt

internal data class UiRect(val x: Int, val y: Int, val w: Int, val h: Int) {
	fun contains(mx: Double, my: Double): Boolean =
		mx >= x && mx < x + w && my >= y && my < y + h
}

internal data class SliderHitbox(
	val rowRect: UiRect,
	val trackRect: UiRect,
	val minusRect: UiRect,
	val plusRect: UiRect,
)

/**
 * Shared layered-fill UI drawing primitives compatible with MC 26.3 [GuiGraphicsExtractor].
 */
internal object TacticalUiDraw {
	const val CARD_BG: Int = 0xF2FFFFFF.toInt()
	const val CARD_HOVER_BG: Int = 0xFFF5F7FB.toInt()
	const val CARD_WARM_BG: Int = 0xFFFFF4EC.toInt()
	const val CARD_SHADOW: Int = 0x32000000
	const val ACCENT_ORANGE: Int = 0xFFEA7A30.toInt()
	const val ACCENT_ORANGE_HOVER: Int = 0xFFF38C45.toInt()
	const val TEXT_DARK: Int = 0xFF22262E.toInt()
	const val TEXT_SUBTLE: Int = 0xFF7B8290.toInt()
	const val MEDALLION_BG: Int = 0xFFEBEEF3.toInt()
	const val PILL_GREEN_BG: Int = 0xFFE6F6EC.toInt()
	const val PILL_GREEN_TEXT: Int = 0xFF23864D.toInt()
	const val PILL_BLUE_BG: Int = 0xFFE8F1FC.toInt()
	const val PILL_BLUE_TEXT: Int = 0xFF2B6CB0.toInt()
	const val PILL_RED_BG: Int = 0xFFFCEAEA.toInt()
	const val PILL_RED_TEXT: Int = 0xFFD93B3B.toInt()
	const val SWITCH_OFF: Int = 0xFFD0D5DD.toInt()
	const val TRACK_BG: Int = 0xFFE2E6EC.toInt()
	const val BORDER_LIGHT: Int = 0xFFD8DEE8.toInt()
	const val FOOTER_BG: Int = 0x7A10141C
	const val FOOTER_BORDER: Int = 0x38FFFFFF

	fun fillRoundedRect(gui: GuiGraphicsExtractor, x: Int, y: Int, w: Int, h: Int, radius: Int, color: Int) {
		if (w <= 0 || h <= 0) return
		val r = minOf(radius.coerceAtLeast(0), w / 2, h / 2)
		if (r <= 0) {
			gui.fill(x, y, x + w, y + h, color)
			return
		}
		for (row in 0 until h) {
			val inset = cornerInset(row, h, r)
			val x1 = x + inset
			val x2 = x + w - inset
			if (x2 > x1) {
				gui.fill(x1, y + row, x2, y + row + 1, color)
			}
		}
	}

	fun fillRoundedOutline(gui: GuiGraphicsExtractor, x: Int, y: Int, w: Int, h: Int, radius: Int, color: Int) {
		if (w <= 0 || h <= 0) return
		val r = minOf(radius.coerceAtLeast(0), w / 2, h / 2)
		if (r <= 0) {
			gui.outline(x, y, w, h, color)
			return
		}
		for (row in 0 until h) {
			val inset = cornerInset(row, h, r)
			val x1 = x + inset
			val x2 = x + w - inset
			if (x2 <= x1) continue
			if (row == 0 || row == h - 1) {
				gui.fill(x1, y + row, x2, y + row + 1, color)
			} else {
				val prevInset = cornerInset(row - 1, h, r)
				val nextInset = cornerInset(row + 1, h, r)
				val edgeSpan = maxOf(1, maxOf(prevInset, nextInset) - inset)
				gui.fill(x1, y + row, (x1 + edgeSpan).coerceAtMost(x2), y + row + 1, color)
				gui.fill((x2 - edgeSpan).coerceAtLeast(x1), y + row, x2, y + row + 1, color)
			}
		}
	}

	fun drawShadowCard(
		gui: GuiGraphicsExtractor,
		x: Int,
		y: Int,
		w: Int,
		h: Int,
		radius: Int = 6,
		bgColor: Int = CARD_BG,
	) {
		fillRoundedRect(gui, x + 1, y + 2, w, h, radius, CARD_SHADOW)
		fillRoundedRect(gui, x, y, w, h, radius, bgColor)
	}

	fun drawTopAccentStripe(gui: GuiGraphicsExtractor, x: Int, y: Int, w: Int, radius: Int = 6, color: Int = ACCENT_ORANGE) {
		val r = minOf(radius, w / 2)
		for (row in 0 until 2) {
			val inset = if (r > 0 && row < r) cornerInset(row, 16, r) else 0
			gui.fill(x + inset, y + row, x + w - inset, y + row + 1, color)
		}
	}

	fun drawLeftAccentStripe(gui: GuiGraphicsExtractor, x: Int, y: Int, h: Int, radius: Int = 6, color: Int = ACCENT_ORANGE) {
		val r = minOf(radius, h / 2)
		for (row in 0 until h) {
			val inset = if (r > 0) cornerInset(row, h, r) else 0
			val x1 = x + inset
			val x2 = x + 3
			if (x2 > x1) {
				gui.fill(x1, y + row, x2, y + row + 1, color)
			}
		}
	}

	fun drawPillSwitch(
		gui: GuiGraphicsExtractor,
		x: Int,
		y: Int,
		w: Int,
		h: Int,
		enabled: Boolean,
		hovered: Boolean = false,
	) {
		val trackColor = when {
			enabled && hovered -> ACCENT_ORANGE_HOVER
			enabled -> ACCENT_ORANGE
			hovered -> 0xFFBFC6D2.toInt()
			else -> SWITCH_OFF
		}
		fillRoundedRect(gui, x, y, w, h, h / 2, trackColor)
		val knobSize = h - 4
		val knobX = if (enabled) x + w - knobSize - 2 else x + 2
		val knobY = y + 2
		fillRoundedRect(gui, knobX, knobY + 1, knobSize, knobSize, knobSize / 2, 0x26000000)
		fillRoundedRect(gui, knobX, knobY, knobSize, knobSize, knobSize / 2, 0xFFFFFFFF.toInt())
	}

	fun drawWarningTriangle(gui: GuiGraphicsExtractor, cx: Int, cy: Int, size: Int, fillColor: Int, markColor: Int) {
		val halfH = size / 2
		val topY = cy - halfH
		for (row in 0 until size) {
			val halfW = ((row + 1) * (size / 2.0) / size.toDouble()).roundToInt().coerceAtLeast(1)
			gui.fill(cx - halfW, topY + row, cx + halfW + 1, topY + row + 1, fillColor)
		}
		// Crisp exclamation mark inside the triangle.
		gui.fill(cx, topY + 3, cx + 1, topY + size - 4, markColor)
		gui.fill(cx, topY + size - 3, cx + 1, topY + size - 2, markColor)
	}

	fun drawSliderRow(
		gui: GuiGraphicsExtractor,
		font: Font,
		x: Int,
		y: Int,
		w: Int,
		label: String,
		valueText: String,
		fraction: Float,
		active: Boolean,
		mouseX: Int,
		mouseY: Int,
	): SliderHitbox {
		val rowRect = UiRect(x - 4, y - 2, w + 8, 24)
		val btnSize = 11
		val btnY = y + 9
		val minusRect = UiRect(x - 2, btnY - 2, btnSize + 3, btnSize + 4)
		val plusRect = UiRect(x + w - btnSize - 1, btnY - 2, btnSize + 3, btnSize + 4)
		val trackX = x + btnSize + 4
		val trackW = (w - (btnSize + 4) * 2).coerceAtLeast(16)
		val trackRect = UiRect(trackX, y - 2, trackW, 24)

		val mx = mouseX.toDouble()
		val my = mouseY.toDouble()
		val rowHovered = active || rowRect.contains(mx, my)
		val minusHovered = minusRect.contains(mx, my)
		val plusHovered = plusRect.contains(mx, my)

		if (rowHovered) {
			fillRoundedRect(gui, x - 3, y - 2, w + 6, 23, 4, 0xFFF4F6FA.toInt())
		}

		gui.text(font, label, x, y, TEXT_DARK, false)
		val valW = font.width(valueText)
		gui.text(font, valueText, x + w - valW, y, ACCENT_ORANGE, false)

		drawStepMicroButton(gui, x, btnY, btnSize, isPlus = false, hovered = minusHovered)
		drawStepMicroButton(gui, x + w - btnSize, btnY, btnSize, isPlus = true, hovered = plusHovered)

		val trackY = y + 13
		val trackH = 4
		val clamped = fraction.coerceIn(0.0f, 1.0f)
		fillRoundedRect(gui, trackX, trackY, trackW, trackH, 2, TRACK_BG)
		val fillW = (trackW * clamped).roundToInt().coerceIn(0, trackW)
		val accentColor = if (rowHovered) ACCENT_ORANGE_HOVER else ACCENT_ORANGE
		if (fillW > 0) {
			fillRoundedRect(gui, trackX, trackY, fillW.coerceAtLeast(4), trackH, 2, accentColor)
		}

		val thumbSize = if (rowHovered) 9 else 8
		val thumbCx = trackX + (trackW * clamped).roundToInt()
		val thumbX = (thumbCx - thumbSize / 2).coerceIn(trackX - 1, trackX + trackW - thumbSize + 1)
		val thumbY = trackY + trackH / 2 - thumbSize / 2
		fillRoundedRect(gui, thumbX - 1, thumbY - 1, thumbSize + 2, thumbSize + 2, (thumbSize + 2) / 2, accentColor)
		fillRoundedRect(gui, thumbX, thumbY, thumbSize, thumbSize, thumbSize / 2, 0xFFFFFFFF.toInt())

		return SliderHitbox(rowRect, trackRect, minusRect, plusRect)
	}

	private fun drawStepMicroButton(
		gui: GuiGraphicsExtractor,
		x: Int,
		y: Int,
		size: Int,
		isPlus: Boolean,
		hovered: Boolean,
	) {
		val bg = if (hovered) CARD_WARM_BG else 0xFFF2F4F8.toInt()
		val border = if (hovered) ACCENT_ORANGE else BORDER_LIGHT
		val glyph = if (hovered) ACCENT_ORANGE else TEXT_DARK
		fillRoundedRect(gui, x, y, size, size, 3, bg)
		fillRoundedOutline(gui, x, y, size, size, 3, border)
		val mid = size / 2
		gui.fill(x + 3, y + mid, x + size - 3, y + mid + 1, glyph)
		if (isPlus) {
			gui.fill(x + mid, y + 3, x + mid + 1, y + size - 3, glyph)
		}
	}

	fun drawHeader(gui: GuiGraphicsExtractor, font: Font, centerX: Int, topY: Int, spacedTitle: String) {
		val titleW = font.width(spacedTitle)
		val dotSize = 5
		val totalW = dotSize + 7 + titleW
		val startX = centerX - totalW / 2
		fillRoundedRect(gui, startX, topY + 2, dotSize, dotSize, 2, 0xFFFFFFFF.toInt())
		gui.text(font, spacedTitle, startX + dotSize + 7, topY, 0xFFFFFFFF.toInt(), true)

		val lineY = topY + 13
		val halfLine = 175
		gui.fill(centerX - halfLine, lineY, centerX + halfLine, lineY + 1, 0x36FFFFFF)
		gui.fill(centerX - 95, lineY, centerX + 95, lineY + 1, 0x64FFFFFF)
	}

	fun drawFooterPill(gui: GuiGraphicsExtractor, font: Font, centerX: Int, y: Int, text: String) {
		val textW = font.width(text)
		val pillW = textW + 22
		val pillH = 18
		val pillX = centerX - pillW / 2
		fillRoundedRect(gui, pillX, y, pillW, pillH, 9, FOOTER_BG)
		fillRoundedOutline(gui, pillX, y, pillW, pillH, 9, FOOTER_BORDER)
		gui.text(font, text, centerX - textW / 2, y + 5, 0xFFE8ECF4.toInt(), false)
	}

	fun drawGearBadge(gui: GuiGraphicsExtractor, x: Int, y: Int) {
		fillRoundedRect(gui, x, y, 10, 10, 3, MEDALLION_BG)
		// Minimal crisp gear cross + center pin inside 10x10 badge.
		gui.fill(x + 4, y + 2, x + 6, y + 8, TEXT_DARK)
		gui.fill(x + 2, y + 4, x + 8, y + 6, TEXT_DARK)
		gui.fill(x + 4, y + 4, x + 6, y + 6, MEDALLION_BG)
	}

	fun drawCenteredText(gui: GuiGraphicsExtractor, font: Font, text: String, cx: Int, y: Int, color: Int, shadow: Boolean = false) {
		gui.text(font, text, cx - font.width(text) / 2, y, color, shadow)
	}

	fun ellipsize(font: Font, text: String, maxWidth: Int): String {
		if (font.width(text) <= maxWidth) return text
		val ellipsis = "..."
		val target = (maxWidth - font.width(ellipsis)).coerceAtLeast(0)
		var end = text.length
		while (end > 0 && font.width(text.substring(0, end)) > target) {
			end--
		}
		return text.substring(0, end) + ellipsis
	}

	fun playClickSound() {
		Minecraft.getInstance().soundManager.play(
			SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0f)
		)
	}

	private fun cornerInset(row: Int, height: Int, radius: Int): Int {
		val distFromEdge = when {
			row < radius -> radius - row - 0.5
			row >= height - radius -> radius - (height - 1 - row) - 0.5
			else -> return 0
		}
		val dx = radius - sqrt((radius * radius - distFromEdge * distFromEdge).coerceAtLeast(0.0))
		return ceil(dx - 0.15).toInt().coerceAtLeast(0)
	}
}

class TacticalRemoteScreen(private val offHand: Boolean) :
	Screen(Component.translatable("item.realistic_tnt.tactical_remote")) {

	private enum class SliderKind {
		POWER,
		BURST_HEIGHT,
		DROP_SPEED,
		DROP_ALTITUDE,
		STRIKE_RANGE,
		COOLDOWN,
	}

	private enum class ConfigPreset(val label: String) {
		STANDARD("Standard"),
		IMPACT("Impact"),
		OVERKILL("Overkill"),
	}

	private data class RemoteSource(
		val stack: ItemStack,
		val inHand: Boolean,
	)

	private data class OrdnanceHitbox(
		val entry: OrdnanceEntry,
		val headerRect: UiRect,
		val keybindRect: UiRect,
		val launchRect: UiRect?,
	)

	private var initializedState: Boolean = false
	private var state: TacticalRemoteState = TacticalRemoteState()
	private var configViewOpen: Boolean = false
	private var listeningKeybind: Boolean = false
	private var expandedOrdnanceId: String? = OrdnanceRegistry.MOAB.id
	private var activeSlider: SliderKind? = null

	private var configPillRect = UiRect(0, 0, 0, 0)
	private var airburstToggleRect = UiRect(0, 0, 0, 0)
	private var parachuteToggleRect = UiRect(0, 0, 0, 0)
	private var sirenToggleRect = UiRect(0, 0, 0, 0)
	private var keybindButtonRect: UiRect? = null
	private var resetDefaultsRect: UiRect? = null
	private val presetHitboxes = ArrayList<Pair<ConfigPreset, UiRect>>()
	private val ordnanceHitboxes = ArrayList<OrdnanceHitbox>()
	private val sliderHitboxes = LinkedHashMap<SliderKind, SliderHitbox>()

	override fun isPauseScreen(): Boolean = false

	override fun shouldCloseOnEsc(): Boolean = !listeningKeybind

	override fun init() {
		super.init()
		if (!initializedState) {
			state = resolveRemoteStack()?.let { TacticalRemoteItem.readState(it) } ?: TacticalRemoteState()
			expandedOrdnanceId = state.selectedId
			initializedState = true
		}
	}

	override fun extractBackground(gui: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, delta: Float) {
		gui.fill(0, 0, width, height, 0x28000000)
	}

	override fun extractRenderState(gui: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, delta: Float) {
		super.extractRenderState(gui, mouseX, mouseY, delta)

		val leftW = 148
		val gap = 18
		val rightW = 216
		val totalW = leftW + gap + rightW
		val originX = (width - totalW) / 2
		val centerX = width / 2

		// Left column height stays constant (181px) so total screen height stays <= 232px at 427x240.
		val leftColumnH = LEFT_COLUMN_H
		val rightColumnH = if (configViewOpen) CONFIG_PANEL_H else computeOrdnanceColumnHeight()
		val bodyH = maxOf(leftColumnH, rightColumnH)
		val totalH = HEADER_H + bodyH + FOOTER_GAP + FOOTER_H
		val originY = ((height - totalH) / 2).coerceAtLeast(4)

		TacticalUiDraw.drawHeader(gui, font, centerX, originY, "R E A L I S T I C   T N T")

		val contentY = originY + HEADER_H
		renderLeftColumn(gui, originX, contentY, leftW, mouseX, mouseY)
		renderRightColumn(gui, originX + leftW + gap, contentY, rightW, mouseX, mouseY)

		val footerY = contentY + bodyH + FOOTER_GAP
		TacticalUiDraw.drawFooterPill(
			gui,
			font,
			centerX,
			footerY,
			"Realistic TNT 0.1.4 · GBU-43/B MOAB Tactical Control",
		)
	}

	private fun computeOrdnanceColumnHeight(): Int {
		var h = 0
		for ((index, entry) in OrdnanceRegistry.ALL.withIndex()) {
			if (index > 0) h += 6
			h += 34
			if (expandedOrdnanceId == entry.id) {
				h += 4 + ORDNANCE_ACCORDION_H
			}
		}
		return h
	}

	private fun renderLeftColumn(
		gui: GuiGraphicsExtractor,
		x: Int,
		startY: Int,
		w: Int,
		mouseX: Int,
		mouseY: Int,
	) {
		var y = startY
		val mx = mouseX.toDouble()
		val my = mouseY.toDouble()

		// Top configuration pill bar (fixed height regardless of configViewOpen)
		configPillRect = UiRect(x, y, w, 18)
		val configHovered = configPillRect.contains(mx, my)
		val configBg = when {
			configViewOpen && configHovered -> 0xFFFFEBDC.toInt()
			configViewOpen -> TacticalUiDraw.CARD_WARM_BG
			configHovered -> TacticalUiDraw.CARD_HOVER_BG
			else -> TacticalUiDraw.CARD_BG
		}
		TacticalUiDraw.drawShadowCard(gui, x, y, w, 18, 6, configBg)
		if (configViewOpen) {
			TacticalUiDraw.drawLeftAccentStripe(gui, x, y, 18, 6, TacticalUiDraw.ACCENT_ORANGE)
		}
		TacticalUiDraw.drawGearBadge(gui, x + 7, y + 4)
		gui.text(font, "Configuration", x + 21, y + 5, TacticalUiDraw.TEXT_DARK, false)
		val chevron = if (configViewOpen) "< Back" else ">"
		val chevronColor = if (configViewOpen) TacticalUiDraw.ACCENT_ORANGE else TacticalUiDraw.TEXT_SUBTLE
		gui.text(font, chevron, x + w - font.width(chevron) - 7, y + 5, chevronColor, false)
		y += 23

		// Hero white card with 2px orange top accent
		val heroH = 90
		TacticalUiDraw.drawShadowCard(gui, x, y, w, heroH, 6)
		TacticalUiDraw.drawTopAccentStripe(gui, x, y, w, 6, TacticalUiDraw.ACCENT_ORANGE)
		TacticalUiDraw.drawCenteredText(gui, font, "TACTICAL REMOTE", x + w / 2, y + 7, TacticalUiDraw.TEXT_DARK)

		val medSize = 26
		val medX = x + (w - medSize) / 2
		val medY = y + 18
		TacticalUiDraw.fillRoundedRect(gui, medX, medY, medSize, medSize, 6, TacticalUiDraw.MEDALLION_BG)
		gui.item(ItemStack(ModContent.TACTICAL_REMOTE), medX + (medSize - 16) / 2, medY + (medSize - 16) / 2)

		TacticalUiDraw.drawCenteredText(gui, font, "Heavy ordnance remote", x + w / 2, y + 48, TacticalUiDraw.TEXT_SUBTLE)
		TacticalUiDraw.drawCenteredText(gui, font, "Right-click to strike", x + w / 2, y + 58, TacticalUiDraw.TEXT_SUBTLE)

		val source = resolveRemoteSource()
		val inHand = source?.inHand == true
		val statusLabel = when {
			source == null -> "Missing"
			inHand -> "Ready"
			else -> "Carried"
		}
		val statusBg = when {
			source == null -> TacticalUiDraw.PILL_RED_BG
			inHand -> TacticalUiDraw.PILL_GREEN_BG
			else -> TacticalUiDraw.PILL_BLUE_BG
		}
		val statusFg = when {
			source == null -> TacticalUiDraw.PILL_RED_TEXT
			inHand -> TacticalUiDraw.PILL_GREEN_TEXT
			else -> TacticalUiDraw.PILL_BLUE_TEXT
		}
		val pillW = (font.width(statusLabel) + 14).coerceAtLeast(40)
		val pillH = 13
		val pillX = x + 10
		val pillY = y + heroH - pillH - 6
		TacticalUiDraw.fillRoundedRect(gui, pillX, pillY, pillW, pillH, 6, statusBg)
		TacticalUiDraw.drawCenteredText(gui, font, statusLabel, pillX + pillW / 2, pillY + 3, statusFg)

		val countLabel = "${OrdnanceRegistry.ALL.size} ordnance"
		gui.text(
			font,
			countLabel,
			x + w - font.width(countLabel) - 10,
			pillY + 3,
			TacticalUiDraw.TEXT_SUBTLE,
			false,
		)
		y += heroH + 6

		// Connected white toggle bars with crisp white tree connectors
		val rowH = 18
		val rowGap = 4

		// 1. Airburst
		airburstToggleRect = UiRect(x, y, w, rowH)
		renderToggleRow(gui, x, y, w, rowH, "Airburst", state.airburst, airburstToggleRect.contains(mx, my))
		val branchX = x + 6
		val childY1 = y + rowH + rowGap
		val childY2 = childY1 + rowH + rowGap

		// Vertical + horizontal tree connectors from Airburst down to both child toggles
		gui.fill(branchX, y + rowH, branchX + 1, childY2 + rowH / 2 + 1, 0xD8FFFFFF.toInt())
		gui.fill(branchX, childY1 + rowH / 2, x + 12, childY1 + rowH / 2 + 1, 0xD8FFFFFF.toInt())
		gui.fill(branchX, childY2 + rowH / 2, x + 12, childY2 + rowH / 2 + 1, 0xD8FFFFFF.toInt())

		// 2. Parachute Drop
		val childX = x + 12
		val childW = w - 12
		parachuteToggleRect = UiRect(childX, childY1, childW, rowH)
		renderToggleRow(
			gui,
			childX,
			childY1,
			childW,
			rowH,
			"Parachute Drop",
			state.parachute,
			parachuteToggleRect.contains(mx, my),
		)

		// 3. Warning Siren
		sirenToggleRect = UiRect(childX, childY2, childW, rowH)
		renderToggleRow(
			gui,
			childX,
			childY2,
			childW,
			rowH,
			"Warning Siren",
			state.siren,
			sirenToggleRect.contains(mx, my),
		)
	}

	private fun renderToggleRow(
		gui: GuiGraphicsExtractor,
		x: Int,
		y: Int,
		w: Int,
		h: Int,
		label: String,
		enabled: Boolean,
		hovered: Boolean,
	) {
		val bg = if (hovered) TacticalUiDraw.CARD_HOVER_BG else TacticalUiDraw.CARD_BG
		TacticalUiDraw.drawShadowCard(gui, x, y, w, h, 5, bg)
		gui.text(font, label, x + 9, y + 5, TacticalUiDraw.TEXT_DARK, false)
		TacticalUiDraw.drawPillSwitch(gui, x + w - 28, y + (h - 11) / 2, 21, 11, enabled, hovered)
	}

	private fun renderRightColumn(
		gui: GuiGraphicsExtractor,
		x: Int,
		startY: Int,
		w: Int,
		mouseX: Int,
		mouseY: Int,
	) {
		ordnanceHitboxes.clear()
		sliderHitboxes.clear()
		presetHitboxes.clear()
		keybindButtonRect = null
		resetDefaultsRect = null

		if (configViewOpen) {
			renderConfigurationPanel(gui, x, startY, w, mouseX, mouseY)
			return
		}

		renderOrdnancePanel(gui, x, startY, w, mouseX, mouseY)
	}

	private fun renderOrdnancePanel(
		gui: GuiGraphicsExtractor,
		x: Int,
		startY: Int,
		w: Int,
		mouseX: Int,
		mouseY: Int,
	) {
		val mx = mouseX.toDouble()
		val my = mouseY.toDouble()
		var y = startY

		for ((index, entry) in OrdnanceRegistry.ALL.withIndex()) {
			if (index > 0) y += 6

			val cardH = 34
			val isSelected = state.selectedId == entry.id
			val isExpanded = expandedOrdnanceId == entry.id
			val headerRect = UiRect(x, y, w, cardH)
			val headerHovered = headerRect.contains(mx, my)

			val cardBg = if (headerHovered) TacticalUiDraw.CARD_HOVER_BG else TacticalUiDraw.CARD_BG
			TacticalUiDraw.drawShadowCard(gui, x, y, w, cardH, 6, cardBg)
			TacticalUiDraw.drawLeftAccentStripe(
				gui,
				x,
				y,
				cardH,
				6,
				if (isSelected) TacticalUiDraw.ACCENT_ORANGE else TacticalUiDraw.BORDER_LIGHT,
			)

			val thumbX = x + 9
			val thumbY = y + 4
			gui.blit(
				RenderPipelines.GUI_TEXTURED,
				MOAB_THUMB_TEX,
				thumbX,
				thumbY,
				0.0f,
				0.0f,
				46,
				26,
				64,
				36,
				64,
				36,
			)

			val keyLabel = if (listeningKeybind) "..." else currentKeybindLabel()
			val badgeW = (font.width(keyLabel) + 8).coerceIn(14, 54)
			val badgeX = x + w - badgeW - 7
			val badgeY = y + 5
			val keybindRect = UiRect(badgeX, badgeY, badgeW, 12)
			val badgeHovered = keybindRect.contains(mx, my)
			val badgeBg = when {
				listeningKeybind || badgeHovered -> TacticalUiDraw.CARD_WARM_BG
				else -> 0xFFF7F9FC.toInt()
			}
			val badgeBorder = if (listeningKeybind || badgeHovered) TacticalUiDraw.ACCENT_ORANGE else TacticalUiDraw.BORDER_LIGHT
			val badgeTextColor = if (listeningKeybind || badgeHovered) TacticalUiDraw.ACCENT_ORANGE else TacticalUiDraw.TEXT_SUBTLE
			TacticalUiDraw.fillRoundedRect(gui, badgeX, badgeY, badgeW, 12, 3, badgeBg)
			TacticalUiDraw.fillRoundedOutline(gui, badgeX, badgeY, badgeW, 12, 3, badgeBorder)
			TacticalUiDraw.drawCenteredText(
				gui,
				font,
				TacticalUiDraw.ellipsize(font, keyLabel, badgeW - 4),
				badgeX + badgeW / 2,
				badgeY + 2,
				badgeTextColor,
			)

			val textX = thumbX + 52
			val titleMaxW = badgeX - textX - 4
			val titleStr = TacticalUiDraw.ellipsize(font, "${entry.code} · ${entry.displayName}", titleMaxW)
			gui.text(font, titleStr, textX, y + 6, TacticalUiDraw.TEXT_DARK, false)

			val subMaxW = x + w - textX - 8
			val subStr = TacticalUiDraw.ellipsize(font, entry.subtitle, subMaxW)
			gui.text(font, subStr, textX, y + 18, TacticalUiDraw.TEXT_SUBTLE, false)

			if (entry.warningBadge) {
				TacticalUiDraw.drawWarningTriangle(
					gui,
					x + w + 10,
					y + cardH / 2,
					11,
					0xFFE04848.toInt(),
					0xFFFFFFFF.toInt(),
				)
			}

			y += cardH

			var launchRect: UiRect? = null
			if (isExpanded) {
				y += 4
				val accH = ORDNANCE_ACCORDION_H
				TacticalUiDraw.drawShadowCard(gui, x, y, w, accH, 6)

				val innerX = x + 12
				val innerW = w - 24
				var sy = y + 8

				val powerFraction =
					(state.powerMult - OrdnanceSpec.MIN_POWER_MULT) /
						(OrdnanceSpec.MAX_POWER_MULT - OrdnanceSpec.MIN_POWER_MULT)
				val powerLabel = "${format1(state.powerMult)}x (${state.effectiveYield().toInt()}t)"
				sliderHitboxes[SliderKind.POWER] = TacticalUiDraw.drawSliderRow(
					gui,
					font,
					innerX,
					sy,
					innerW,
					"Power",
					powerLabel,
					powerFraction,
					activeSlider == SliderKind.POWER,
					mouseX,
					mouseY,
				)
				sy += 25

				val burstRange = (entry.maxBurstHeight - entry.minBurstHeight).coerceAtLeast(1)
				val burstFraction = (state.burstHeight - entry.minBurstHeight).toFloat() / burstRange.toFloat()
				val burstLabel = when {
					state.burstHeight <= 0 -> "0m (Impact)"
					!state.airburst -> "${state.burstHeight}m (Off)"
					else -> "${state.burstHeight}m"
				}
				sliderHitboxes[SliderKind.BURST_HEIGHT] = TacticalUiDraw.drawSliderRow(
					gui,
					font,
					innerX,
					sy,
					innerW,
					"Burst Height",
					burstLabel,
					burstFraction,
					activeSlider == SliderKind.BURST_HEIGHT,
					mouseX,
					mouseY,
				)
				sy += 25

				val speedFraction =
					(state.dropSpeed - OrdnanceSpec.MIN_DROP_SPEED) /
						(OrdnanceSpec.MAX_DROP_SPEED - OrdnanceSpec.MIN_DROP_SPEED)
				val speedLabel = "${format1(state.dropSpeed)}x"
				sliderHitboxes[SliderKind.DROP_SPEED] = TacticalUiDraw.drawSliderRow(
					gui,
					font,
					innerX,
					sy,
					innerW,
					"Drop Speed",
					speedLabel,
					speedFraction,
					activeSlider == SliderKind.DROP_SPEED,
					mouseX,
					mouseY,
				)
				sy += 29

				val btnRect = UiRect(innerX, sy, innerW, 20)
				launchRect = btnRect
				val btnHover = btnRect.contains(mx, my)
				TacticalUiDraw.fillRoundedRect(
					gui,
					btnRect.x,
					btnRect.y,
					btnRect.w,
					btnRect.h,
					5,
					if (btnHover) TacticalUiDraw.ACCENT_ORANGE_HOVER else TacticalUiDraw.ACCENT_ORANGE,
				)
				TacticalUiDraw.drawCenteredText(
					gui,
					font,
					"Launch Strike at Crosshair",
					btnRect.x + btnRect.w / 2,
					btnRect.y + 6,
					0xFFFFFFFF.toInt(),
				)

				y += accH
			}

			ordnanceHitboxes.add(OrdnanceHitbox(entry, headerRect, keybindRect, launchRect))
		}
	}

	private fun renderConfigurationPanel(
		gui: GuiGraphicsExtractor,
		x: Int,
		startY: Int,
		w: Int,
		mouseX: Int,
		mouseY: Int,
	) {
		val cardH = CONFIG_PANEL_H
		val mx = mouseX.toDouble()
		val my = mouseY.toDouble()

		TacticalUiDraw.drawShadowCard(gui, x, startY, w, cardH, 6)
		TacticalUiDraw.drawTopAccentStripe(gui, x, startY, w, 6, TacticalUiDraw.ACCENT_ORANGE)

		val innerX = x + 10
		val innerW = w - 20
		gui.text(font, "TACTICAL CONFIGURATION", innerX, startY + 7, TacticalUiDraw.TEXT_DARK, false)
		gui.fill(innerX, startY + 18, innerX + innerW, startY + 19, 0xFFE6EAF0.toInt())

		var sy = startY + 22

		// 1. Drop Altitude (32m..160m, step 8m)
		val altFrac =
			(state.dropAltitude - OrdnanceSpec.MIN_DROP_ALTITUDE).toFloat() /
				(OrdnanceSpec.MAX_DROP_ALTITUDE - OrdnanceSpec.MIN_DROP_ALTITUDE).toFloat()
		sliderHitboxes[SliderKind.DROP_ALTITUDE] = TacticalUiDraw.drawSliderRow(
			gui,
			font,
			innerX,
			sy,
			innerW,
			"Drop Altitude",
			"${state.dropAltitude}m",
			altFrac,
			activeSlider == SliderKind.DROP_ALTITUDE,
			mouseX,
			mouseY,
		)
		sy += 24

		// 2. Strike Range (64m..320m, step 16m)
		val rangeFrac =
			(state.strikeRange - OrdnanceSpec.MIN_STRIKE_RANGE).toFloat() /
				(OrdnanceSpec.MAX_STRIKE_RANGE - OrdnanceSpec.MIN_STRIKE_RANGE).toFloat()
		sliderHitboxes[SliderKind.STRIKE_RANGE] = TacticalUiDraw.drawSliderRow(
			gui,
			font,
			innerX,
			sy,
			innerW,
			"Strike Range",
			"${state.strikeRange}m",
			rangeFrac,
			activeSlider == SliderKind.STRIKE_RANGE,
			mouseX,
			mouseY,
		)
		sy += 24

		// 3. Cooldown (0.0s..10.0s, step 0.5s / 10 ticks)
		val cdFrac =
			(state.cooldownTicks - OrdnanceSpec.MIN_COOLDOWN_TICKS).toFloat() /
				(OrdnanceSpec.MAX_COOLDOWN_TICKS - OrdnanceSpec.MIN_COOLDOWN_TICKS).toFloat()
		val cdText = "${format1(state.cooldownTicks / 20.0f)}s"
		sliderHitboxes[SliderKind.COOLDOWN] = TacticalUiDraw.drawSliderRow(
			gui,
			font,
			innerX,
			sy,
			innerW,
			"Cooldown",
			cdText,
			cdFrac,
			activeSlider == SliderKind.COOLDOWN,
			mouseX,
			mouseY,
		)
		sy += 27

		// 4. Menu Keybind interactive pill button
		gui.text(font, "Menu Keybind", innerX, sy + 5, TacticalUiDraw.TEXT_DARK, false)
		val pillW = 78
		val pillH = 17
		val pillX = innerX + innerW - pillW
		val pillY = sy + 1
		val keyRect = UiRect(pillX, pillY, pillW, pillH)
		keybindButtonRect = keyRect
		val keyHovered = keyRect.contains(mx, my)
		val keyBg = when {
			listeningKeybind -> TacticalUiDraw.CARD_WARM_BG
			keyHovered -> TacticalUiDraw.CARD_HOVER_BG
			else -> 0xFFF4F6FA.toInt()
		}
		val keyBorder = if (listeningKeybind || keyHovered) TacticalUiDraw.ACCENT_ORANGE else TacticalUiDraw.BORDER_LIGHT
		val keyTextColor = if (listeningKeybind) TacticalUiDraw.ACCENT_ORANGE else TacticalUiDraw.TEXT_DARK
		val keyLabel = if (listeningKeybind) "Press key..." else currentKeybindLabel()
		TacticalUiDraw.fillRoundedRect(gui, pillX, pillY, pillW, pillH, 4, keyBg)
		TacticalUiDraw.fillRoundedOutline(gui, pillX, pillY, pillW, pillH, 4, keyBorder)
		TacticalUiDraw.drawCenteredText(
			gui,
			font,
			TacticalUiDraw.ellipsize(font, keyLabel, pillW - 10),
			pillX + pillW / 2,
			pillY + 4,
			keyTextColor,
		)
		sy += 23

		// 5. Quick Presets row: Standard, Impact, Overkill
		gui.text(font, "Quick Presets", innerX, sy, TacticalUiDraw.TEXT_SUBTLE, false)
		sy += 11

		val presets = ConfigPreset.entries
		val pillGap = 5
		val presetW = (innerW - pillGap * (presets.size - 1)) / presets.size
		val presetH = 17
		for ((i, preset) in presets.withIndex()) {
			val px = innerX + i * (presetW + pillGap)
			val rect = UiRect(px, sy, presetW, presetH)
			presetHitboxes.add(preset to rect)
			val isActivePreset = state == presetState(preset)
			val hovered = rect.contains(mx, my)
			val bg = when {
				isActivePreset -> TacticalUiDraw.CARD_WARM_BG
				hovered -> TacticalUiDraw.CARD_HOVER_BG
				else -> 0xFFF4F6FA.toInt()
			}
			val border = if (isActivePreset || hovered) TacticalUiDraw.ACCENT_ORANGE else TacticalUiDraw.BORDER_LIGHT
			val textCol = if (isActivePreset || hovered) TacticalUiDraw.ACCENT_ORANGE else TacticalUiDraw.TEXT_DARK
			TacticalUiDraw.fillRoundedRect(gui, px, sy, presetW, presetH, 4, bg)
			TacticalUiDraw.fillRoundedOutline(gui, px, sy, presetW, presetH, 4, border)
			TacticalUiDraw.drawCenteredText(gui, font, preset.label, px + presetW / 2, sy + 4, textCol)
		}
		sy += 23

		// 6. Reset Defaults button
		val resetRect = UiRect(innerX, sy, innerW, 19)
		resetDefaultsRect = resetRect
		val resetHovered = resetRect.contains(mx, my)
		val resetBg = if (resetHovered) 0xFFFFEBDC.toInt() else TacticalUiDraw.CARD_WARM_BG
		val resetBorder = if (resetHovered) TacticalUiDraw.ACCENT_ORANGE else 0xFFF3C6A5.toInt()
		TacticalUiDraw.fillRoundedRect(gui, resetRect.x, resetRect.y, resetRect.w, resetRect.h, 5, resetBg)
		TacticalUiDraw.fillRoundedOutline(gui, resetRect.x, resetRect.y, resetRect.w, resetRect.h, 5, resetBorder)
		TacticalUiDraw.drawCenteredText(
			gui,
			font,
			"Reset Defaults",
			resetRect.x + resetRect.w / 2,
			resetRect.y + 5,
			TacticalUiDraw.ACCENT_ORANGE,
		)
	}

	override fun mouseClicked(event: MouseButtonEvent, isDoubleClick: Boolean): Boolean {
		if (event.button() != 0) {
			return super.mouseClicked(event, isDoubleClick)
		}
		val mx = event.x()
		val my = event.y()

		if (keybindButtonRect?.contains(mx, my) == true) {
			TacticalUiDraw.playClickSound()
			listeningKeybind = !listeningKeybind
			return true
		}

		for (box in ordnanceHitboxes) {
			if (box.keybindRect.contains(mx, my)) {
				TacticalUiDraw.playClickSound()
				listeningKeybind = !listeningKeybind
				return true
			}
		}

		// Any other click cancels active keybind listening before handling normal UI targets.
		if (listeningKeybind) {
			listeningKeybind = false
		}

		if (configPillRect.contains(mx, my)) {
			TacticalUiDraw.playClickSound()
			configViewOpen = !configViewOpen
			activeSlider = null
			return true
		}
		if (airburstToggleRect.contains(mx, my)) {
			TacticalUiDraw.playClickSound()
			val nextAirburst = !state.airburst
			val nextBurst = if (nextAirburst && state.burstHeight == 0) {
				state.selectedEntry().defaultBurstHeight
			} else {
				state.burstHeight
			}
			applyState(state.copy(airburst = nextAirburst, burstHeight = nextBurst))
			return true
		}
		if (parachuteToggleRect.contains(mx, my)) {
			TacticalUiDraw.playClickSound()
			applyState(state.copy(parachute = !state.parachute))
			return true
		}
		if (sirenToggleRect.contains(mx, my)) {
			TacticalUiDraw.playClickSound()
			applyState(state.copy(siren = !state.siren))
			return true
		}

		for ((kind, hitbox) in sliderHitboxes) {
			if (hitbox.minusRect.contains(mx, my)) {
				TacticalUiDraw.playClickSound()
				stepSlider(kind, -1)
				return true
			}
			if (hitbox.plusRect.contains(mx, my)) {
				TacticalUiDraw.playClickSound()
				stepSlider(kind, 1)
				return true
			}
			if (hitbox.rowRect.contains(mx, my)) {
				activeSlider = kind
				updateSliderFromMouse(kind, hitbox, mx, sendPacket = true)
				return true
			}
		}

		if (configViewOpen) {
			for ((preset, rect) in presetHitboxes) {
				if (rect.contains(mx, my)) {
					TacticalUiDraw.playClickSound()
					applyState(presetState(preset))
					return true
				}
			}
			if (resetDefaultsRect?.contains(mx, my) == true) {
				TacticalUiDraw.playClickSound()
				applyState(TacticalRemoteState())
				return true
			}
		} else {
			for (box in ordnanceHitboxes) {
				if (box.headerRect.contains(mx, my)) {
					TacticalUiDraw.playClickSound()
					if (state.selectedId != box.entry.id) {
						applyState(state.copy(selectedId = box.entry.id))
						expandedOrdnanceId = box.entry.id
					} else {
						expandedOrdnanceId = if (expandedOrdnanceId == box.entry.id) null else box.entry.id
					}
					return true
				}
				if (box.launchRect?.contains(mx, my) == true) {
					TacticalUiDraw.playClickSound()
					flushSave()
					ClientPlayNetworking.send(FireTacticalStrikePayload(offHand))
					onClose()
					return true
				}
			}
		}

		return super.mouseClicked(event, isDoubleClick)
	}

	override fun mouseDragged(event: MouseButtonEvent, dragX: Double, dragY: Double): Boolean {
		val kind = activeSlider
		if (kind != null && event.button() == 0) {
			val hitbox = sliderHitboxes[kind] ?: return true
			updateSliderFromMouse(kind, hitbox, event.x(), sendPacket = false)
			return true
		}
		return super.mouseDragged(event, dragX, dragY)
	}

	override fun mouseReleased(event: MouseButtonEvent): Boolean {
		if (activeSlider != null && event.button() == 0) {
			activeSlider = null
			flushSave()
			return true
		}
		return super.mouseReleased(event)
	}

	override fun mouseScrolled(mouseX: Double, mouseY: Double, scrollX: Double, scrollY: Double): Boolean {
		if (scrollY != 0.0) {
			val delta = if (scrollY > 0.0) 1 else -1
			for ((kind, hitbox) in sliderHitboxes) {
				if (hitbox.rowRect.contains(mouseX, mouseY)) {
					stepSlider(kind, delta)
					return true
				}
			}
		}
		return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY)
	}

	override fun keyPressed(event: KeyEvent): Boolean {
		if (listeningKeybind) {
			listeningKeybind = false
			TacticalUiDraw.playClickSound()
			if (event.isEscape() || event.key() == InputConstants.KEY_ESCAPE) {
				return true
			}
			RealisticTntClient.tacticalMenuKey.setKey(InputConstants.Type.KEYBOARD.getOrCreate(event.key()))
			KeyMapping.resetMapping()
			minecraft.options.save()
			return true
		}
		if (RealisticTntClient.tacticalMenuKey.matches(event)) {
			onClose()
			return true
		}
		return super.keyPressed(event)
	}

	override fun onClose() {
		listeningKeybind = false
		flushSave()
		super.onClose()
	}

	private fun stepSlider(kind: SliderKind, delta: Int) {
		val entry = state.selectedEntry()
		val updated = when (kind) {
			SliderKind.POWER -> {
				val next = ((state.powerMult + delta * 0.1f) * 10.0f).roundToInt() / 10.0f
				state.copy(powerMult = next)
			}
			SliderKind.BURST_HEIGHT -> {
				val next = (state.burstHeight + delta).coerceIn(entry.minBurstHeight, entry.maxBurstHeight)
				state.copy(burstHeight = next, airburst = next > 0)
			}
			SliderKind.DROP_SPEED -> {
				val next = ((state.dropSpeed + delta * 0.1f) * 10.0f).roundToInt() / 10.0f
				state.copy(dropSpeed = next)
			}
			SliderKind.DROP_ALTITUDE -> {
				val next = (state.dropAltitude + delta * ALTITUDE_STEP)
					.coerceIn(OrdnanceSpec.MIN_DROP_ALTITUDE, OrdnanceSpec.MAX_DROP_ALTITUDE)
				state.copy(dropAltitude = next)
			}
			SliderKind.STRIKE_RANGE -> {
				val next = (state.strikeRange + delta * RANGE_STEP)
					.coerceIn(OrdnanceSpec.MIN_STRIKE_RANGE, OrdnanceSpec.MAX_STRIKE_RANGE)
				state.copy(strikeRange = next)
			}
			SliderKind.COOLDOWN -> {
				val next = (state.cooldownTicks + delta * COOLDOWN_STEP)
					.coerceIn(OrdnanceSpec.MIN_COOLDOWN_TICKS, OrdnanceSpec.MAX_COOLDOWN_TICKS)
				state.copy(cooldownTicks = next)
			}
		}
		applyState(updated, sendPacket = true)
	}

	private fun updateSliderFromMouse(kind: SliderKind, hitbox: SliderHitbox, mouseX: Double, sendPacket: Boolean) {
		val trackX = hitbox.trackRect.x
		val trackW = hitbox.trackRect.w.coerceAtLeast(1)
		val frac = ((mouseX - trackX) / trackW.toDouble()).toFloat().coerceIn(0.0f, 1.0f)
		val entry = state.selectedEntry()

		val updated = when (kind) {
			SliderKind.POWER -> {
				val raw = OrdnanceSpec.MIN_POWER_MULT +
					frac * (OrdnanceSpec.MAX_POWER_MULT - OrdnanceSpec.MIN_POWER_MULT)
				val stepped = (raw * 10.0f).roundToInt() / 10.0f
				state.copy(powerMult = stepped)
			}
			SliderKind.BURST_HEIGHT -> {
				val h = entry.minBurstHeight +
					(frac * (entry.maxBurstHeight - entry.minBurstHeight)).roundToInt()
				state.copy(burstHeight = h, airburst = h > 0)
			}
			SliderKind.DROP_SPEED -> {
				val raw = OrdnanceSpec.MIN_DROP_SPEED +
					frac * (OrdnanceSpec.MAX_DROP_SPEED - OrdnanceSpec.MIN_DROP_SPEED)
				val stepped = (raw * 10.0f).roundToInt() / 10.0f
				state.copy(dropSpeed = stepped)
			}
			SliderKind.DROP_ALTITUDE -> {
				val span = OrdnanceSpec.MAX_DROP_ALTITUDE - OrdnanceSpec.MIN_DROP_ALTITUDE
				val stepped = OrdnanceSpec.MIN_DROP_ALTITUDE +
					((frac * span) / ALTITUDE_STEP.toFloat()).roundToInt() * ALTITUDE_STEP
				state.copy(dropAltitude = stepped)
			}
			SliderKind.STRIKE_RANGE -> {
				val span = OrdnanceSpec.MAX_STRIKE_RANGE - OrdnanceSpec.MIN_STRIKE_RANGE
				val stepped = OrdnanceSpec.MIN_STRIKE_RANGE +
					((frac * span) / RANGE_STEP.toFloat()).roundToInt() * RANGE_STEP
				state.copy(strikeRange = stepped)
			}
			SliderKind.COOLDOWN -> {
				val span = OrdnanceSpec.MAX_COOLDOWN_TICKS - OrdnanceSpec.MIN_COOLDOWN_TICKS
				val stepped = OrdnanceSpec.MIN_COOLDOWN_TICKS +
					((frac * span) / COOLDOWN_STEP.toFloat()).roundToInt() * COOLDOWN_STEP
				state.copy(cooldownTicks = stepped)
			}
		}
		applyState(updated, sendPacket = sendPacket)
	}

	private fun presetState(preset: ConfigPreset): TacticalRemoteState = when (preset) {
		ConfigPreset.STANDARD -> TacticalRemoteState(selectedId = state.selectedId)
		ConfigPreset.IMPACT -> state.copy(
			airburst = false,
			parachute = false,
			siren = false,
			powerMult = 1.0f,
			burstHeight = 0,
			dropSpeed = 2.0f,
			dropAltitude = 64,
			strikeRange = 256,
			cooldownTicks = 10,
		)
		ConfigPreset.OVERKILL -> state.copy(
			airburst = true,
			parachute = true,
			siren = true,
			powerMult = 4.0f,
			burstHeight = 16,
			dropSpeed = 0.8f,
			dropAltitude = 144,
			strikeRange = 320,
			cooldownTicks = 60,
		)
	}.sanitized()

	private fun applyState(newState: TacticalRemoteState, sendPacket: Boolean = true) {
		state = newState.sanitized()
		resolveRemoteStack()?.let { TacticalRemoteItem.writeState(it, state) }
		if (sendPacket) {
			ClientPlayNetworking.send(SaveTacticalRemotePayload(offHand, state))
		}
	}

	private fun flushSave() {
		applyState(state, sendPacket = true)
	}

	private fun resolveRemoteSource(): RemoteSource? {
		val player = minecraft.player ?: return null
		val primary = if (offHand) player.offhandItem else player.mainHandItem
		if (primary.item is TacticalRemoteItem) return RemoteSource(primary, inHand = true)
		val secondary = if (offHand) player.mainHandItem else player.offhandItem
		if (secondary.item is TacticalRemoteItem) return RemoteSource(secondary, inHand = true)
		val inv = player.inventory
		for (slot in 0 until inv.containerSize) {
			val stack = inv.getItem(slot)
			if (!stack.isEmpty && stack.item is TacticalRemoteItem) {
				return RemoteSource(stack, inHand = false)
			}
		}
		return null
	}

	private fun resolveRemoteStack(): ItemStack? = resolveRemoteSource()?.stack

	private fun currentKeybindLabel(): String =
		RealisticTntClient.tacticalMenuKey.translatedKeyMessage.string

	private fun format1(value: Float): String = String.format(Locale.ROOT, "%.1f", value)

	companion object {
		private const val HEADER_H = 22
		private const val LEFT_COLUMN_H = 181
		private const val CONFIG_PANEL_H = 181
		private const val ORDNANCE_ACCORDION_H = 115
		private const val FOOTER_GAP = 8
		private const val FOOTER_H = 18

		private const val ALTITUDE_STEP = 8
		private const val RANGE_STEP = 16
		private const val COOLDOWN_STEP = 10

		private val MOAB_THUMB_TEX: Identifier =
			Identifier.fromNamespaceAndPath(RealisticTnt.MOD_ID, "textures/gui/moab_thumb.png")
	}
}
