package dev.realistictnt

import net.fabricmc.fabric.api.attachment.v1.AttachmentType
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.world.InteractionHand
import net.minecraft.world.InteractionResultHolder
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.TooltipFlag

import net.minecraft.world.level.Level


/**
 * Anti-radiation pills, swallowed on right-click. Potassium iodide cuts the dose from fresh fallout,
 * Prussian blue makes the body shed its dose faster. See [dev.realistictnt.core.RadiationMath].
 */
class RadiationPillItem(
	properties: Properties,
	private val key: String,
	private val attachment: () -> AttachmentType<Long>,
	private val ticks: Long,
) : Item(properties) {
	@Suppress("OVERRIDE_DEPRECATION")
	override fun appendHoverText(
		stack: ItemStack,
		context: TooltipContext,
		tooltipAdder: MutableList<Component>,
		flag: TooltipFlag,
	) {
		tooltipAdder.add(Component.translatable("item.realistic_tnt.$key.tip1").withStyle { it.withColor(0xAAAAAA) })
		tooltipAdder.add(Component.translatable("item.realistic_tnt.$key.tip2").withStyle { it.withColor(0x666666) })
	}

	override fun use(level: Level, player: Player, hand: InteractionHand): InteractionResultHolder<ItemStack> {
		if (level !is ServerLevel) return InteractionResultHolder.sidedSuccess(player.getItemInHand(hand), level.isClientSide)
		val sp = player as? ServerPlayer ?: return InteractionResultHolder.fail(player.getItemInHand(hand))
		val stack = player.getItemInHand(hand)
		FalloutEngine.takePill(sp, attachment(), ticks)
		player.cooldowns.addCooldown(this, 40)
		if (!player.isCreative) stack.shrink(1)
		sp.sendOverlayMessage(Component.translatable("realistic_tnt.pill.$key.taken").withStyle { it.withColor(0x55FFFF) })
		level.playSound(null, player.x, player.y, player.z, SoundEvents.GENERIC_DRINK, SoundSource.PLAYERS, 0.6f, 1.4f)
		return InteractionResultHolder.sidedSuccess(player.getItemInHand(hand), level.isClientSide)
	}
}
