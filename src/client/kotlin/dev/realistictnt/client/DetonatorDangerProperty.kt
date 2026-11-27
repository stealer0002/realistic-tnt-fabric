package dev.realistictnt.client

import com.mojang.serialization.MapCodec
import dev.realistictnt.DetonatorItem
import dev.realistictnt.RealisticTnt
import dev.realistictnt.core.DetonatorGpsMath
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.renderer.item.properties.numeric.RangeSelectItemModelProperty
import net.minecraft.resources.Identifier
import net.minecraft.world.entity.ItemOwner
import net.minecraft.world.item.ItemStack

/**
 * Item model property driving the remote detonator's safety-distance antenna LED color
 * (`red` = lethal, `yellow` = damage+impact, `green` = safe seismic shake).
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
		val dimId = effectiveLevel.dimension().identifier().toString()
		val pos = owner?.position() ?: Minecraft.getInstance().player?.position()
		val x = pos?.x ?: 0.0
		val y = pos?.y ?: 0.0
		val z = pos?.z ?: 0.0
		return DetonatorGpsMath.dangerStateValue(links, dimId, x, y, z)
	}

	override fun type(): MapCodec<DetonatorDangerProperty> = MAP_CODEC

	companion object {
		val ID: Identifier = Identifier.fromNamespaceAndPath(RealisticTnt.MOD_ID, "detonator_danger")
		val MAP_CODEC: MapCodec<DetonatorDangerProperty> = MapCodec.unit(DetonatorDangerProperty())
	}
}
