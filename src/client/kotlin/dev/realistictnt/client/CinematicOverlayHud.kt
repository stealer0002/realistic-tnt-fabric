package dev.realistictnt.client

import dev.realistictnt.RealisticTnt
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElement
import net.minecraft.client.DeltaTracker
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.network.chat.Component
import net.minecraft.resources.Identifier
import kotlin.math.max

/**
 * Cinema overlay drawn during active cinematic strike shots: 11.5% top/bottom letterbox black bars,
 * brief cut fade / detonation flash transitions inside the frame, and a skip hint in the bottom bar.
 */
object CinematicOverlayHud : HudElement {
	val ID: Identifier = Identifier.fromNamespaceAndPath(RealisticTnt.MOD_ID, "cinematic_overlay")

	override fun extractRenderState(gui: GuiGraphicsExtractor, deltaTracker: DeltaTracker) {
		if (!CinematicClient.isActive()) return
		val w = gui.guiWidth()
		val h = gui.guiHeight()
		if (w <= 0 || h <= 0) return

		val barH = max(1, (h * 0.115f).toInt())
		val flash = CinematicClient.detonationFlashAlpha().coerceIn(0.0, 1.0)
		val cutFade = CinematicClient.cutFadeAlpha().coerceIn(0.0, 1.0)

		if (flash > 0.01) {
			val alpha = (flash * 0.78 * 255.0).toInt().coerceIn(0, 255)
			gui.fill(0, barH, w, h - barH, (alpha shl 24) or 0xFFF6E6)
		} else if (cutFade > 0.01) {
			val alpha = (cutFade * 0.85 * 255.0).toInt().coerceIn(0, 255)
			gui.fill(0, barH, w, h - barH, alpha shl 24)
		}

		// Draw crisp cinema letterbox bars last so the frame border stays solid black.
		val black = 0xFF000000.toInt()
		gui.fill(0, 0, w, barH, black)
		gui.fill(0, h - barH, w, h, black)

		val mc = Minecraft.getInstance()
		val font = mc.font
		val hint = Component.translatable("realistic_tnt.cinematic.skip", mc.options.keyShift.translatedKeyMessage)
		val textW = font.width(hint)
		val textX = max(8, w - textW - 14)
		val textY = h - barH + max(2, (barH - font.lineHeight) / 2)
		gui.text(font, hint, textX, textY, 0xFFB8C0CC.toInt(), true)
	}
}
