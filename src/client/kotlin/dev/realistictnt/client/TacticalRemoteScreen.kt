package dev.realistictnt.client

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

/**
 * Shared layered-fill UI drawing primitives compatible with MC 26.3 [GuiGraphicsExtractor].
 */
internal object TacticalUiDraw {
	const val CARD_BG: Int = 0xF2FFFFFF.toInt()
	const val CARD_SHADOW: Int = 0x32000000
	const val ACCENT_ORANGE: Int = 0xFFEA7A30.toInt()
	const val ACCENT_ORANGE_HOVER: Int = 0xFFF38C45.toInt()
	const val TEXT_DARK: Int = 0xFF22262E.toInt()
	const val TEXT_SUBTLE: Int = 0xFF7B8290.toInt()
	const val MEDALLION_BG: Int = 0xFFEBEEF3.toInt()
	const val PILL_GREEN_BG: Int = 0xFFE6F6EC.toInt()
	const val PILL_GREEN_TEXT: Int = 0xFF23864D.toInt()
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

	fun drawShadowCard(gui: GuiGraphicsExtractor, x: Int, y: Int, w: Int, h: Int, radius: Int = 6) {
		fillRoundedRect(gui, x + 1, y + 2, w, h, radius, CARD_SHADOW)
		fillRoundedRect(gui, x, y, w, h, radius, CARD_BG)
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

	fun drawPillSwitch(gui: GuiGraphicsExtractor, x: Int, y: Int, w: Int, h: Int, enabled: Boolean) {
		val trackColor = if (enabled) ACCENT_ORANGE else SWITCH_OFF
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
		hovered: Boolean,
	): UiRect {
		gui.text(font, label, x, y, TEXT_DARK, false)
		val valW = font.width(valueText)
		gui.text(font, valueText, x + w - valW, y, ACCENT_ORANGE, false)

		val trackY = y + 12
		val trackH = 4
		val clamped = fraction.coerceIn(0.0f, 1.0f)
		fillRoundedRect(gui, x, trackY, w, trackH, 2, TRACK_BG)
		val fillW = (w * clamped).roundToInt().coerceIn(0, w)
		if (fillW > 0) {
			fillRoundedRect(gui, x, trackY, fillW.coerceAtLeast(4), trackH, 2, ACCENT_ORANGE)
		}

		val thumbSize = if (hovered) 9 else 8
		val thumbCx = x + (w * clamped).roundToInt()
		val thumbX = (thumbCx - thumbSize / 2).coerceIn(x - 1, x + w - thumbSize + 1)
		val thumbY = trackY + trackH / 2 - thumbSize / 2
		fillRoundedRect(gui, thumbX - 1, thumbY - 1, thumbSize + 2, thumbSize + 2, (thumbSize + 2) / 2, ACCENT_ORANGE)
		fillRoundedRect(gui, thumbX, thumbY, thumbSize, thumbSize, thumbSize / 2, 0xFFFFFFFF.toInt())

		return UiRect(x - 4, trackY - 5, w + 8, trackH + 10)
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
	}

	private data class OrdnanceHitbox(
		val entry: OrdnanceEntry,
		val headerRect: UiRect,
		val powerRect: UiRect?,
		val burstRect: UiRect?,
		val speedRect: UiRect?,
		val launchRect: UiRect?,
	)

	private var initializedState: Boolean = false
	private var state: TacticalRemoteState = TacticalRemoteState()
	private var configExpanded: Boolean = false
	private var expandedOrdnanceId: String? = OrdnanceRegistry.MOAB.id
	private var activeSlider: SliderKind? = null

	private var configPillRect = UiRect(0, 0, 0, 0)
	private var resetDefaultsRect: UiRect? = null
	private var airburstToggleRect = UiRect(0, 0, 0, 0)
	private var parachuteToggleRect = UiRect(0, 0, 0, 0)
	private var sirenToggleRect = UiRect(0, 0, 0, 0)
	private val ordnanceHitboxes = ArrayList<OrdnanceHitbox>()

	override fun isPauseScreen(): Boolean = false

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

		val configExtraH = if (configExpanded) 24 else 0
		val leftColumnH = 18 + configExtraH + 6 + 104 + 8 + (20 * 3) + (4 * 2)
		val rightColumnH = computeRightColumnHeight()
		val bodyH = maxOf(leftColumnH, rightColumnH)
		val totalH = 26 + bodyH + 12 + 18
		val originY = ((height - totalH) / 2).coerceAtLeast(8)

		TacticalUiDraw.drawHeader(gui, font, centerX, originY, "R E A L I S T I C   T N T")

		val contentY = originY + 26
		renderLeftColumn(gui, originX, contentY, leftW, mouseX, mouseY)
		renderRightColumn(gui, originX + leftW + gap, contentY, rightW, mouseX, mouseY)

		val footerY = contentY + bodyH + 12
		TacticalUiDraw.drawFooterPill(
			gui,
			font,
			centerX,
			footerY,
			"Realistic TNT 0.1.4 · GBU-43/B MOAB Tactical Control",
		)
	}

