package dev.realistictnt

import dev.realistictnt.core.BlastConfig
import dev.realistictnt.core.DroneKind
import dev.realistictnt.core.DroneMath
import dev.realistictnt.core.NuclearWinterMath
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.core.UUIDUtil
import net.minecraft.core.component.DataComponents
import net.minecraft.nbt.CompoundTag
import net.minecraft.network.chat.Component
import net.minecraft.network.syncher.EntityDataSerializers
import net.minecraft.network.syncher.SynchedEntityData
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.InteractionHand
import net.minecraft.world.InteractionResult
import net.minecraft.world.damagesource.DamageSource
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.EntityType
import net.minecraft.world.entity.LinearInterpolationHandler
import net.minecraft.world.entity.MoverType
import net.minecraft.world.entity.item.PrimedTnt
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.component.CustomData
import net.minecraft.world.item.context.UseOnContext
import net.minecraft.world.level.Level
import net.minecraft.world.level.entity.EntityTypeTest
import net.minecraft.world.level.storage.ValueInput
import net.minecraft.world.level.storage.ValueOutput
import net.minecraft.world.phys.Vec3
import java.util.UUID
import java.util.function.Predicate

class DroneItem(properties: Properties, val kind: DroneKind) : ChargedItem(properties) {
	override fun useOn(context: UseOnContext): InteractionResult {
		val player = context.player ?: return InteractionResult.FAIL
		if (context.clickedFace != Direction.UP) return InteractionResult.PASS
		val level = context.level as? ServerLevel ?: return InteractionResult.SUCCESS
		val config = BlastConfig.get()
		if (!config.drones || (kind == DroneKind.FPV && !config.kamikazeDrone)) {
			player.sendOverlayMessage(Component.translatable("realistic_tnt.drone.disabled"))
			return InteractionResult.FAIL
		}
		if (!DroneNetworking.canPlace(player)) {
			player.sendOverlayMessage(Component.translatable("realistic_tnt.drone.limit"))
			return InteractionResult.FAIL
		}
		val pos = context.clickedPos.above()
		if (!level.isInWorldBounds(pos) || !level.worldBorder.isWithinBounds(pos) ||
			!player.mayUseItemAt(pos, Direction.UP, context.itemInHand)) return InteractionResult.FAIL
		val drone = DroneEntity(ModContent.DRONE_ENTITY, level)
		drone.setPos(pos.x + 0.5, context.clickLocation.y, pos.z + 0.5)
		drone.yRot = player.yRot
		drone.initialize(player.uuid, kind, context.itemInHand)
		if (!level.noCollision(drone) || !level.isUnobstructed(drone) || !level.addFreshEntity(drone)) {
			return InteractionResult.FAIL
		}
		if (!player.isCreative) context.itemInHand.shrink(1)
		return InteractionResult.SUCCESS
	}
}

class DroneEntity(type: EntityType<DroneEntity>, level: Level) : Entity(type, level) {
	internal var owner: UUID? = null
		private set
	private var pilot: ServerPlayer? = null
	private var capacity = BlastConfig.get().droneBattery * 20
	private var charge = capacity
	private var radioRange = 0
	private var keys = 0
	private var lastInput = 0
	private var nextShare = 0
	private var refresh = true
	private var touching = false
	private val wind = DoubleArray(2)
	private val next = BlockPos.MutableBlockPos()
	// Server-side velocity (blocks/tick) and the velocity wind plus sticks ask for. Reused, never reallocated.
	private val velocity = DoubleArray(3)
	private val target = DoubleArray(3)

	val kind get() = DroneKind.entries[entityData.get(KIND)]
	val kamikaze get() = kind == DroneKind.FPV
	val paint get() = entityData.get(PAINT)
	val wear get() = entityData.get(WEAR)
	val charging get() = entityData.get(CHARGING)
	var rotorPhase = 0f
		private set
	var rotorSpeed = 0f
		private set
	private var attack = false
	private val contacts = ArrayList<Entity>(1)
	private val contact = Predicate<Entity> { it !== this && it.isAlive && !it.isSpectator && it.isPickable }

