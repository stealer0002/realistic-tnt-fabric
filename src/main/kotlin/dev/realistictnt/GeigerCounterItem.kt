package dev.realistictnt

import dev.realistictnt.core.FalloutMath
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.InteractionHand
import net.minecraft.world.InteractionResult
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.TooltipFlag
import net.minecraft.world.item.component.TooltipDisplay
import net.minecraft.world.level.Level
import java.util.function.Consumer

/**
 * Geiger counter. Held in either hand it clicks with the local dose rate and shows the reading on the
 * HUD (client side, from [FalloutStatusPayload]). Right-click reads the full survey into chat: outdoor
 * rate, rate where you stand, your accumulated dose and the wind.
 */
class GeigerCounterItem(properties: Properties) : Item(properties) {
	@Suppress("OVERRIDE_DEPRECATION")
	override fun appendHoverText(
		stack: ItemStack,
		context: TooltipContext,
		tooltipDisplay: TooltipDisplay,
		tooltipAdder: Consumer<Component>,
		flag: TooltipFlag,
	) {
		tooltipAdder.accept(Component.translatable("item.realistic_tnt.geiger_counter.tip1").withStyle { it.withColor(0xAAAAAA) })
		tooltipAdder.accept(Component.translatable("item.realistic_tnt.geiger_counter.tip2").withStyle { it.withColor(0x666666) })
	}

	override fun use(level: Level, player: Player, hand: InteractionHand): InteractionResult {
		if (level !is ServerLevel) return InteractionResult.SUCCESS
		val sp = player as? ServerPlayer ?: return InteractionResult.FAIL
		val field = FalloutData.get(level).field
		val now = level.gameTime
		val outdoor = field.rateAt(sp.x, sp.z, now)
		val dose = FalloutEngine.dose(sp)
		val wind = FalloutEngine.wind(level)
		val stage = FalloutMath.sicknessStage(dose)
		val color = when (FalloutMath.band(outdoor)) {
			0, 1 -> 0x55FF55
			2 -> 0xFFFF55
			3 -> 0xFFAA00
			else -> 0xFF5555
		}
		sp.sendSystemMessage(
			Component.literal("☢ Survey: ${FalloutMath.formatRate(outdoor)} outdoors · dose ${FalloutMath.formatDose(dose)}")
				.withStyle { it.withColor(color) }
		)
		sp.sendSystemMessage(
			Component.literal(
				String.format(
					java.util.Locale.ROOT,
					"  Wind %s at %.0f km/h · %s",
					compass(wind.headingDeg()),
					wind.speed * 3.6,
					Component.translatable("realistic_tnt.radiation.stage.$stage").string,
				)
			).withStyle { it.withColor(0xAAAAAA) }
		)
		return InteractionResult.SUCCESS
	}

	companion object {
		fun compass(headingDeg: Double): String {
			val names = arrayOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")
			return "→" + names[(((headingDeg + 22.5) % 360.0) / 45.0).toInt().coerceIn(0, 7)]
		}
	}
}
