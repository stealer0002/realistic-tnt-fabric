package dev.realistictnt.client

import com.mojang.serialization.MapCodec
import dev.realistictnt.DetonatorItem
import dev.realistictnt.RealisticTnt
import dev.realistictnt.WorldOps
import dev.realistictnt.core.DetonatorGpsMath
import dev.realistictnt.core.DetonatorLinks
import net.minecraft.client.Minecraft
import net.minecraft.core.BlockPos
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.renderer.item.properties.numeric.RangeSelectItemModelProperty
import net.minecraft.resources.Identifier
import net.minecraft.world.Difficulty
import net.minecraft.world.entity.ItemOwner
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.ItemStack

/**
 * Item model property driving the remote detonator's safety-distance antenna LED color
 * (`red` = lethal, `yellow` = damage+impact, `green` = safe seismic shake).
 *
 * Client-side estimate: no server blast size is sent for a linked detonator, so the distances use this
 * client's own BlastConfig. If the server's config differs, the LED can disagree with the real blast.
 */
class DetonatorDangerProperty : RangeSelectItemModelProperty {
	override fun get(
		stack: ItemStack,
		level: ClientLevel?,
		owner: ItemOwner?,
		seed: Int,
	): Float {
		val links = DetonatorItem.readLinks(stack)
		if (links.isEmpty()) return DetonatorGpsMath.DANGER_IDLE

		val effectiveLevel = level ?: Minecraft.getInstance().level ?: return DetonatorGpsMath.DANGER_IDLE
		return assessForClient(links, effectiveLevel, owner).tier
	}

	override fun type(): MapCodec<DetonatorDangerProperty> = MAP_CODEC

	companion object {
		val ID: Identifier = Identifier.fromNamespaceAndPath(RealisticTnt.MOD_ID, "detonator_danger")
		val MAP_CODEC: MapCodec<DetonatorDangerProperty> = MapCodec.unit(DetonatorDangerProperty())

		fun difficultyScaleOf(difficulty: Difficulty): DetonatorGpsMath.DifficultyScale = when (difficulty) {
			Difficulty.PEACEFUL -> DetonatorGpsMath.DifficultyScale.PEACEFUL
			Difficulty.EASY -> DetonatorGpsMath.DifficultyScale.EASY
			Difficulty.NORMAL -> DetonatorGpsMath.DifficultyScale.NORMAL
			Difficulty.HARD -> DetonatorGpsMath.DifficultyScale.HARD
		}

		fun assessForClient(
			links: DetonatorLinks,
			level: ClientLevel,
			owner: ItemOwner?,
		): DetonatorGpsMath.HazardAssessment {
			val client = Minecraft.getInstance()
			val living = owner?.asLivingEntity() ?: client.player
			val pos = owner?.position() ?: living?.position()
			val x = pos?.x ?: 0.0
			val y = pos?.y ?: 0.0
			val z = pos?.z ?: 0.0
			val effectiveHealth = if (living is Player && (living.isCreative || living.isSpectator)) {
				20.0f
			} else {
				((living?.health ?: 20.0f) + (living?.absorptionAmount ?: 0.0f)).coerceAtLeast(1.0f)
			}
			val dimId = level.dimension().identifier().toString()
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
}