	private fun computeRightColumnHeight(): Int {
		var h = 0
		for ((index, entry) in OrdnanceRegistry.ALL.withIndex()) {
			if (index > 0) h += 6
			h += 34
			if (expandedOrdnanceId == entry.id) {
				h += 4 + 120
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

		// Top configuration pill bar
		configPillRect = UiRect(x, y, w, 18)
		TacticalUiDraw.drawShadowCard(gui, x, y, w, 18, 6)
		TacticalUiDraw.drawGearBadge(gui, x + 6, y + 4)
		gui.text(font, "Configuration", x + 21, y + 5, TacticalUiDraw.TEXT_DARK, false)
		val chevron = if (configExpanded) "v" else ">"
		gui.text(font, chevron, x + w - 12, y + 5, TacticalUiDraw.TEXT_SUBTLE, false)
		y += 22

		if (configExpanded) {
			val resetRect = UiRect(x, y, w, 18)
			resetDefaultsRect = resetRect
			val resetHovered = resetRect.contains(mouseX.toDouble(), mouseY.toDouble())
			TacticalUiDraw.fillRoundedRect(
				gui,
				x + 1,
				y + 2,
				w,
				18,
				6,
				TacticalUiDraw.CARD_SHADOW,
			)
			TacticalUiDraw.fillRoundedRect(
				gui,
				x,
				y,
				w,
				18,
				6,
				if (resetHovered) 0xFFFFF4EC.toInt() else TacticalUiDraw.CARD_BG,
			)
			TacticalUiDraw.drawCenteredText(
				gui,
				font,
				"Reset Defaults",
				x + w / 2,
				y + 5,
				TacticalUiDraw.ACCENT_ORANGE,
			)
			y += 24
		} else {
			resetDefaultsRect = null
			y += 2
		}

		// Hero white card with 2px orange top accent
		val heroH = 104
		TacticalUiDraw.drawShadowCard(gui, x, y, w, heroH, 6)
		TacticalUiDraw.drawTopAccentStripe(gui, x, y, w, 6, TacticalUiDraw.ACCENT_ORANGE)
		TacticalUiDraw.drawCenteredText(gui, font, "TACTICAL REMOTE", x + w / 2, y + 9, TacticalUiDraw.TEXT_DARK)

		val medSize = 28
		val medX = x + (w - medSize) / 2
		val medY = y + 23
		TacticalUiDraw.fillRoundedRect(gui, medX, medY, medSize, medSize, 7, TacticalUiDraw.MEDALLION_BG)
		gui.item(ItemStack(ModContent.TACTICAL_REMOTE), medX + (medSize - 16) / 2, medY + (medSize - 16) / 2)

		TacticalUiDraw.drawCenteredText(gui, font, "Heavy ordnance remote", x + w / 2, y + 56, TacticalUiDraw.TEXT_SUBTLE)
		TacticalUiDraw.drawCenteredText(gui, font, "Right-click to strike", x + w / 2, y + 66, TacticalUiDraw.TEXT_SUBTLE)

		val pillW = 40
		val pillH = 13
		val pillX = x + 10
		val pillY = y + heroH - pillH - 8
		TacticalUiDraw.fillRoundedRect(gui, pillX, pillY, pillW, pillH, 6, TacticalUiDraw.PILL_GREEN_BG)
		TacticalUiDraw.drawCenteredText(gui, font, "Ready", pillX + pillW / 2, pillY + 3, TacticalUiDraw.PILL_GREEN_TEXT)

		val countLabel = "${OrdnanceRegistry.ALL.size} ordnance"
		gui.text(
			font,
			countLabel,
			x + w - font.width(countLabel) - 10,
			pillY + 3,
			TacticalUiDraw.TEXT_SUBTLE,
			false,
		)
		y += heroH + 8

		// Connected white toggle bars with crisp white tree connectors
		val rowH = 20
		val rowGap = 4

		// 1. Airburst
		airburstToggleRect = UiRect(x, y, w, rowH)
		renderToggleRow(gui, x, y, w, rowH, "Airburst", state.airburst)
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
		renderToggleRow(gui, childX, childY1, childW, rowH, "Parachute Drop", state.parachute)

		// 3. Warning Siren
		sirenToggleRect = UiRect(childX, childY2, childW, rowH)
		renderToggleRow(gui, childX, childY2, childW, rowH, "Warning Siren", state.siren)
	}

	private fun renderToggleRow(
		gui: GuiGraphicsExtractor,
		x: Int,
		y: Int,
		w: Int,
		h: Int,
		label: String,
		enabled: Boolean,
	) {
		TacticalUiDraw.drawShadowCard(gui, x, y, w, h, 5)
		gui.text(font, label, x + 9, y + 6, TacticalUiDraw.TEXT_DARK, false)
		TacticalUiDraw.drawPillSwitch(gui, x + w - 28, y + (h - 11) / 2, 21, 11, enabled)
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
		var y = startY
		for ((index, entry) in OrdnanceRegistry.ALL.withIndex()) {
			if (index > 0) y += 6

			val cardH = 34
			val isSelected = state.selectedId == entry.id
			val isExpanded = expandedOrdnanceId == entry.id
			val headerRect = UiRect(x, y, w, cardH)

			TacticalUiDraw.drawShadowCard(gui, x, y, w, cardH, 6)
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

			val textX = thumbX + 52
			val badgeW = 14
			val badgeX = x + w - badgeW - 7
			val badgeY = y + 5
			TacticalUiDraw.fillRoundedRect(gui, badgeX, badgeY, badgeW, 12, 3, 0xFFF7F9FC.toInt())
			TacticalUiDraw.fillRoundedOutline(gui, badgeX, badgeY, badgeW, 12, 3, TacticalUiDraw.BORDER_LIGHT)
			TacticalUiDraw.drawCenteredText(
				gui,
				font,
				entry.defaultKeyLabel,
				badgeX + badgeW / 2,
				badgeY + 2,
				TacticalUiDraw.TEXT_SUBTLE,
			)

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

			var powerRect: UiRect? = null
			var burstRect: UiRect? = null
			var speedRect: UiRect? = null
			var launchRect: UiRect? = null

			if (isExpanded) {
				y += 4
				val accH = 120
				TacticalUiDraw.drawShadowCard(gui, x, y, w, accH, 6)

				val innerX = x + 12
				val innerW = w - 24
				var sy = y + 10

				val powerFraction =
					(state.powerMult - OrdnanceSpec.MIN_POWER_MULT) /
						(OrdnanceSpec.MAX_POWER_MULT - OrdnanceSpec.MIN_POWER_MULT)
				val powerLabel = "${format1(state.powerMult)}x (${state.effectiveYield().toInt()}t)"
				powerRect = TacticalUiDraw.drawSliderRow(
					gui,
					font,
					innerX,
					sy,
					innerW,
					"Power",
					powerLabel,
					powerFraction,
					activeSlider == SliderKind.POWER,
				)
				sy += 28

				val burstRange = (entry.maxBurstHeight - entry.minBurstHeight).coerceAtLeast(1)
				val burstFraction = (state.burstHeight - entry.minBurstHeight).toFloat() / burstRange.toFloat()
				val burstLabel = if (state.airburst && state.burstHeight > 0) "${state.burstHeight}m" else "Impact"
				burstRect = TacticalUiDraw.drawSliderRow(
					gui,
					font,
					innerX,
					sy,
					innerW,
					"Burst Height",
					burstLabel,
					burstFraction,
					activeSlider == SliderKind.BURST_HEIGHT,
				)
				sy += 28

				val speedFraction =
					(state.dropSpeed - OrdnanceSpec.MIN_DROP_SPEED) /
						(OrdnanceSpec.MAX_DROP_SPEED - OrdnanceSpec.MIN_DROP_SPEED)
				val speedLabel = "${format1(state.dropSpeed)}x"
				speedRect = TacticalUiDraw.drawSliderRow(
					gui,
					font,
					innerX,
					sy,
					innerW,
					"Drop Speed",
					speedLabel,
					speedFraction,
					activeSlider == SliderKind.DROP_SPEED,
				)
				sy += 27

				val btnRect = UiRect(innerX, sy, innerW, 20)
				launchRect = btnRect
				val btnHover = btnRect.contains(mouseX.toDouble(), mouseY.toDouble())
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

			ordnanceHitboxes.add(
				OrdnanceHitbox(entry, headerRect, powerRect, burstRect, speedRect, launchRect)
			)
		}
	}

	override fun mouseClicked(event: MouseButtonEvent, isDoubleClick: Boolean): Boolean {
		if (event.button() != 0) {
			return super.mouseClicked(event, isDoubleClick)
		}
		val mx = event.x()
		val my = event.y()

		if (configPillRect.contains(mx, my)) {
			TacticalUiDraw.playClickSound()
			configExpanded = !configExpanded
			return true
		}
		if (resetDefaultsRect?.contains(mx, my) == true) {
			TacticalUiDraw.playClickSound()
			applyState(TacticalRemoteState())
			return true
		}
		if (airburstToggleRect.contains(mx, my)) {
			TacticalUiDraw.playClickSound()
			applyState(state.copy(airburst = !state.airburst))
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
			if (box.powerRect?.contains(mx, my) == true) {
				activeSlider = SliderKind.POWER
				updateSliderFromMouse(SliderKind.POWER, box.powerRect, mx, sendPacket = true)
				return true
			}
			if (box.burstRect?.contains(mx, my) == true) {
				activeSlider = SliderKind.BURST_HEIGHT
				updateSliderFromMouse(SliderKind.BURST_HEIGHT, box.burstRect, mx, sendPacket = true)
				return true
			}
			if (box.speedRect?.contains(mx, my) == true) {
				activeSlider = SliderKind.DROP_SPEED
				updateSliderFromMouse(SliderKind.DROP_SPEED, box.speedRect, mx, sendPacket = true)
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

		return super.mouseClicked(event, isDoubleClick)
	}

	override fun mouseDragged(event: MouseButtonEvent, dragX: Double, dragY: Double): Boolean {
		val kind = activeSlider
		if (kind != null && event.button() == 0) {
			val box = ordnanceHitboxes.firstOrNull { it.entry.id == expandedOrdnanceId } ?: return true
			val rect = when (kind) {
				SliderKind.POWER -> box.powerRect
				SliderKind.BURST_HEIGHT -> box.burstRect
				SliderKind.DROP_SPEED -> box.speedRect
			}
			if (rect != null) {
				updateSliderFromMouse(kind, rect, event.x(), sendPacket = false)
			}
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

	override fun keyPressed(event: KeyEvent): Boolean {
		if (RealisticTntClient.tacticalMenuKey.matches(event)) {
			onClose()
			return true
		}
		return super.keyPressed(event)
	}

	override fun onClose() {
		flushSave()
		super.onClose()
	}

	private fun updateSliderFromMouse(kind: SliderKind, hitbox: UiRect, mouseX: Double, sendPacket: Boolean) {
		val trackX = hitbox.x + 4
		val trackW = (hitbox.w - 8).coerceAtLeast(1)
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
				state.copy(burstHeight = h)
			}
			SliderKind.DROP_SPEED -> {
				val raw = OrdnanceSpec.MIN_DROP_SPEED +
					frac * (OrdnanceSpec.MAX_DROP_SPEED - OrdnanceSpec.MIN_DROP_SPEED)
				val stepped = (raw * 10.0f).roundToInt() / 10.0f
				state.copy(dropSpeed = stepped)
			}
		}
		applyState(updated, sendPacket = sendPacket)
	}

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

	private fun resolveRemoteStack(): ItemStack? {
		val player = minecraft?.player ?: return null
		val primary = if (offHand) player.offhandItem else player.mainHandItem
		if (primary.item is TacticalRemoteItem) return primary
		val secondary = if (offHand) player.mainHandItem else player.offhandItem
		if (secondary.item is TacticalRemoteItem) return secondary
		return null
	}

	private fun format1(value: Float): String = String.format(Locale.ROOT, "%.1f", value)

	companion object {
		private val MOAB_THUMB_TEX: Identifier =
			Identifier.fromNamespaceAndPath(RealisticTnt.MOD_ID, "textures/gui/moab_thumb.png")
	}
}
