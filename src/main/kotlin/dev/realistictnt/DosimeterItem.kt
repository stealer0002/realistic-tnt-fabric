package dev.realistictnt

import dev.realistictnt.core.FalloutMath
import dev.realistictnt.core.RadiationMath
import net.minecraft.core.component.DataComponents
import net.minecraft.nbt.CompoundTag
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
import net.minecraft.world.item.component.CustomData

import net.minecraft.world.level.Level


/**
 * Pocket dosimeter (quartz-fibre pen). Works from anywhere in the inventory: it integrates the dose
 * its carrier soaks up, keeps it on the item (so it can be handed to someone else to check), and
 * beeps when the reading crosses 10 mSv, 100 mSv, 0.4, 1, 2, 4 and 8 Sv. Right-click reads it,
 * sneak + right-click zeroes it.
 */
class DosimeterItem(properties: Properties) : Item(properties) {
	@Suppress("OVERRIDE_DEPRECATION")
	override fun appendHoverText(
		stack: ItemStack,
		context: TooltipContext,
		tooltipAdder: MutableList<Component>,
		flag: TooltipFlag,
	) {
		val d = doseOf(stack)
		tooltipAdder.add(
			Component.translatable("item.realistic_tnt.dosimeter.reading", FalloutMath.formatDose(d))
				.withStyle { it.withColor(readingColor(d)) }
		)
		tooltipAdder.add(Component.translatable("item.realistic_tnt.dosimeter.tip1").withStyle { it.withColor(0xAAAAAA) })
		tooltipAdder.add(Component.translatable("item.realistic_tnt.dosimeter.tip2").withStyle { it.withColor(0x666666) })
	}

	override fun use(level: Level, player: Player, hand: InteractionHand): InteractionResultHolder<ItemStack> {
		if (level !is ServerLevel) return InteractionResultHolder.sidedSuccess(player.getItemInHand(hand), level.isClientSide)
		val sp = player as? ServerPlayer ?: return InteractionResultHolder.fail(player.getItemInHand(hand))
		val stack = player.getItemInHand(hand)
		if (player.isShiftKeyDown) {
			setDose(stack, 0.0)
			sp.sendOverlayMessage(Component.translatable("realistic_tnt.dosimeter.zeroed").withStyle { it.withColor(0x55FF55) })
			level.playSound(null, player.x, player.y, player.z, SoundEvents.UI_BUTTON_CLICK.value(), SoundSource.PLAYERS, 0.5f, 1.6f)
			return InteractionResultHolder.sidedSuccess(player.getItemInHand(hand), level.isClientSide)
		}
		val d = doseOf(stack)
		val stage = FalloutMath.sicknessStage(d)
		sp.sendOverlayMessage(
			Component.translatable(
				"realistic_tnt.dosimeter.read",
				FalloutMath.formatDose(d),
				Component.translatable("realistic_tnt.radiation.stage.$stage"),
			).withStyle { it.withColor(readingColor(d)) }
		)
		return InteractionResultHolder.sidedSuccess(player.getItemInHand(hand), level.isClientSide)
	}

	companion object {
		private const val TAG = "dosimeter"
		private const val KEY_DOSE = "dose"

		fun doseOf(stack: ItemStack): Double {
			val root = stack.get(DataComponents.CUSTOM_DATA)?.copyTag() ?: return 0.0
			val tag = root.getCompound(TAG)
			return tag.getDouble(KEY_DOSE).coerceAtLeast(0.0)
		}

		fun setDose(stack: ItemStack, sv: Double) {
			val root = stack.get(DataComponents.CUSTOM_DATA)?.copyTag() ?: CompoundTag()
			if (sv <= 0.0) {
				root.remove(TAG)
			} else {
				root.put(TAG, CompoundTag().apply { putDouble(KEY_DOSE, sv) })
			}
			if (root.isEmpty) stack.remove(DataComponents.CUSTOM_DATA) else stack.set(DataComponents.CUSTOM_DATA, CustomData.of(root))
		}

		fun readingColor(sv: Double): Int = when {
			sv >= 2.0 -> 0xFF5555
			sv >= 0.4 -> 0xFFAA00
			sv >= 0.1 -> 0xFFFF55
			else -> 0x55FF55
		}

		/** [player] just soaked up [gainedSv]: every dosimeter they carry adds it and may sound an alert. */
		fun record(player: ServerPlayer, gainedSv: Double) {
			val inv = player.inventory
			var alert: Double? = null
			for (i in 0 until inv.containerSize) {
				val stack = inv.getItem(i)
				if (!stack.`is`(ModContent.DOSIMETER)) continue
				val before = doseOf(stack)
				val after = before + gainedSv
				setDose(stack, after)
				val crossed = RadiationMath.crossedAlert(before, after)
				if (crossed != null && (alert == null || crossed > alert)) alert = crossed
			}
			if (alert != null) {
				player.sendOverlayMessage(
					Component.translatable("realistic_tnt.dosimeter.alert", FalloutMath.formatDose(alert))
						.withStyle { it.withColor(readingColor(alert)) }
				)
				val level = player.level()
				level.playSound(null, player.x, player.y, player.z, SoundEvents.NOTE_BLOCK_BIT.value(), SoundSource.PLAYERS, 0.9f, 2.0f)
			}
		}
	}
}
