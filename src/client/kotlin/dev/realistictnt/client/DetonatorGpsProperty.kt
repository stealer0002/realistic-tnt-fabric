package dev.realistictnt.client

import dev.realistictnt.DetonatorItem
import dev.realistictnt.ModContent
import dev.realistictnt.RealisticTnt
import dev.realistictnt.core.DetonatorGpsMath
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.renderer.item.ClampedItemPropertyFunction
import net.minecraft.client.renderer.item.ItemProperties
import net.minecraft.resources.ResourceLocation
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.item.ItemStack

/**
 * Item model property driving the remote detonator's animated GPS radar texture toward the nearest
 * linked TNT in the viewer's dimension. Normalized into [0, 1] for 1.21.1 `ClampedItemPropertyFunction`
 * (`state / 18f`, covering idle=0, nosignal=1, here=2, sectors 0..15=3..18).
 */
object DetonatorGpsProperty {
	val ID: ResourceLocation = ResourceLocation.fromNamespaceAndPath(RealisticTnt.MOD_ID, "detonator_gps")

	const val MAX_STATE: Float = 18.0f

	val PROPERTY: ClampedItemPropertyFunction = ClampedItemPropertyFunction { stack, level, entity, _ ->
		evaluate(stack, level, entity)
	}

	fun register() {
		ItemProperties.register(ModContent.DETONATOR, ID, PROPERTY)
	}

	fun evaluate(stack: ItemStack, level: ClientLevel?, entity: LivingEntity?): Float {
		val links = DetonatorItem.readLinks(stack)
		if (links.isEmpty()) return DetonatorGpsMath.STATE_IDLE / MAX_STATE

		val effectiveLevel = level ?: Minecraft.getInstance().level ?: return DetonatorGpsMath.STATE_IDLE / MAX_STATE
		val dimId = effectiveLevel.dimension().location().toString()
		val viewer = entity ?: Minecraft.getInstance().player
		val pos = viewer?.position()
		val yaw = viewer?.visualRotationYInDegrees ?: 0.0f
		val x = pos?.x ?: 0.0
		val z = pos?.z ?: 0.0
		return (DetonatorGpsMath.gpsStateValue(links, dimId, x, z, yaw) / MAX_STATE).coerceIn(0.0f, 1.0f)
	}
}