	internal fun initialize(owner: UUID, kind: DroneKind, stack: ItemStack) {
		this.owner = owner
		entityData.set(KIND, kind.ordinal)
		customName = stack.get(DataComponents.CUSTOM_NAME)
		val data = stack.get(DataComponents.CUSTOM_DATA)?.copyTag() ?: return
		entityData.set(PAINT, data.getIntOr("paint", 0))
		entityData.set(WEAR, data.getIntOr("wear", 0).coerceIn(0, 100))
		restoreBattery(data.getIntOr("capacity", capacity), data.getIntOr("charge", capacity))
	}

	val seconds get() = entityData.get(SECONDS)
	val windSpeed get() = entityData.get(WIND)
	val battery: Int get() = entityData.get(BATTERY)
	val flying: Boolean get() = entityData.get(FLYING)

	override fun defineSynchedData(builder: SynchedEntityData.Builder) {
		builder.define(SECONDS, 0)
		builder.define(WIND, 0)
		builder.define(KIND, 0)
		builder.define(PAINT, 0)
		builder.define(WEAR, 0)
		builder.define(CHARGING, false)
		builder.define(BATTERY, 100)
		builder.define(FLYING, false)
	}

	override fun createInterpolationHandler() = LinearInterpolationHandler.create(this, 2)
	override fun isPickable() = true
	override fun isAttackable() = false
	override fun hurtServer(level: ServerLevel, source: DamageSource, amount: Float) = false

	override fun interact(player: Player, hand: InteractionHand, location: Vec3): InteractionResult {
		val pickup = player.isShiftKeyDown
		val held = player.getItemInHand(hand)
		val service = held.`is`(ModContent.DRONE_BATTERY) || held.`is`(Items.IRON_INGOT) || held.has(DataComponents.DYE)
		if (!pickup && !service && !held.`is`(ModContent.DRONE_CONTROLLER)) return InteractionResult.PASS
		if (player !is ServerPlayer) return InteractionResult.SUCCESS
		if (isRemoved || player.isSpectator || pilot != null || player in DroneNetworking.flights) {
			return InteractionResult.FAIL
		}
		if (pickup || service) {
			if (player.uuid != owner && !player.level().server.playerList.isOp(player.nameAndId())) {
				player.sendOverlayMessage(Component.translatable("realistic_tnt.drone.owner"))
				return InteractionResult.FAIL
			}
			if (!pickup) {
				when {
					held.`is`(ModContent.DRONE_BATTERY) -> {
						val tag = held.get(DataComponents.CUSTOM_DATA)?.copyTag()
						val full = BlastConfig.get().droneBattery * 20
						DroneStation.setCell(held, charge, capacity)
						restoreBattery(tag?.getIntOr("capacity", full) ?: full, tag?.getIntOr("charge", full) ?: full)
						player.inventory.setChanged()
						return InteractionResult.SUCCESS
					}
					held.`is`(Items.IRON_INGOT) -> {
						if (wear == 0) return InteractionResult.FAIL
						entityData.set(WEAR, 0)
					}
					else -> entityData.set(PAINT, held.get(DataComponents.DYE)!!.textureDiffuseColor)
				}
				if (!player.isCreative) held.shrink(1)
				return InteractionResult.SUCCESS
			}
			val stack = ItemStack(ModContent.DRONE_ITEMS.getValue(kind))
			customName?.let { stack.set(DataComponents.CUSTOM_NAME, it) }
			stack.set(DataComponents.CUSTOM_DATA, CustomData.of(CompoundTag().apply {
				putInt("wear", wear)
				putInt("paint", paint)
				putInt("charge", charge)
				putInt("capacity", capacity)
			}))
			player.inventory.placeItemBackInInventory(stack, net.minecraft.util.Prediction.SERVER_ONLY)
			discard()
			return InteractionResult.SUCCESS
		}

		val config = BlastConfig.get()
		if (config.droneAccess != 0 && !authorized(player)) {
			player.sendOverlayMessage(Component.translatable("realistic_tnt.drone.locked"))
			return InteractionResult.FAIL
		}
		val disabled = !config.drones || (kamikaze && !config.kamikazeDrone)
		if (wear >= 100) {
			player.sendOverlayMessage(Component.translatable("realistic_tnt.drone.repair"))
			return InteractionResult.FAIL
		}
		if (disabled || charge <= 0) {
			val key = if (disabled) "disabled" else "empty"
			player.sendOverlayMessage(Component.translatable("realistic_tnt.drone.$key"))
			return InteractionResult.FAIL
		}
		if (kamikaze && !StrikeRules.canLaunch(player)) return InteractionResult.FAIL
		if (player.isPassenger || !ServerPlayNetworking.canSend(player, DroneLink.TYPE)) return InteractionResult.FAIL
		entityData.set(CHARGING, false)
		pilot = player
		DroneNetworking.flights[player] = this
		radioRange = config.droneRange
		lastInput = tickCount
		keys = 0
		touching = false
		attack = false
		refresh = true
		entityData.set(FLYING, true)
		ServerPlayNetworking.send(player, DroneLink(id, radioRange))
		return InteractionResult.SUCCESS
	}

