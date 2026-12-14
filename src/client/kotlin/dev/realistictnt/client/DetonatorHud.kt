package dev.realistictnt.client

import dev.realistictnt.DetonatorItem
import dev.realistictnt.RealisticTnt
import dev.realistictnt.core.BlastMath
import dev.realistictnt.core.DetonatorGpsMath
import net.minecraft.client.DeltaTracker
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphics
import net.minecraft.resources.ResourceLocation
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.max

/**
 * Tactical bottom-right HUD pill rendered when holding a linked remote detonator, matching the
 * antenna LED's real-time lethality calculation and showing distance, estimated damage, and retreat meters.
 */
object DetonatorHud {
	// Client-side estimate: no server blast size is sent for a linked detonator, so the lethality numbers use
	// this client's own BlastConfig. If the server's config differs, the HUD can disagree with the real blast.

	val ID: ResourceLocation = ResourceLocation.fromNamespaceAndPath(RealisticTnt.MOD_ID, "detonator_hud")

	fun render(gui: GuiGraphics, deltaTracker: DeltaTracker) {
		if (CinematicClient.isActive()) return
		if (gui.guiWidth() <= 0 || gui.guiHeight() <= 0) return
		val client = Minecraft.getInstance()
		val level = client.level ?: return
		val player = client.player ?: return

		val held = when {
			player.mainHandItem.item is DetonatorItem -> player.mainHandItem
			player.offhandItem.item is DetonatorItem -> player.offhandItem
			else -> return
		}
		val links = DetonatorItem.readLinks(held)
		if (links.isEmpty()) return

		val h = DetonatorDangerProperty.assessForClient(links, level, player)
		val font = client.font
		val distStr = if (h.nearestDist.isFinite()) "${h.nearestDist.toLong()}m" else "--"

		val tags = buildList {
			if (h.inCraterOrRim) add("crater")
			if (h.directDamage >= 0.5f) add("shock")
			if (h.fallDamage >= 0.5f) add("fall")
			if (h.fireHazard) add("fire")
		}
		val tagText = if (tags.isEmpty()) "" else " (${tags.joinToString("+")})"
		val dmgStr = String.format(Locale.ROOT, "%.1f", h.estimatedDamage)

		val (title, accentColor) = when {
			h.tier == DetonatorGpsMath.DANGER_NO_SIGNAL ->
				Pair("DETONATOR · NO SIGNAL (other dimension)", UiPalette.NO_SIGNAL)
			h.tier >= DetonatorGpsMath.DANGER_LETHAL ->
				Pair("DETONATOR · LETHAL · $distStr", UiPalette.LETHAL)
			h.tier >= DetonatorGpsMath.DANGER_CAUTION ->
				Pair("DETONATOR · CAUTION · $distStr", UiPalette.CAUTION)
			else ->
				Pair("DETONATOR · SAFE · $distStr", UiPalette.SAFE)
		}

		val detail = when {
			h.tier == DetonatorGpsMath.DANGER_NO_SIGNAL ->
				"Linked targets: ${links.total()}"
			h.tier >= DetonatorGpsMath.DANGER_LETHAL -> {
				val yellowStep = max(1L, ceil(h.extraDistForCaution).toLong())
				val safeStep = max(yellowStep, ceil(h.extraDistForSafe).toLong())
				"Est. $dmgStr HP$tagText · back off ${yellowStep} m (safe +${safeStep} m)"
			}
			h.tier >= DetonatorGpsMath.DANGER_CAUTION -> {
				val safeStep = max(1L, ceil(h.extraDistForSafe).toLong())
				"Est. $dmgStr HP$tagText · safe in +${safeStep} m"
			}
			else ->
				"Seismic shake only · 0 HP · ${BlastMath.formatYield(h.combinedYield)}"
		}

		// Meter: how far along the way to the safe distance the player already is (full when safe).
		val meter: Float? = when {
			h.tier == DetonatorGpsMath.DANGER_NO_SIGNAL || !h.nearestDist.isFinite() -> null
			h.tier < DetonatorGpsMath.DANGER_CAUTION -> 1f
			else -> (h.nearestDist / (h.nearestDist + h.extraDistForSafe.coerceAtLeast(0.0))).toFloat()
		}
		val lines = listOf(HudPill.Line(title, accentColor), HudPill.Line(detail, UiPalette.TEXT))
		val boxW = HudPill.width(font, lines)
		val boxH = HudPill.height(font, lines, meter)
		val x = max(6, gui.guiWidth() - boxW - 8)
		val y = max(6, gui.guiHeight() - boxH - 8)
		HudPill.draw(gui, font, x, y, accentColor, lines, meter)
	}
}
