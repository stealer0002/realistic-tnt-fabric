package dev.realistictnt

import dev.realistictnt.core.BlastMath
import dev.realistictnt.core.OrdnanceRegistry
import dev.realistictnt.core.OrdnanceSpec
import dev.realistictnt.core.TacticalRemoteState
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking
import net.minecraft.core.component.DataComponents
import net.minecraft.nbt.CompoundTag
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.world.InteractionHand
import net.minecraft.world.InteractionResult
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.TooltipFlag
import net.minecraft.world.item.component.CustomData
import net.minecraft.world.item.component.TooltipDisplay
import net.minecraft.world.level.Level
import net.minecraft.world.phys.HitResult
import java.util.Locale
import java.util.function.Consumer
import kotlin.math.floor
import kotlin.math.sqrt

class TacticalRemoteItem(properties: Properties) : Item(properties) {

	@Suppress("OVERRIDE_DEPRECATION")
	override fun appendHoverText(
		stack: ItemStack,
		context: TooltipContext,
		tooltipDisplay: TooltipDisplay,
		tooltipAdder: Consumer<Component>,
		flag: TooltipFlag,
	) {
		val state = readState(stack)
		val entry = state.selectedEntry()
		tooltipAdder.accept(
			Component.literal("Ordnance: ${entry.code} ${entry.displayName}")
				.withStyle { it.withColor(0xFFAA00) }
		)
		tooltipAdder.accept(
			Component.literal("Power: ${formatMult(state.powerMult)}x (${BlastMath.formatYield(state.effectiveYield())})")
				.withStyle { it.withColor(0x55FF55) }
		)
		// Every strike airbursts at the real MOAB fuze height; the old burst-height setting no longer applies.
		val airburstText = "${OrdnanceSpec.MOAB_BURST_HEIGHT} m above ground (Ivy Mike fuze)"
		tooltipAdder.accept(
			Component.literal("Airburst: $airburstText · Parachute: ${if (state.parachute) "On" else "Off"}")
				.withStyle { it.withColor(0xAAAAAA) }
		)
		tooltipAdder.accept(
			Component.literal("Drop Alt: ${state.dropAltitude}m · Range: ${state.strikeRange}m")
				.withStyle { it.withColor(0xAAAAAA) }
		)
		tooltipAdder.accept(
			Component.literal("Shift+Click / [${entry.defaultKeyLabel}] to configure or launch")
				.withStyle { it.withColor(0x666666) }
		)
	}

	override fun use(level: Level, player: Player, hand: InteractionHand): InteractionResult {
		val stack = player.getItemInHand(hand)
		if (level !is ServerLevel) {
			return InteractionResult.SUCCESS
		}
		val sp = player as? ServerPlayer ?: return InteractionResult.FAIL
		if (player.isShiftKeyDown) {
			ServerPlayNetworking.send(sp, OpenTacticalRemotePayload(hand == InteractionHand.OFF_HAND))
			return InteractionResult.SUCCESS
		}
		return if (fireStrike(sp, stack)) InteractionResult.SUCCESS else InteractionResult.FAIL
	}