	private fun authorized(player: ServerPlayer): Boolean {
		if (player.uuid == owner || player.level().server.playerList.isOp(player.nameAndId())) return true
		if (BlastConfig.get().droneAccess != 1) return false
		val other = owner?.let { player.level().server.playerList.getPlayer(it) } ?: return false
		return player.isAlliedTo(other)
	}

	internal fun control(input: DroneInput) {
		if (input.id != id || input.keys !in 0..DroneMath.SHARE || !input.yaw.isFinite() || !input.pitch.isFinite()) return
		if (input.keys == DroneMath.RELEASE) return land()
		if (input.keys == DroneMath.SHARE) {
			val player = pilot ?: return
			if (tickCount < nextShare || !BlastConfig.get().droneSharing || player.team == null ||
				player.level() !== level() || !player.isAlive || !DroneMath.inRange(distanceToSqr(player), radioRange)) return
			nextShare = tickCount + 40
			val label = player.scoreboardName + " · " + (customName?.string ?: kind.id)
			val mark = DroneMark(blockX, blockZ, if (paint == 0) kind.paint else paint, label.take(64))
			for (other in player.level().players()) {
				if (other !== player && player.isAlliedTo(other) && ServerPlayNetworking.canSend(other, DroneMark.TYPE))
					ServerPlayNetworking.send(other, mark)
			}
			return
		}
		if (input.keys == DroneMath.ATTACK) {
			attack = kamikaze
			return
		}
		lastInput = tickCount
		xRot = input.pitch.coerceIn(-90f, 90f)
		val heading = input.yaw % 360f
		if (keys != input.keys || yRot != heading) {
			keys = input.keys
			yRot = heading
			refresh = true
		}
	}

	internal fun land(notify: Boolean = true) {
		val player = pilot ?: return
		pilot = null
		DroneNetworking.flights.remove(player)
		entityData.set(FLYING, false)
		if (notify && ServerPlayNetworking.canSend(player, DroneLink.TYPE)) {
			ServerPlayNetworking.send(player, DroneLink(id, 0))
		}
	}

