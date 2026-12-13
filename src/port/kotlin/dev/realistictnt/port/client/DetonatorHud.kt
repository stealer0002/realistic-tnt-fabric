package dev.realistictnt.port.client

import dev.realistictnt.DetonatorItem
import dev.realistictnt.core.BlastMath
import dev.realistictnt.core.DetonatorGpsMath
import dev.realistictnt.core.DetonatorLinks
import net.minecraft.client.DeltaTracker
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphics
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.BlockPos
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.world.Difficulty
import net.minecraft.world.entity.player.Player
import kotlin.math.ceil
import kotlin.math.max

/**
 * Tactical bottom-right HUD pill rendered when holding a linked remote detonator, showing
 * real-time lethality tier, distance, estimated damage, and retreat meters.
 */
object DetonatorHud {
	private fun difficultyScaleOf(difficulty: Difficulty): DetonatorGpsMath.DifficultyScale = when (difficulty) {
		Difficulty.PEACEFUL -> DetonatorGpsMath.DifficultyScale.PEACEFUL
		Difficulty.EASY -> DetonatorGpsMath.DifficultyScale.EASY
		Difficulty.NORMAL -> DetonatorGpsMath.DifficultyScale.NORMAL
		Difficulty.HARD -> DetonatorGpsMath.DifficultyScale.HARD
	}

	fun assessForClient(links: DetonatorLinks, level: ClientLevel, player: Player): DetonatorGpsMath.HazardAssessment {
		val effectiveHealth = if (player.isCreative || player.isSpectator) {
			20.0f
		} else {
			(player.health + player.absorptionAmount).coerceAtLeast(1.0f)
		}
		val dimId = level.dimension().location().toString()
		return DetonatorGpsMath.assessDanger(
			links = links,
			dimension = dimId,
			viewerX = player.x,
			viewerY = player.y,
			viewerZ = player.z,
			effectiveHealth = effectiveHealth,
			difficulty = difficultyScaleOf(level.difficulty),
			profileOf = { p ->
				val blockKey = BuiltInRegistries.BLOCK.getKey(level.getBlockState(BlockPos(p.x, p.y, p.z)).block).toString()
				DetonatorGpsMath.profileForBlock(blockKey)
			},
		)
	}

	fun render(gui: GuiGraphics, deltaTracker: DeltaTracker) {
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

		val h = assessForClient(links, level, player)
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
