package dev.realistictnt.client

import dev.realistictnt.DetonatorItem
import dev.realistictnt.ModContent
import dev.realistictnt.RealisticTnt
import dev.realistictnt.WorldOps
import dev.realistictnt.core.DetonatorGpsMath
import dev.realistictnt.core.DetonatorLinks
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.renderer.item.ClampedItemPropertyFunction
import net.minecraft.client.renderer.item.ItemProperties
import net.minecraft.core.BlockPos
import net.minecraft.resources.ResourceLocation
import net.minecraft.world.Difficulty
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.ItemStack

/**
 * Item model property driving the remote detonator's safety-distance antenna LED color
 * (`red` = lethal, `yellow` = damage+impact, `green` = safe seismic shake).
 * Normalized into [0, 1] for 1.21.1 `ClampedItemPropertyFunction` (`tier / 4f`:
 * idle=0, nosignal=0.25, safe=0.5, caution=0.75, lethal=1.0).
 *
 * Client-side estimate: no server blast size is sent for a linked detonator, so the distances use this
 * client's own BlastConfig. If the server's config differs, the LED can disagree with the real blast.
 */
object DetonatorDangerProperty {
	val ID: ResourceLocation = ResourceLocation.fromNamespaceAndPath(RealisticTnt.MOD_ID, "detonator_danger")

	const val MAX_TIER: Float = 4.0f

	val PROPERTY: ClampedItemPropertyFunction = ClampedItemPropertyFunction { stack, level, entity, _ ->
		evaluate(stack, level, entity)
	}

	fun register() {
		ItemProperties.register(ModContent.DETONATOR, ID, PROPERTY)
	}

	fun evaluate(stack: ItemStack, level: ClientLevel?, entity: LivingEntity?): Float {
		val links = DetonatorItem.readLinks(stack)
		if (links.isEmpty()) return DetonatorGpsMath.DANGER_IDLE / MAX_TIER

		val effectiveLevel = level ?: Minecraft.getInstance().level ?: return DetonatorGpsMath.DANGER_IDLE / MAX_TIER
		return (assessForClient(links, effectiveLevel, entity).tier / MAX_TIER).coerceIn(0.0f, 1.0f)
	}

	fun difficultyScaleOf(difficulty: Difficulty): DetonatorGpsMath.DifficultyScale = when (difficulty) {
		Difficulty.PEACEFUL -> DetonatorGpsMath.DifficultyScale.PEACEFUL
		Difficulty.EASY -> DetonatorGpsMath.DifficultyScale.EASY
		Difficulty.NORMAL -> DetonatorGpsMath.DifficultyScale.NORMAL
		Difficulty.HARD -> DetonatorGpsMath.DifficultyScale.HARD
	}

	fun assessForClient(
		links: DetonatorLinks,
		level: ClientLevel,
		owner: LivingEntity?,
	): DetonatorGpsMath.HazardAssessment {
		val client = Minecraft.getInstance()
		val living = owner ?: client.player
		val pos = living?.position()
		val x = pos?.x ?: 0.0
		val y = pos?.y ?: 0.0
		val z = pos?.z ?: 0.0
		val effectiveHealth = if (living is Player && (living.isCreative || living.isSpectator)) {
			20.0f
		} else {
			((living?.health ?: 20.0f) + (living?.absorptionAmount ?: 0.0f)).coerceAtLeast(1.0f)
		}
		val dimId = level.dimension().location().toString()
		return DetonatorGpsMath.assessDanger(
			links = links,
			dimension = dimId,
			viewerX = x,
			viewerY = y,
			viewerZ = z,
			effectiveHealth = effectiveHealth,
			difficulty = difficultyScaleOf(level.difficulty),
			// Thermobaric links (Trocano) dig less and burn farther than standard TNT.
			profileOf = { p -> DetonatorGpsMath.profileForBlock(WorldOps.blockName(level.getBlockState(BlockPos(p.x, p.y, p.z)))) },
		)
	}
}
