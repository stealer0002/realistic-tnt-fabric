package dev.realistictnt.port.client

import net.minecraft.client.gui.Font
import net.minecraft.client.gui.GuiGraphics

/**
 * Shared UI palette for HUD pills, holographic panels, and the Geiger readout.
 */
object UiPalette {
	val HUD_BG = 0xC8060D16.toInt()
	val PANEL_BG = 0xD0060D16.toInt()
	val EDGE = 0xFF2D4A5C.toInt()
	val TEXT = 0xFFE4F6FF.toInt()
	val DIM = 0xFF8FA5B6.toInt()
	val CYAN = 0xFF38E0FF.toInt()
	val AMBER = 0xFFFFB13B.toInt()

	val SAFE = 0xFF57F59A.toInt()
	val CAUTION = 0xFFFFB13B.toInt()
	val LETHAL = 0xFFFF6565.toInt()
	val NO_SIGNAL = 0xFFD070FF.toInt()

	val RADIATION = intArrayOf(
		SAFE,
		0xFFB8F040.toInt(),
		0xFFFFE040.toInt(),
		CAUTION,
		LETHAL,
		NO_SIGNAL,
	)

	fun radiation(band: Int): Int = RADIATION[band.coerceIn(0, RADIATION.size - 1)]

	fun withAlpha(color: Int, alpha: Int): Int = (alpha.coerceIn(0, 255) shl 24) or (color and 0xFFFFFF)
}

object HudPill {
	private const val PAD_X = 7
	private const val PAD_Y = 5
	private const val STRIPE = 3
	private const val LINE_GAP = 3
	private const val METER_H = 3

	class Line(val text: String, val color: Int)

	fun width(font: Font, lines: List<Line>): Int =
		(lines.maxOfOrNull { font.width(it.text) } ?: 0) + PAD_X * 2 + STRIPE + 1

	fun height(font: Font, lines: List<Line>, meter: Float?): Int =
		lines.size * font.lineHeight + (lines.size - 1).coerceAtLeast(0) * LINE_GAP + PAD_Y * 2 +
			(if (meter != null) METER_H + LINE_GAP + 1 else 0)

	fun draw(gui: GuiGraphics, font: Font, x: Int, y: Int, accent: Int, lines: List<Line>, meter: Float? = null) {
		val w = width(font, lines)
		val h = height(font, lines, meter)
		gui.fill(x, y, x + w, y + h, UiPalette.HUD_BG)
		gui.fill(x, y, x + w, y + 1, UiPalette.EDGE)
		gui.fill(x, y + h - 1, x + w, y + h, UiPalette.EDGE)
		gui.fill(x + w - 1, y, x + w, y + h, UiPalette.EDGE)
		gui.fill(x, y, x + STRIPE, y + h, accent)
		val tx = x + STRIPE + PAD_X
		var ty = y + PAD_Y
		for (line in lines) {
			gui.drawString(font, line.text, tx, ty, line.color, true)
			ty += font.lineHeight + LINE_GAP
		}
		if (meter != null) {
			val mw = w - STRIPE - PAD_X * 2
			val my = ty
			gui.fill(tx, my, tx + mw, my + METER_H, UiPalette.withAlpha(UiPalette.EDGE, 0xFF))
			val fill = (mw * meter.coerceIn(0f, 1f)).toInt()
			if (fill > 0) gui.fill(tx, my, tx + fill, my + METER_H, accent)
		}
	}
}