	override fun tick() {
		super.tick()
		val world = level() as? ServerLevel
		if (world == null) {
			rotorSpeed = if (flying) minOf(1.15f, rotorSpeed + 0.12f) else maxOf(0f, rotorSpeed - 0.08f)
			rotorPhase = (rotorPhase + rotorSpeed) % 6.2831855f
			return
		}
		val player = pilot
		if (player != null) {
			if (!player.isAlive || player.isSpectator || player.isPassenger || player.level() !== world ||
				!player.isHolding(ModContent.DRONE_CONTROLLER) || !BlastConfig.get().drones ||
				(BlastConfig.get().droneAccess != 0 && tickCount % 20 == 0 && !authorized(player)) ||
				(kamikaze && !BlastConfig.get().kamikazeDrone) ||
				tickCount - lastInput > 200 || !DroneMath.inRange(distanceToSqr(player), radioRange)) {
				land()
			} else {
				// Stop stale movement promptly, but tolerate a first-frame shader compilation stall.
				if (tickCount - lastInput > 20 && keys != 0) {
					keys = 0
					refresh = true
				}
				val drain = if (world.isRainingAt(blockPosition())) BlastConfig.get().droneRain else 1
				charge = DroneMath.remaining(charge, true, drain)
				val left = (charge + drain * 20 - 1) / (drain * 20)
				if (seconds != left) entityData.set(SECONDS, left)
				updateBattery()
				if (charge == 0) land() else fly(world, player)
			}
		}
		if (isRemoved || pilot != null) return
		// Unpowered or auto-landing: keep the momentum, ease into a steady descent, stop on the ground.
		if (!onGround() || tickCount % 10 == 0) {
			DroneMath.steer(velocity, DESCENT, 0.12, 0.08)
			glide(DESCENT_BOUNCE)
			if (onGround()) velocity.fill(0.0)
		}
		if (tickCount % 20 == 0) {
			next.set(x, y - 0.01, z)
			val docked = onGround() && charge < capacity && world.getBlockState(next).`is`(ModContent.DRONE_STATION)
			if (docked) {
				charge = DroneMath.recharge(charge, capacity, DroneStation.rate(world, next))
				updateBattery()
			}
			entityData.set(CHARGING, docked && charge < capacity)
		}
	}

	private fun fly(world: ServerLevel, player: ServerPlayer) {
		if (attack) return detonate(world, player)
		val cfg = BlastConfig.get()
		if (refresh || tickCount % 10 == 0) {
			refresh = false
			NuclearWinterMath.windAt(world.gameTime.toDouble(), world.getRainLevel(1f), world.getThunderLevel(1f), wind)
			val strength = cfg.droneWind / 100.0
			wind[0] *= strength
			wind[1] *= strength
			val windRate = (kotlin.math.hypot(wind[0], wind[1]) + 0.5).toInt()
			if (windRate != windSpeed) entityData.set(WIND, windRate)
			val speed = kind.speed * cfg.droneSpeed / 100.0
			DroneMath.velocity(keys, yRot, wind, speed)
			target[0] = wind[0]
			target[1] = DroneMath.vertical(keys) * speed
			target[2] = wind[1]
		}
		// Sticks set a target velocity; the motors chase it with limited thrust, so the drone builds up speed
		// and coasts to a stop according to the inertia setting.
		val response = (if (keys == 0) 100 - cfg.droneInertia else cfg.droneAccel) / 100.0
		DroneMath.steer(velocity, target, response, DroneMath.THRUST * kind.agility)
		next.set(x + velocity[0], y + velocity[1], z + velocity[2])
		if (!world.isInWorldBounds(next) || !world.worldBorder.isWithinBounds(next) ||
			!world.isPositionEntityTicking(next)) return land()
		val impact = glide(FLIGHT_BOUNCE)
		if (!DroneMath.inRange(distanceToSqr(player), radioRange)) return land()
		val collision = horizontalCollision || verticalCollision
		if (!kamikaze && BlastConfig.get().droneDamage && collision && !touching && impact > 0.3) {
			entityData.set(WEAR, minOf(100, wear + 10))
			if (wear >= 100) return land()
		}
		touching = collision
		if (kamikaze) {
			world.getEntities(ALL_ENTITIES, boundingBox, contact, contacts, 1)
			val hit = contacts.isNotEmpty()
			contacts.clear()
			// Impact fuse: a real hit or a body, not a gentle touchdown.
			if (impact > 0.08 || hit) detonate(world, player)
		}
	}

