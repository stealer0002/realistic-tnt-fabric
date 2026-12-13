package dev.realistictnt

import dev.realistictnt.core.BlastMath
import dev.realistictnt.core.DeliveryType
import dev.realistictnt.core.DetonationMode
import dev.realistictnt.core.DiveBombDelivery
import dev.realistictnt.core.OrdnanceRegistry
import dev.realistictnt.core.OrdnanceSpec
import dev.realistictnt.core.TacticalRemoteState
import dev.realistictnt.core.StrikeFormation
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking
import net.minecraft.core.component.DataComponents
import net.minecraft.nbt.CompoundTag
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.InteractionHand
import net.minecraft.world.entity.player.Player
import net.minecraft.world.InteractionResultHolder
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.TooltipFlag
import net.minecraft.world.item.component.CustomData
import net.minecraft.world.level.Level
import java.util.Locale

class TacticalRemoteItem(properties: Properties) : Item(properties) {

	@Suppress("OVERRIDE_DEPRECATION")
	override fun appendHoverText(
		stack: ItemStack,
		context: TooltipContext,
		tooltipAdder: MutableList<Component>,
		flag: TooltipFlag,
	) {
		val state = readState(stack)
		val entry = state.selectedEntry()
		tooltipAdder.add(
			Component.literal("Ordnance: ${entry.code} ${entry.displayName}")
				.withStyle { it.withColor(0xFFAA00) }
		)
		tooltipAdder.add(
			Component.literal("Power: ${formatMult(state.powerMult)}x (${BlastMath.formatYield(state.effectiveYield())})")
				.withStyle { it.withColor(0x55FF55) }
		)
		val burstText = when (entry.detonationMode) {
			DetonationMode.CONTACT -> "Contact (0 m)"
			DetonationMode.AIRBURST -> if (entry.burstHeight > 10.0) {
				"Airburst ${entry.burstHeight.toInt()} m"
			} else {
				"Airburst ${entry.burstHeight} m"
			}
		}
		val chuteText = when {
			entry.deliveryType == DeliveryType.SURFACE_SHOT -> "Fired in place"
			entry.supportsParachute -> "Parachute: ${if (state.parachute) "On" else "Off"}"
			else -> "Dive release"
		}
		tooltipAdder.add(
			Component.literal("$burstText · $chuteText")
				.withStyle { it.withColor(0xAAAAAA) }
		)
		val altText = when (entry.deliveryType) {
			DeliveryType.DIVE -> "Dive Alt: ${DiveBombDelivery.APPROACH_ALTITUDE.toInt()}m"
			DeliveryType.SURFACE_SHOT -> "Countdown: ${SURFACE_SHOT_COUNTDOWN_TICKS / 20} s"
			else -> "Drop Alt: ${state.dropAltitude}m"
		}
		tooltipAdder.add(
			Component.literal(altText)
				.withStyle { it.withColor(0xAAAAAA) }
		)
		tooltipAdder.add(
			Component.literal("Right-click / [${entry.defaultKeyLabel}] to open the map")
				.withStyle { it.withColor(0x666666) }
		)
	}

	override fun use(level: Level, player: Player, hand: InteractionHand): InteractionResultHolder<ItemStack> {
		if (level !is ServerLevel) {
			return InteractionResultHolder.sidedSuccess(player.getItemInHand(hand), level.isClientSide)
		}
		val sp = player as? ServerPlayer ?: return InteractionResultHolder.fail(player.getItemInHand(hand))
		// The target comes from the notebook map only: aiming at the ground used to drop the bomb on the player.
		ServerPlayNetworking.send(sp, OpenTacticalRemotePayload(hand == InteractionHand.OFF_HAND))
		return InteractionResultHolder.sidedSuccess(player.getItemInHand(hand), level.isClientSide)
	}