	companion object {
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

		fun readState(stack: ItemStack): TacticalRemoteState {
			val customData = stack.get(DataComponents.CUSTOM_DATA) ?: return TacticalRemoteState()
			val root = customData.copyTag()
			val tag = root.getCompound(REMOTE_TAG_KEY).orElse(null) ?: return TacticalRemoteState()
			return TacticalRemoteState(
				selectedId = tag.getStringOr(KEY_SELECTED_ID, OrdnanceRegistry.MOAB.id),
				airburst = tag.getBooleanOr(KEY_AIRBURST, true),
				parachute = tag.getBooleanOr(KEY_PARACHUTE, true),
				siren = tag.getBooleanOr(KEY_SIREN, true),
				powerMult = tag.getFloatOr(KEY_POWER_MULT, 1.0f),
				burstHeight = tag.getIntOr(KEY_BURST_HEIGHT, 10),
				dropSpeed = tag.getFloatOr(KEY_DROP_SPEED, 1.0f),
				dropAltitude = tag.getIntOr(KEY_DROP_ALTITUDE, OrdnanceSpec.DEFAULT_DROP_ALTITUDE),
				strikeRange = tag.getIntOr(KEY_STRIKE_RANGE, OrdnanceSpec.DEFAULT_STRIKE_RANGE),
				cooldownTicks = tag.getIntOr(KEY_COOLDOWN_TICKS, OrdnanceSpec.DEFAULT_COOLDOWN_TICKS),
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
			}
			root.put(REMOTE_TAG_KEY, tag)
			stack.set(DataComponents.CUSTOM_DATA, CustomData.of(root))
		}

		fun fireStrike(player: ServerPlayer, stack: ItemStack): Boolean {
			if (player.cooldowns.isOnCooldown(stack)) {
				return false
			}
			val state = readState(stack).sanitized()
			val level = player.level()
			val hit = player.pick(state.strikeRange.toDouble(), 0.0f, true)
			if (hit.type == HitResult.Type.MISS) {
				player.sendOverlayMessage(
					Component.literal("No target in range (max ${state.strikeRange}m)")
						.withStyle { it.withColor(0xFF5555) }
				)
				level.playSound(null, player.x, player.y, player.z, SoundEvents.UI_BUTTON_CLICK.value(), SoundSource.PLAYERS, 0.6f, 0.6f)
				return false
			}

			val target = hit.location
			val chunkX = floor(target.x).toInt() shr 4
			val chunkZ = floor(target.z).toInt() shr 4
			if (level.chunkSource.getChunkNow(chunkX, chunkZ) == null) {
				player.sendOverlayMessage(
					Component.literal("Target chunk is not loaded")
						.withStyle { it.withColor(0xFF5555) }
				)
				return false
			}

			val entry = state.selectedEntry()
			val minY = (level.minY + 4).toDouble()
			val maxY = (level.maxY - 4).toDouble().coerceAtLeast(minY)
			val planeY = (target.y + state.dropAltitude.toDouble()).coerceIn(minY, maxY)

			// The MC-130 flies the player's horizontal line of fire toward the target.
			var hx = target.x - player.x
			var hz = target.z - player.z
			var len = sqrt(hx * hx + hz * hz)
			if (len < 2.0) {
				val look = player.lookAngle
				hx = look.x
				hz = look.z
				len = sqrt(hx * hx + hz * hz)
			}
			if (len < 1.0e-6) {
				hx = 1.0
				hz = 0.0
				len = 1.0
			}
			hx /= len
			hz /= len

			val startX = CargoPlaneEntity.startX(target.x, hx)
			val startZ = CargoPlaneEntity.startZ(target.z, hz)
			// Load the start chunk synchronously so the plane is added to a live chunk.
			level.getChunk(floor(startX).toInt() shr 4, floor(startZ).toInt() shr 4)

			val plane = CargoPlaneEntity(ModContent.CARGO_PLANE_ENTITY, level).apply {
				setPos(startX, planeY, startZ)
				launch(
					hx = hx,
					hz = hz,
					targetX = target.x,
					targetZ = target.z,
					ordnanceId = entry.id,
					siren = state.siren,
					parachute = state.parachute,
					dropSpeed = state.dropSpeed,
					powerMult = state.powerMult,
				)
			}
			if (!level.addFreshEntity(plane)) {
				return false
			}
			// Siren at the target ground point too, so people there hear it even if the bomb is very high.
			if (state.siren) {
				level.playSound(null, target.x, target.y, target.z, ModSoundEvents.MOAB_SIREN, SoundSource.HOSTILE, 1.0f, 1.0f)
			}

			if (state.cooldownTicks > 0) {
				player.cooldowns.addCooldown(stack, state.cooldownTicks)
			}
			level.playSound(
				null,
				player.x,
				player.y,
				player.z,
				SoundEvents.BEACON_ACTIVATE,
				SoundSource.PLAYERS,
				0.85f,
				1.4f,
			)
			// Every strike is a ground blast; the airburst/burstHeight settings are ignored.
			val modeLabel = "Ground blast"
			player.sendOverlayMessage(
				Component.literal(
					"${entry.code} ${entry.displayName} inbound (${target.x.toInt()}, ${target.y.toInt()}, ${target.z.toInt()}) · $modeLabel · ${formatMult(state.powerMult)}x"
				).withStyle { it.withColor(0xFFAA00) }
			)
			return true
		}

		private fun formatMult(value: Float): String =
			String.format(Locale.ROOT, "%.1f", value)
	}
}