	private fun detonate(world: ServerLevel, player: ServerPlayer) {
		land()
		discard()
		if (!StrikeRules.tryStrike(player)) return
		val tier = BlastConfig.get().dronePayloadTier.toLong()
		val block = ModContent.VALUED_BLOCKS.first { it.worth == tier }
		val primed = PrimedTnt(world, x, y, z, player)
		primed.deltaMovement = Vec3.ZERO
		primed.fuse = 0
		if (block.spawnPrimed(world, primed)) StrikeRules.noteStrike(player)
	}

	/**
	 * Moves by [velocity] and keeps only what the world allowed, with a small rebound off whatever stopped it.
	 * Returns the speed lost in the hit (blocks/tick), zero when nothing was hit.
	 */
	private fun glide(restitution: Double): Double {
		val x0 = x
		val y0 = y
		val z0 = z
		move(MoverType.SELF, Vec3(velocity[0], velocity[1], velocity[2]))
		if (!horizontalCollision && !verticalCollision) return 0.0
		val mx = x - x0
		val my = y - y0
		val mz = z - z0
		val lost = kotlin.math.sqrt((velocity[0] - mx).let { it * it } + (velocity[1] - my).let { it * it } + (velocity[2] - mz).let { it * it })
		velocity[0] = DroneMath.rebound(velocity[0], mx, restitution)
		// Floors and ceilings absorb the hit: no pogo on landing.
		velocity[1] = if (verticalCollision) 0.0 else velocity[1]
		velocity[2] = DroneMath.rebound(velocity[2], mz, restitution)
		return lost
	}

	private fun updateBattery() {
		val percent = (charge * 100 + capacity - 1) / capacity
		if (percent != battery) entityData.set(BATTERY, percent)
	}

	override fun addAdditionalSaveData(output: ValueOutput) {
		owner?.let { output.store("owner", UUIDUtil.CODEC, it) }
		output.putString("model", kind.id)
		output.putInt("paint", paint)
		output.putInt("wear", wear)
		output.putInt("charge", charge)
		output.putInt("capacity", capacity)
	}

	override fun readAdditionalSaveData(input: ValueInput) {
		owner = input.read("owner", UUIDUtil.CODEC).orElse(null)
		val legacy = if (input.getBooleanOr("kamikaze", false)) DroneKind.FPV else DroneKind.SCOUT
		entityData.set(KIND, DroneKind.fromId(input.getStringOr("model", legacy.id)).ordinal)
		entityData.set(PAINT, input.getIntOr("paint", 0))
		entityData.set(WEAR, input.getIntOr("wear", 0).coerceIn(0, 100))
		restoreBattery(input.getIntOr("capacity", capacity), input.getIntOr("charge", capacity))
	}

	private fun restoreBattery(savedCapacity: Int, savedCharge: Int) {
		capacity = savedCapacity.coerceIn(1, 36000)
		charge = savedCharge.coerceIn(0, capacity)
		updateBattery()
	}

	companion object {
		private val ALL_ENTITIES = EntityTypeTest.forClass<Entity, Entity>(Entity::class.java)
		private val SECONDS = SynchedEntityData.defineId(DroneEntity::class.java, EntityDataSerializers.INT)
		private val WIND = SynchedEntityData.defineId(DroneEntity::class.java, EntityDataSerializers.INT)
		private val KIND = SynchedEntityData.defineId(DroneEntity::class.java, EntityDataSerializers.INT)
		private val PAINT = SynchedEntityData.defineId(DroneEntity::class.java, EntityDataSerializers.INT)
		private val WEAR = SynchedEntityData.defineId(DroneEntity::class.java, EntityDataSerializers.INT)
		private val CHARGING = SynchedEntityData.defineId(DroneEntity::class.java, EntityDataSerializers.BOOLEAN)
		private val BATTERY = SynchedEntityData.defineId(DroneEntity::class.java, EntityDataSerializers.INT)
		private val FLYING = SynchedEntityData.defineId(DroneEntity::class.java, EntityDataSerializers.BOOLEAN)
		private val DESCENT = doubleArrayOf(0.0, -0.32, 0.0)
		private const val FLIGHT_BOUNCE = 0.3
		private const val DESCENT_BOUNCE = 0.15
	}
}
