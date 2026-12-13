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
 * Geiger counter. Held in either hand it clicks with the local dose rate and shows a log dial, the
 * direction to cleaner ground, the trend and the alarm on the HUD (client side, from
 * [FalloutStatusPayload]). Right-click takes a full survey: rates, dose, how long you can stay, when
 * it will be safe to go out, and where to walk. Sneak + right-click cycles the alarm threshold.
 */
class GeigerCounterItem(properties: Properties) : Item(properties) {
	@Suppress("OVERRIDE_DEPRECATION")
	override fun appendHoverText(
		stack: ItemStack,
		context: TooltipContext,
		tooltipAdder: MutableList<Component>,
		flag: TooltipFlag,
	) {
		tooltipAdder.add(Component.translatable("item.realistic_tnt.geiger_counter.tip1").withStyle { it.withColor(0xAAAAAA) })
		tooltipAdder.add(Component.translatable("item.realistic_tnt.geiger_counter.tip2").withStyle { it.withColor(0x666666) })
		tooltipAdder.add(Component.translatable("item.realistic_tnt.geiger_counter.tip3").withStyle { it.withColor(0x666666) })
		tooltipAdder.add(alarmLabel(alarmOf(stack)).withStyle { it.withColor(0xFFAA00) })
	}

	override fun use(level: Level, player: Player, hand: InteractionHand): InteractionResultHolder<ItemStack> {
		if (level !is ServerLevel) return InteractionResultHolder.sidedSuccess(player.getItemInHand(hand), level.isClientSide)
		val sp = player as? ServerPlayer ?: return InteractionResultHolder.fail(player.getItemInHand(hand))
		val stack = player.getItemInHand(hand)
		if (player.isShiftKeyDown) {
			val next = RadiationMath.nextAlarm(alarmOf(stack))
			setAlarm(stack, next)
			sp.sendOverlayMessage(alarmLabel(next).withStyle { it.withColor(0xFFAA00) })
			level.playSound(null, player.x, player.y, player.z, SoundEvents.UI_BUTTON_CLICK.value(), SoundSource.PLAYERS, 0.5f, if (next == 0) 0.7f else 1.3f)
			return InteractionResultHolder.sidedSuccess(player.getItemInHand(hand), level.isClientSide)
		}
		survey(level, sp)
		return InteractionResultHolder.sidedSuccess(player.getItemInHand(hand), level.isClientSide)
	}

	private fun survey(level: ServerLevel, sp: ServerPlayer) {
		val field = FalloutData.get(level).field
		val now = level.gameTime
		val outdoor = field.rateAt(sp.x, sp.z, now)
		val dose = FalloutEngine.dose(sp)
		val wind = FalloutEngine.wind(level)
		val stage = FalloutMath.sicknessStage(dose)
		val gray = 0xAAAAAA
		sp.sendSystemMessage(
			Component.translatable("realistic_tnt.geiger.survey.head", FalloutMath.formatRate(outdoor), FalloutMath.formatDose(dose))
				.withStyle { it.withColor(bandColor(FalloutMath.band(outdoor))) }
		)
		sp.sendSystemMessage(
			Component.translatable(
				"realistic_tnt.geiger.survey.wind",
				compass(wind.headingDeg()),
				String.format(java.util.Locale.ROOT, "%.0f", wind.speed * 3.6),
				Component.translatable("realistic_tnt.radiation.stage.$stage"),
			).withStyle { it.withColor(gray) }
		)
		if (outdoor < 1.0e-4) {
			sp.sendSystemMessage(Component.translatable("realistic_tnt.geiger.survey.clean").withStyle { it.withColor(0x55FF55) })
			return
		}
		// How long out here before the next sickness stage.
		val nextStage = RadiationMath.nextStageDose(dose)
		if (nextStage != null) {
			val t = RadiationMath.ticksToDose(dose, nextStage, outdoor)
			val line = if (t == null) {
				Component.translatable("realistic_tnt.geiger.survey.stay_safe")
			} else {
				Component.translatable("realistic_tnt.geiger.survey.stay", RadiationMath.formatTicks(t), FalloutMath.formatDose(nextStage))
			}
			sp.sendSystemMessage(line.withStyle { it.withColor(if (t != null && t < 6000L) 0xFF5555 else gray) })
		}
		// When it will have decayed to something you can walk around in (1 mSv/h), assuming the cloud has passed.
		val safeRph = RadiationMath.alarmRph(1)
		val wait = RadiationMath.ticksUntilBelow(safeRph, 24_000L * 60) { dt -> field.rateAt(sp.x, sp.z, now + dt) }
		sp.sendSystemMessage(
			(
				if (wait == null) Component.translatable("realistic_tnt.geiger.survey.safe_never")
				else Component.translatable("realistic_tnt.geiger.survey.safe_in", RadiationMath.formatTicks(wait))
			).withStyle { it.withColor(gray) }
		)
		// Where to walk.
		val samples = DoubleArray(8) { i ->
			val (dx, dz) = RadiationMath.offset(i, RadiationMath.PROBE_DISTANCE)
			field.rateAt(sp.x + dx, sp.z + dz, now)
		}
		val (clean, hot) = RadiationMath.directions(outdoor, samples)
		if (clean >= 0) {
			sp.sendSystemMessage(
				Component.translatable("realistic_tnt.geiger.survey.go", COMPASS[clean], FalloutMath.formatRate(samples[clean]))
					.withStyle { it.withColor(0x55FF55) }
			)
		}
		if (hot >= 0) {
			sp.sendSystemMessage(
				Component.translatable("realistic_tnt.geiger.survey.avoid", COMPASS[hot], FalloutMath.formatRate(samples[hot]))
					.withStyle { it.withColor(0xFF7755) }
			)
		}
	}

	companion object {
		val COMPASS: Array<String> = arrayOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")
		private const val TAG = "geiger"
		private const val KEY_ALARM = "alarm"

		fun compass(headingDeg: Double): String =
			"→" + COMPASS[(((headingDeg % 360.0 + 360.0 + 22.5) % 360.0) / 45.0).toInt().coerceIn(0, 7)]

		fun bandColor(band: Int): Int = when (band) {
			0, 1 -> 0x55FF55
			2 -> 0xFFFF55
			3 -> 0xFFAA00
			else -> 0xFF5555
		}

		fun alarmOf(stack: ItemStack): Int {
			val root = stack.get(DataComponents.CUSTOM_DATA)?.copyTag() ?: return RadiationMath.DEFAULT_ALARM
			val tag = root.getCompound(TAG)
			return (if (tag.contains(KEY_ALARM)) tag.getInt(KEY_ALARM) else RadiationMath.DEFAULT_ALARM).coerceIn(0, RadiationMath.ALARM_USVH.size - 1)
		}

		fun setAlarm(stack: ItemStack, alarm: Int) {
			val root = stack.get(DataComponents.CUSTOM_DATA)?.copyTag() ?: CompoundTag()
			val tag = CompoundTag().apply { putInt(KEY_ALARM, alarm) }
			root.put(TAG, tag)
			stack.set(DataComponents.CUSTOM_DATA, CustomData.of(root))
		}

		fun alarmLabel(alarm: Int): net.minecraft.network.chat.MutableComponent =
			if (alarm <= 0) Component.translatable("realistic_tnt.geiger.alarm.off")
			else Component.translatable("realistic_tnt.geiger.alarm.at", FalloutMath.formatRate(RadiationMath.alarmRph(alarm)))
	}
}
