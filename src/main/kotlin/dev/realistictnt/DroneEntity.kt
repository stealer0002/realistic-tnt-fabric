package dev.realistictnt

import dev.realistictnt.core.BlastConfig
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
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.component.CustomData
import net.minecraft.world.item.context.UseOnContext
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.entity.EntityTypeTest
import net.minecraft.world.level.storage.ValueInput
import net.minecraft.world.level.storage.ValueOutput
import net.minecraft.world.phys.Vec3
import java.util.UUID
import java.util.function.Predicate

class DroneItem(properties: Properties, private val kamikaze: Boolean = false) : Item(properties) {
	override fun useOn(context: UseOnContext): InteractionResult {
		val player = context.player ?: return InteractionResult.FAIL
		if (context.clickedFace != Direction.UP) return InteractionResult.PASS
		val level = context.level as? ServerLevel ?: return InteractionResult.SUCCESS
		val config = BlastConfig.get()
		if (!config.drones || (kamikaze && !config.kamikazeDrone)) {
			player.sendOverlayMessage(Component.translatable("realistic_tnt.drone.disabled"))
			return InteractionResult.FAIL
		}
		val pos = context.clickedPos.above()
		if (!level.isInWorldBounds(pos) || !level.worldBorder.isWithinBounds(pos) ||
			!player.mayUseItemAt(pos, Direction.UP, context.itemInHand)) return InteractionResult.FAIL
		val drone = DroneEntity(ModContent.DRONE_ENTITY, level)
		drone.setPos(pos.x + 0.5, context.clickLocation.y, pos.z + 0.5)
		drone.yRot = player.yRot
		drone.initialize(player.uuid, kamikaze, context.itemInHand)
		if (!level.noCollision(drone) || !level.isUnobstructed(drone) || !level.addFreshEntity(drone)) {
			return InteractionResult.FAIL
		}
		if (!player.isCreative) context.itemInHand.shrink(1)
		return InteractionResult.SUCCESS
	}
}

class DroneEntity(type: EntityType<DroneEntity>, level: Level) : Entity(type, level) {
	private var owner: UUID? = null
	private var pilot: ServerPlayer? = null
	private var capacity = BlastConfig.get().droneBattery * 20
	private var charge = capacity
	private var radioRange = 0
	private var keys = 0
	private var lastInput = 0
	private var refresh = true
	private val wind = DoubleArray(2)
	private val next = BlockPos.MutableBlockPos()
	private var motion = Vec3.ZERO

	val kamikaze: Boolean get() = entityData.get(KAMIKAZE)
	private var attack = false
	private val contacts = ArrayList<Entity>(1)
	private val contact = Predicate<Entity> { it !== this && it.isAlive && !it.isSpectator && it.isPickable }

	internal fun initialize(owner: UUID, kamikaze: Boolean, stack: ItemStack) {
		this.owner = owner
		entityData.set(KAMIKAZE, kamikaze)
		val data = stack.get(DataComponents.CUSTOM_DATA)?.copyTag() ?: return
		restoreBattery(data.getIntOr("capacity", capacity), data.getIntOr("charge", capacity))
	}

	val battery: Int get() = entityData.get(BATTERY)
	val flying: Boolean get() = entityData.get(FLYING)

	override fun defineSynchedData(builder: SynchedEntityData.Builder) {
		builder.define(KAMIKAZE, false)
		builder.define(BATTERY, 100)
		builder.define(FLYING, false)
	}

	override fun createInterpolationHandler() = LinearInterpolationHandler.create(this, 2)
	override fun isPickable() = true
	override fun isAttackable() = false
	override fun hurtServer(level: ServerLevel, source: DamageSource, amount: Float) = false

	override fun interact(player: Player, hand: InteractionHand, location: Vec3): InteractionResult {
		val pickup = player.isShiftKeyDown
		if (!pickup && !player.getItemInHand(hand).`is`(ModContent.DRONE_CONTROLLER)) return InteractionResult.PASS
		if (player !is ServerPlayer) return InteractionResult.SUCCESS
		if (isRemoved || player.isSpectator || pilot != null || player in DroneNetworking.flights) {
			return InteractionResult.FAIL
		}
		if (pickup) {
			if (player.uuid != owner && !player.level().server.playerList.isOp(player.nameAndId())) {
				player.sendOverlayMessage(Component.translatable("realistic_tnt.drone.owner"))
				return InteractionResult.FAIL
			}
			val stack = ItemStack(if (kamikaze) ModContent.KAMIKAZE_DRONE else ModContent.DRONE)
			stack.set(DataComponents.CUSTOM_DATA, CustomData.of(CompoundTag().apply {
				putInt("charge", charge)
				putInt("capacity", capacity)
			}))
			if (!player.inventory.add(stack)) Block.popResource(level(), blockPosition(), stack)
			discard()
			return InteractionResult.SUCCESS
		}

		val config = BlastConfig.get()
		val disabled = !config.drones || (kamikaze && !config.kamikazeDrone)
		if (disabled || charge <= 0) {
			val key = if (disabled) "disabled" else "empty"
			player.sendOverlayMessage(Component.translatable("realistic_tnt.drone.$key"))
			return InteractionResult.FAIL
		}
		if (kamikaze && !StrikeRules.canLaunch(player)) return InteractionResult.FAIL
		if (player.isPassenger || !ServerPlayNetworking.canSend(player, DroneLink.TYPE)) return InteractionResult.FAIL
		pilot = player
		DroneNetworking.flights[player] = this
		radioRange = config.droneRange
		lastInput = tickCount
		keys = 0
		attack = false
		refresh = true
		entityData.set(FLYING, true)
		ServerPlayNetworking.send(player, DroneLink(id, radioRange))
		return InteractionResult.SUCCESS
	}

