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
 * Item model property driving the remote detonator's animated GPS radar texture toward the nearest
 * linked TNT in the viewer's dimension.
 */
class DetonatorGpsProperty : RangeSelectItemModelProperty {
	override fun get(
		stack: ItemStack,
		level: ClientLevel?,
		owner: ItemOwner?,
		seed: Int,
	): Float {
		val links = DetonatorItem.readLinks(stack)
		if (links.isEmpty()) return DetonatorGpsMath.STATE_IDLE

		val effectiveLevel = level ?: Minecraft.getInstance().level ?: return DetonatorGpsMath.STATE_IDLE
		val dimId = effectiveLevel.dimension().identifier().toString()
		val fallbackPlayer = Minecraft.getInstance().player
		val pos = owner?.position() ?: fallbackPlayer?.position()
		val yaw = owner?.getVisualRotationYInDegrees() ?: fallbackPlayer?.getVisualRotationYInDegrees() ?: 0.0f
		val x = pos?.x ?: 0.0
		val z = pos?.z ?: 0.0
		return DetonatorGpsMath.gpsStateValue(links, dimId, x, z, yaw)
	}

	override fun type(): MapCodec<DetonatorGpsProperty> = MAP_CODEC

	companion object {
		val ID: Identifier = Identifier.fromNamespaceAndPath(RealisticTnt.MOD_ID, "detonator_gps")
		val MAP_CODEC: MapCodec<DetonatorGpsProperty> = MapCodec.unit(DetonatorGpsProperty())
	}
}