	companion object {
		/** Countdown before a surface-shot device fires, in ticks (10 s). */
		const val SURFACE_SHOT_COUNTDOWN_TICKS: Int = 200


		private const val REMOTE_TAG_KEY = "realistic_tnt_remote"
		private const val KEY_SELECTED_ID = "selected_id"
		private const val KEY_AIRBURST = "airburst"
		private const val KEY_PARACHUTE = "parachute"
		private const val KEY_SIREN = "siren"
		private const val KEY_POWER_MULT = "power_mult"
		private const val KEY_BURST_HEIGHT = "burst_height"
		private const val KEY_DROP_SPEED = "drop_speed"
		private const val KEY_DROP_ALTITUDE = "drop_altitude"
		private const val KEY_STRIKE_RANGE = "strike_range"
		private const val KEY_COOLDOWN_TICKS = "cooldown_ticks"
		private const val KEY_FORMATION = "formation"
		private const val KEY_CINEMATIC = "cinematic"

		fun readState(stack: ItemStack): TacticalRemoteState {
			val customData = stack.get(DataComponents.CUSTOM_DATA) ?: return TacticalRemoteState()
			val root = customData.copyTag()
			val tag = root.getCompound(REMOTE_TAG_KEY)
			return TacticalRemoteState(
				selectedId = if (tag.contains(KEY_SELECTED_ID)) tag.getString(KEY_SELECTED_ID) else OrdnanceRegistry.MOAB.id,
				airburst = if (tag.contains(KEY_AIRBURST)) tag.getBoolean(KEY_AIRBURST) else true,
				parachute = if (tag.contains(KEY_PARACHUTE)) tag.getBoolean(KEY_PARACHUTE) else true,
				siren = if (tag.contains(KEY_SIREN)) tag.getBoolean(KEY_SIREN) else true,
				powerMult = if (tag.contains(KEY_POWER_MULT)) tag.getFloat(KEY_POWER_MULT) else 1.0f,
				burstHeight = if (tag.contains(KEY_BURST_HEIGHT)) tag.getInt(KEY_BURST_HEIGHT) else 10,
				dropSpeed = if (tag.contains(KEY_DROP_SPEED)) tag.getFloat(KEY_DROP_SPEED) else 1.0f,
				dropAltitude = if (tag.contains(KEY_DROP_ALTITUDE)) tag.getInt(KEY_DROP_ALTITUDE) else OrdnanceSpec.DEFAULT_DROP_ALTITUDE,
				strikeRange = if (tag.contains(KEY_STRIKE_RANGE)) tag.getInt(KEY_STRIKE_RANGE) else OrdnanceSpec.DEFAULT_STRIKE_RANGE,
				cooldownTicks = if (tag.contains(KEY_COOLDOWN_TICKS)) tag.getInt(KEY_COOLDOWN_TICKS) else OrdnanceSpec.DEFAULT_COOLDOWN_TICKS,
				formation = if (tag.contains(KEY_FORMATION)) tag.getInt(KEY_FORMATION) else StrikeFormation.DEFAULT_SIZE,
				cinematic = if (tag.contains(KEY_CINEMATIC)) tag.getBoolean(KEY_CINEMATIC) else true,
			).sanitized()
		}

		fun writeState(stack: ItemStack, state: TacticalRemoteState) {
			val clean = state.sanitized()
			val root = stack.get(DataComponents.CUSTOM_DATA)?.copyTag() ?: CompoundTag()
			val tag = CompoundTag().apply {
				putString(KEY_SELECTED_ID, clean.selectedId)
				putBoolean(KEY_AIRBURST, clean.airburst)
				putBoolean(KEY_PARACHUTE, clean.parachute)
				putBoolean(KEY_SIREN, clean.siren)
				putFloat(KEY_POWER_MULT, clean.powerMult)
				putInt(KEY_BURST_HEIGHT, clean.burstHeight)
				putFloat(KEY_DROP_SPEED, clean.dropSpeed)
				putInt(KEY_DROP_ALTITUDE, clean.dropAltitude)
				putInt(KEY_STRIKE_RANGE, clean.strikeRange)
				putInt(KEY_COOLDOWN_TICKS, clean.cooldownTicks)
				putInt(KEY_FORMATION, clean.formation)
				putBoolean(KEY_CINEMATIC, clean.cinematic)
			}
			root.put(REMOTE_TAG_KEY, tag)
			stack.set(DataComponents.CUSTOM_DATA, CustomData.of(root))
		}

		private fun formatMult(value: Float): String =
			String.format(Locale.ROOT, "%.1f", value)
	}
}