	internal fun control(input: DroneInput) {
		if (input.id != id || input.keys !in 0..DroneMath.ATTACK || !input.yaw.isFinite()) return
		if (input.keys == DroneMath.RELEASE) return land()
		if (input.keys == DroneMath.ATTACK) {
			attack = kamikaze
			return
		}
		lastInput = tickCount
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
		val world = level() as? ServerLevel ?: return
		val player = pilot
		if (player != null) {
			if (!player.isAlive || player.isSpectator || player.isPassenger || player.level() !== world ||
				!player.isHolding(ModContent.DRONE_CONTROLLER) || !BlastConfig.get().drones ||
				(kamikaze && !BlastConfig.get().kamikazeDrone) ||
				tickCount - lastInput > 200 || !DroneMath.inRange(distanceToSqr(player), radioRange)) {
				land()
			} else {
				// Stop stale movement promptly, but tolerate a first-frame shader compilation stall.
				if (tickCount - lastInput > 20 && keys != 0) {
					keys = 0
					refresh = true
				}
				charge = DroneMath.remaining(charge, world.isRainingAt(blockPosition()))
				updateBattery()
				if (charge == 0) land() else fly(world, player)
			}
		}
		if (!isRemoved && pilot == null && (!onGround() || tickCount % 10 == 0)) move(MoverType.SELF, DESCENT)
	}

	private fun fly(world: ServerLevel, player: ServerPlayer) {
		if (attack) return detonate(world, player)
		// Reuse the immutable Minecraft motion vector until the controls or wind sample change.
		if (refresh || tickCount % 10 == 0) {
			refresh = false
			NuclearWinterMath.windAt(world.gameTime.toDouble(), world.getRainLevel(1f), world.getThunderLevel(1f), wind)
			DroneMath.velocity(keys, yRot, wind)
			motion = Vec3(wind[0], DroneMath.vertical(keys), wind[1])
		}
		next.set(x + motion.x, y + motion.y, z + motion.z)
		if (!world.isInWorldBounds(next) || !world.worldBorder.isWithinBounds(next) ||
			!world.isPositionEntityTicking(next)) return land()
		move(MoverType.SELF, motion)
		if (!DroneMath.inRange(distanceToSqr(player), radioRange)) return land()
		if (kamikaze) {
			world.getEntities(ALL_ENTITIES, boundingBox, contact, contacts, 1)
			val hit = contacts.isNotEmpty()
			contacts.clear()
			if (horizontalCollision || verticalCollision || hit) detonate(world, player)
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

	private fun updateBattery() {
		val percent = (charge * 100 + capacity - 1) / capacity
		if (percent != battery) entityData.set(BATTERY, percent)
	}

	override fun addAdditionalSaveData(output: ValueOutput) {
		owner?.let { output.store("owner", UUIDUtil.CODEC, it) }
		output.putBoolean("kamikaze", kamikaze)
		output.putInt("charge", charge)
		output.putInt("capacity", capacity)
	}

	override fun readAdditionalSaveData(input: ValueInput) {
		owner = input.read("owner", UUIDUtil.CODEC).orElse(null)
		entityData.set(KAMIKAZE, input.getBooleanOr("kamikaze", false))
		restoreBattery(input.getIntOr("capacity", capacity), input.getIntOr("charge", capacity))
	}

	private fun restoreBattery(savedCapacity: Int, savedCharge: Int) {
		capacity = savedCapacity.coerceIn(1, 36000)
		charge = savedCharge.coerceIn(0, capacity)
		updateBattery()
	}

	companion object {
		private val ALL_ENTITIES = EntityTypeTest.forClass<Entity, Entity>(Entity::class.java)
		private val KAMIKAZE = SynchedEntityData.defineId(DroneEntity::class.java, EntityDataSerializers.BOOLEAN)
		private val BATTERY = SynchedEntityData.defineId(DroneEntity::class.java, EntityDataSerializers.INT)
		private val FLYING = SynchedEntityData.defineId(DroneEntity::class.java, EntityDataSerializers.BOOLEAN)
		private val DESCENT = Vec3(0.0, -0.32, 0.0)
	}
}
