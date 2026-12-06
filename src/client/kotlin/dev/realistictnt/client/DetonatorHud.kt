package dev.realistictnt.client

import dev.realistictnt.DetonatorItem
import dev.realistictnt.RealisticTnt
import dev.realistictnt.core.BlastMath
import dev.realistictnt.core.DetonatorGpsMath
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElement
import net.minecraft.client.DeltaTracker
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.resources.Identifier
import kotlin.math.ceil
import kotlin.math.max

/**
 * Tactical bottom-right HUD pill rendered when holding a linked remote detonator, matching the
 * antenna LED's real-time lethality calculation and showing distance, estimated damage, and retreat meters.
 */
object DetonatorHud : HudElement {
	// Client-side estimate: no server blast size is sent for a linked detonator, so the lethality numbers use
	// this client's own BlastConfig. If the server's config differs, the HUD can disagree with the real blast.

	val ID: Identifier = Identifier.fromNamespaceAndPath(RealisticTnt.MOD_ID, "detonator_hud")

	override fun extractRenderState(gui: GuiGraphicsExtractor, deltaTracker: DeltaTracker) {
		if (CinematicClient.isActive()) return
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
		val dmgStr = "%.1f".format(h.estimatedDamage)

		val (title, accentColor, borderColor) = when {
			h.tier == DetonatorGpsMath.DANGER_NO_SIGNAL ->
				Triple("DETONATOR | NO SIGNAL (other dimension)", 0xFFFF77FF.toInt(), 0xCCAA44CC.toInt())
			h.tier >= DetonatorGpsMath.DANGER_LETHAL ->
				Triple("DETONATOR | LETHAL ZONE ($distStr)", 0xFFFF5555.toInt(), 0xCCDD3333.toInt())
			h.tier >= DetonatorGpsMath.DANGER_CAUTION ->
				Triple("DETONATOR | CAUTION ZONE ($distStr)", 0xFFFFCC33.toInt(), 0xCCDDAA22.toInt())
			else ->
				Triple("DETONATOR | SAFE ZONE ($distStr)", 0xFF55FF55.toInt(), 0xCC33CC44.toInt())
		}

		val detail = when {
			h.tier == DetonatorGpsMath.DANGER_NO_SIGNAL ->
				"Linked targets: ${links.total()}"
			h.tier >= DetonatorGpsMath.DANGER_LETHAL -> {
				val yellowStep = max(1L, ceil(h.extraDistForCaution).toLong())
				val safeStep = max(yellowStep, ceil(h.extraDistForSafe).toLong())
				"Est. dmg: $dmgStr HP$tagText | Back off +${yellowStep}m (safe +${safeStep}m)"
			}
			h.tier >= DetonatorGpsMath.DANGER_CAUTION -> {
				val safeStep = max(1L, ceil(h.extraDistForSafe).toLong())
				"Est. dmg: $dmgStr HP$tagText | Safe +${safeStep}m"
			}
			else ->
				"Seismic shake only | Dmg: 0 HP | ${BlastMath.formatYield(h.combinedYield)}"
		}

		val width = gui.guiWidth()
		val height = gui.guiHeight()
		val textW = max(font.width(title), font.width(detail))
		val padX = 7
		val padY = 5
		val boxW = textW + padX * 2 + 4
		val boxH = font.lineHeight * 2 + padY * 2 + 3
		val x = max(6, width - boxW - 8)
		val y = max(6, height - boxH - 8)

		gui.fill(x, y, x + boxW, y + boxH, 0xB8101218.toInt())
		gui.fill(x, y, x + 3, y + boxH, borderColor)
		gui.text(font, title, x + padX + 3, y + padY, accentColor, true)
		gui.text(font, detail, x + padX + 3, y + padY + font.lineHeight + 3, 0xFFE6E6E6.toInt(), true)
	}
}
