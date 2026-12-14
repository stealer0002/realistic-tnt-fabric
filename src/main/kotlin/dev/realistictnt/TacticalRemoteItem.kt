package dev.realistictnt

import dev.realistictnt.core.BlastMath
import dev.realistictnt.core.BlastPerfProfiler
import dev.realistictnt.core.CinematicPlanner
import dev.realistictnt.core.CinematicShots
import dev.realistictnt.core.V3
import dev.realistictnt.core.DeliveryType
import dev.realistictnt.core.DetonationMode
import dev.realistictnt.core.DiveBombDelivery
import dev.realistictnt.core.OrdnanceRegistry
import dev.realistictnt.core.OrdnanceSpec
import dev.realistictnt.core.TacticalRemoteState
import dev.realistictnt.core.Int2
import dev.realistictnt.core.Int3
import dev.realistictnt.core.StrikeFormation
import dev.realistictnt.core.StrikeTargeting
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking
import net.minecraft.core.component.DataComponents
import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.Tag
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.world.InteractionHand
import net.minecraft.world.InteractionResultHolder
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.TooltipFlag
import net.minecraft.world.item.component.CustomData
import net.minecraft.world.level.Level
import net.minecraft.world.level.levelgen.Heightmap
import net.minecraft.world.phys.Vec3
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.sqrt

