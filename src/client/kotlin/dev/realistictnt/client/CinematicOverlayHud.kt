package dev.realistictnt.client

import dev.realistictnt.RealisticTnt
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback
import net.minecraft.client.DeltaTracker
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphics
import net.minecraft.network.chat.Component
import net.minecraft.resources.ResourceLocation
import kotlin.math.max

/**
 * Cinema overlay drawn during active cinematic strike shots: 11.5% top/bottom letterbox black bars,
 * brief cut fade / detonation flash transitions inside the frame, and a skip hint in the bottom bar.
 */
object CinematicOverlayHud : HudRenderCallback {
	val ID: ResourceLocation = ResourceLocation.fromNamespaceAndPath(RealisticTnt.MOD_ID, "cinematic_overlay")

	override fun onHudRender(gui: GuiGraphics, deltaTracker: DeltaTracker) {
		if (!CinematicClient.isActive()) return
		val mc = Minecraft.getInstance()
		if (mc.options.hideGui) return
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

		// Big, bright pill centred in the bottom bar so nobody misses how to leave.
		val font = mc.font
		val hint = Component.translatable("realistic_tnt.cinematic.skip", RealisticTntClient.skipCinematicKey.translatedKeyMessage)
		lastHint = hint.string
		val scale = (barH * 0.5f / font.lineHeight).coerceIn(1f, 3f)
		val textW = font.width(hint)
		val padX = 6
		val padY = 3
		val boxW = ((textW + padX * 2) * scale).toInt()
		val boxH = ((font.lineHeight + padY * 2) * scale).toInt()
		val boxX = (w - boxW) / 2
		val boxY = h - barH + (barH - boxH) / 2
		gui.fill(boxX, boxY, boxX + boxW, boxY + boxH, UiPalette.HUD_BG)
		gui.fill(boxX, boxY, boxX + boxW, boxY + 1, UiPalette.CYAN)
		gui.fill(boxX, boxY + boxH - 1, boxX + boxW, boxY + boxH, UiPalette.CYAN)
		gui.fill(boxX, boxY, boxX + 1, boxY + boxH, UiPalette.CYAN)
		gui.fill(boxX + boxW - 1, boxY, boxX + boxW, boxY + boxH, UiPalette.CYAN)
		val pose = gui.pose()
		pose.pushPose()
		try {
			pose.translate(boxX + padX * scale, boxY + padY * scale, 0.0f)
			pose.scale(scale, scale, 1.0f)
			gui.drawString(font, hint, 0, 0, UiPalette.TEXT, true)
		} finally {
			pose.popPose()
		}
	}

	/** Last hint text drawn (for QA). */
	@Volatile
	var lastHint: String = ""
		private set
}