class TacticalRemoteItem(properties: Properties) : Item(properties) {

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
			Component.literal("Right-click / [${entry.defaultKeyLabel}] to open the map and launch")
				.withStyle { it.withColor(0x666666) }
		)
	}

	override fun use(level: Level, player: Player, hand: InteractionHand): InteractionResultHolder<ItemStack> {
		val stack = player.getItemInHand(hand)
		if (level !is ServerLevel) {
			return InteractionResultHolder.sidedSuccess(stack, level.isClientSide)
		}
		val sp = player as? ServerPlayer ?: return InteractionResultHolder.fail(stack)
		// The target comes from the notebook map only: aiming at the ground used to drop the bomb on the player.
		ServerPlayNetworking.send(sp, OpenTacticalRemotePayload(hand == InteractionHand.OFF_HAND))
		return InteractionResultHolder.sidedSuccess(stack, level.isClientSide)
	}

	companion object {
		/** Countdown before a surface-shot device fires, in ticks (10 s). */
		const val SURFACE_SHOT_COUNTDOWN_TICKS: Int = 200

		/** Chunk radius around ground zero that keeps simulating during a strike (falling bomb, debris). */
		private const val SIMULATED_CORE_CHUNKS: Int = 3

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
			if (!root.contains(REMOTE_TAG_KEY, Tag.TAG_COMPOUND.toInt())) return TacticalRemoteState()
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

		/**
		 * Calls the strike onto the map target (targetX, targetZ) in the player's dimension. The caller has
		 * checked the coordinates; this checks the world border, loads the target chunk and finds the
		 * surface itself. There is no range limit: the aircraft comes from afar.
		 */
		fun fireStrike(player: ServerPlayer, stack: ItemStack, targetX: Double, targetZ: Double): Boolean {
			if (!StrikeChunkHolds.canLaunch(player.uuid) || player.cooldowns.isOnCooldown(stack.item)) {
				return false
			}
			if (!StrikeRules.tryStrike(player)) return false
			val state = readState(stack).sanitized()
			// Bomb check first: no point loading (or generating) a far target chunk for a strike that cannot fly.
			val entry = state.selectedEntry()
			val bombs = if (entry.deliveryType == DeliveryType.DIVE) StrikeFormation.sanitize(state.formation) else 1
			if (!StrikeRules.hasBombs(player, entry.blockId, entry.displayName, bombs)) return false
			val level = player.serverLevel()
			if (!StrikeTargeting.coordsValid(targetX, targetZ) || !level.worldBorder.isWithinBounds(targetX, targetZ)) {
				player.displayClientMessage(
					Component.literal("Target is outside the world border")
						.withStyle { it.withColor(0xFF5555) },
					true,
				)
				level.playSound(null, player.x, player.y, player.z, SoundEvents.UI_BUTTON_CLICK.value(), SoundSource.PLAYERS, 0.6f, 0.6f)
				return false
			}
			val bx = floor(targetX).toInt()
			val bz = floor(targetZ).toInt()
			level.getChunk(bx shr 4, bz shr 4)
			val target = Vec3(bx + 0.5, level.getHeight(Heightmap.Types.MOTION_BLOCKING, bx, bz).toDouble(), bz + 0.5)

			// Where the aircraft starts, so its path to the target can be held loaded.
			var pathX = target.x
			var pathZ = target.z

			// The aircraft flies the player's horizontal line of fire toward the target.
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

			val aircraft: List<Entity> = when (entry.deliveryType) {
				DeliveryType.CARGO_DROP -> {
					val minY = (level.minBuildHeight + 4).toDouble()
					val maxY = (level.maxBuildHeight - 1 - 4).toDouble().coerceAtLeast(minY)
					val planeY = (target.y + state.dropAltitude.toDouble()).coerceIn(minY, maxY)
					val startX = CargoPlaneEntity.startX(target.x, hx)
					val startZ = CargoPlaneEntity.startZ(target.z, hz)
					pathX = startX
					pathZ = startZ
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
					listOf(plane)
				}
				DeliveryType.BOMBER_DROP -> {
					val start = Tu16BomberEntity.computeFlightStart(
						targetX = target.x,
						targetY = target.y,
						targetZ = target.z,
						hx = hx,
						hz = hz,
						dropAltitude = state.dropAltitude,
						parachute = state.parachute,
						dropSpeed = state.dropSpeed,
						minBuildY = level.minBuildHeight,
						maxBuildY = level.maxBuildHeight - 1,
						entry = entry,
					)
					pathX = start.startX
					pathZ = start.startZ
					level.getChunk(floor(start.startX).toInt() shr 4, floor(start.startZ).toInt() shr 4)
					val bomber = (
						if (entry.id == OrdnanceRegistry.MK16.id) {
							B36BomberEntity(ModContent.B36_ENTITY, level)
						} else {
							Tu16BomberEntity(ModContent.TU16_ENTITY, level)
						}
					).apply {
						setPos(start.startX, start.startY, start.startZ)
						launch(
							hx = hx,
							hz = hz,
							targetX = target.x,
							targetY = target.y,
							targetZ = target.z,
							siren = state.siren,
							parachute = state.parachute,
							dropSpeed = state.dropSpeed,
							powerMult = state.powerMult,
						)
					}
					listOf(bomber)
				}
				DeliveryType.SURFACE_SHOT -> {
					// No aircraft: the device appears on the target, as if emplaced in its shot cab, and is
					// fired remotely after a countdown (Ivy Mike was fired from a ship 50 km away).
					val yaw = (Math.toDegrees(kotlin.math.atan2(-hx, hz))).toFloat()
					val device = MoabEntity(level, target.x, target.y, target.z).apply {
						ordnanceId = entry.id
						siren = false
						setAerial(false)
						setParachute(false)
						setFuse(SURFACE_SHOT_COUNTDOWN_TICKS)
						setPowerMult(state.powerMult)
						setBombYaw(yaw)
						launcher = player.uuid
					}
					listOf(device)
				}
				DeliveryType.DIVE -> {
					val leadPlan = DiveBombDelivery.divePlan(
						targetX = target.x,
						targetY = target.y,
						targetZ = target.z,
						hx = hx,
						hz = hz,
						maxBuildY = (level.maxBuildHeight - 1).toDouble(),
					)
					val count = StrikeFormation.sanitize(state.formation)
					val rear = StrikeFormation.slot(count - 1).back
					pathX = leadPlan.startX - leadPlan.hx * rear
					pathZ = leadPlan.startZ - leadPlan.hz * rear
					// The echelon flies behind and beside the leader; each aircraft dives onto its own dispersed aim point.
					List(count) { index ->
						val off = DiveBombDelivery.formationAimOffset(index, count)
						val aimX = target.x + hx * off.fwd - hz * off.right
						val aimZ = target.z + hz * off.fwd + hx * off.right
						val abx = floor(aimX).toInt()
						val abz = floor(aimZ).toInt()
						if (level.chunkSource.getChunkNow(abx shr 4, abz shr 4) == null) {
							level.getChunk(abx shr 4, abz shr 4)
						}
						val aimY = level.getHeight(Heightmap.Types.MOTION_BLOCKING, abx, abz).toDouble()
						val planePlan = DiveBombDelivery.divePlan(
							targetX = aimX,
							targetY = aimY,
							targetZ = aimZ,
							hx = hx,
							hz = hz,
							maxBuildY = (level.maxBuildHeight - 1).toDouble(),
						)
						val slot = StrikeFormation.slot(index)
						val sx = leadPlan.startX - hx * slot.back - hz * slot.side
						val sz = leadPlan.startZ - hz * slot.back + hx * slot.side
						val sy = planePlan.approachY
						val sideForPlan = (sx - planePlan.diveStartX) * (-planePlan.hz) + (sz - planePlan.diveStartZ) * planePlan.hx
						val scx = floor(sx).toInt() shr 4
						val scz = floor(sz).toInt() shr 4
						if (level.chunkSource.getChunkNow(scx, scz) == null) {
							level.getChunk(scx, scz)
						}
						StukaEntity(ModContent.JU87_ENTITY, level).apply {
							setPos(sx, sy, sz)
							launch(
								divePlan = planePlan,
								siren = state.siren,
								powerMult = state.powerMult,
								slotIndex = index,
								side = sideForPlan,
							)
						}
					}
				}
			}
			val flying = aircraft.filter { plane ->
				level.addFreshEntity(plane).also { if (!it) plane.discard() }
			}
			if (flying.isEmpty() || flying.size != aircraft.size) {
				flying.forEach { it.discard() }
				return false
			}
			StrikeRules.noteStrike(player)
			StrikeRules.takeBombs(player, entry.blockId, bombs)
			if (ServerPlayNetworking.canSend(player, StrikeLaunchedPayload.TYPE)) {
				ServerPlayNetworking.send(player, StrikeLaunchedPayload(bx, bz))
			}
			// Keep the bomb's path and the blast area ticking until the blast is over (HOLD_CHUNKS sized).
			var diveStartX = pathX
			var diveStartZ = pathZ
			val diveAimChunks = if (entry.deliveryType == DeliveryType.DIVE) {
				val count = StrikeFormation.sanitize(state.formation)
				val lead = DiveBombDelivery.divePlan(target.x, target.y, target.z, hx, hz, (level.maxBuildHeight - 1).toDouble())
				diveStartX = lead.diveStartX
				diveStartZ = lead.diveStartZ
				val chunks = LinkedHashSet<Int2>()
				for (i in 0 until count) {
					val off = DiveBombDelivery.formationAimOffset(i, count)
					val aimX = target.x + hx * off.fwd - hz * off.right
					val aimZ = target.z + hz * off.fwd + hx * off.right
					chunks.add(Int2(floor(aimX).toInt() shr 4, floor(aimZ).toInt() shr 4))
				}
				chunks
			} else {
				emptySet()
			}
			val hold = BlastPerfProfiler.measureAuto(BlastPerfProfiler.Stage.TICKETS) {
				val holdChunks = if (entry.deliveryType == DeliveryType.DIVE) {
					LinkedHashSet(StrikeTargeting.chunkPath(diveStartX, diveStartZ, target.x, target.z, pad = 0))
				} else {
					LinkedHashSet(StrikeTargeting.chunkPath(pathX, pathZ, target.x, target.z))
				}
				holdChunks.addAll(diveAimChunks)
				// Only the flight path and the ground zero simulate; the rest of the blast area is just kept loaded.
				val area = ArrayList<Int2>()
				for (c in BlastMath.holdArea(Int3(bx, target.y.toInt(), bz), emptyList(), state.effectiveYield().toLong())) {
					val near = abs(c.x - (bx shr 4)) <= SIMULATED_CORE_CHUNKS && abs(c.z - (bz shr 4)) <= SIMULATED_CORE_CHUNKS
					if (near) holdChunks.add(c) else if (c !in holdChunks) area.add(c)
				}
				StrikeChunkHolds.hold(level, holdChunks.toList(), player.uuid, flying, area)
			}
			if (state.cinematic) {
				val burst = if (entry.detonationMode == DetonationMode.AIRBURST) {
					entry.effectiveBurstHeight(target.y, (level.maxBuildHeight - 1).toDouble())
				} else {
					0.0
				}
				val plan = CinematicPlanner.plan(
					id = if (entry.deliveryType == DeliveryType.SURFACE_SHOT) CinematicShots.SURFACE else entry.id,
					target = V3(target.x, target.y, target.z),
					hx = hx,
					hz = hz,
					size = BlastMath.visualSize(state.effectiveYield()).toDouble(),
					burstHeight = burst,
					formation = state.formation,
					viewChunks = CinematicSessions.viewChunks(player),
				)
				CinematicSessions.start(player, level, plan, hold)
			}
			// Warning siren at the target ground point when configured for this ordnance (MOAB/RDS-37/Trocano).
			if (state.siren && entry.sounds.warningSirenSoundId != null) {
				level.playSound(null, target.x, target.y, target.z, ModSoundEvents.MOAB_SIREN, SoundSource.HOSTILE, 1.0f, 1.0f)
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
			val modeLabel = when (entry.detonationMode) {
				DetonationMode.CONTACT -> if (entry.deliveryType == DeliveryType.SURFACE_SHOT) "Surface burst" else "Contact"
				DetonationMode.AIRBURST -> if (entry.burstHeight > 10.0) {
					"Airburst ${entry.effectiveBurstHeight(target.y, (level.maxBuildHeight - 1).toDouble()).toInt()}m"
				} else {
					"Airburst ${entry.burstHeight}m"
				}
			}
			player.displayClientMessage(
				Component.literal(
					"${entry.code} ${entry.displayName} ${if (entry.deliveryType == DeliveryType.SURFACE_SHOT) "armed, firing in ${SURFACE_SHOT_COUNTDOWN_TICKS / 20} s" else "inbound"} (${target.x.toInt()}, ${target.y.toInt()}, ${target.z.toInt()}) · $modeLabel · ${BlastMath.formatYield(state.effectiveYield())} (${formatMult(state.powerMult)}x)"
				).withStyle { it.withColor(0xFFAA00) },
				true,
			)
			return true
		}

		private fun formatMult(value: Float): String =
			String.format(Locale.ROOT, "%.1f", value)
	}
}
