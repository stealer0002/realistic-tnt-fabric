package dev.realistictnt

import dev.realistictnt.core.DeliveryType
import dev.realistictnt.core.DetonationMode
import dev.realistictnt.core.MoabDelivery
import dev.realistictnt.core.OrdnanceRegistry
import dev.realistictnt.core.OrdnanceSpec
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.nbt.CompoundTag
import net.minecraft.network.chat.Component
import net.minecraft.network.syncher.EntityDataAccessor
import net.minecraft.network.syncher.EntityDataSerializers
import net.minecraft.network.syncher.SynchedEntityData
import net.minecraft.server.level.ServerLevel
import net.minecraft.sounds.SoundSource
import net.minecraft.world.damagesource.DamageSource
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.EntityType
import net.minecraft.world.entity.MoverType
import net.minecraft.world.level.Level
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import java.util.UUID
import kotlin.math.floor

class MoabEntity(type: EntityType<MoabEntity>, level: Level) : Entity(type, level), OrdnanceYieldSource {
	/**
	 * Delivery stage of an air-dropped MOAB. EXTRACTION: the chute drags the bomb, on its cradle, out of
	 * the ramp. FREEFALL: the cradle has been left behind, the bomb pitches nose-down and is guided onto
	 * the aim point. Placed bombs never use these stages.
	 */
	enum class Stage { EXTRACTION, FREEFALL }

	var siren: Boolean = true
	var dropSpeed: Float = 1.0f
		set(value) {
			field = if (value.isFinite()) {
				value.coerceIn(OrdnanceSpec.MIN_DROP_SPEED, OrdnanceSpec.MAX_DROP_SPEED)
			} else {
				1.0f
			}
		}
	var ordnanceId: String = OrdnanceRegistry.MOAB.id
		set(value) {
			field = OrdnanceRegistry.resolveOrDefault(value).id
		}

	/** Player who fired a surface shot from the notebook; gets the countdown even from far away. Not saved. */
	var launcher: UUID? = null

	/** Tick at which an aerial drop that has not landed is forced onto the ground. Not saved. */
	private var aerialDeadlineTick: Int = -1

	/** Ticks spent in the current delivery stage. Not saved. */
	private var stageTicks: Int = 0

	/** Aim point the freefall guidance steers onto. Only set for air drops. */
	private var guided: Boolean = false
	private var guideX: Double = 0.0
	private var guideZ: Double = 0.0

	constructor(level: Level, x: Double, y: Double, z: Double) : this(ModContent.MOAB_ENTITY, level) {
		setPos(x, y, z)
	}

	override fun defineSynchedData(builder: SynchedEntityData.Builder) {
		builder.define(DATA_AERIAL, false)
		builder.define(DATA_PARACHUTE, true)
		builder.define(DATA_FUSE, 80)
		builder.define(DATA_YAW, 0.0f)
		builder.define(DATA_POWER, 1.0f)
		builder.define(DATA_FREEFALL, true)
		builder.define(DATA_PITCH, 0.0f)
	}

	override fun getMovementEmission(): MovementEmission = MovementEmission.NONE

	override fun isPickable(): Boolean = !isRemoved

	override fun hurt(source: DamageSource, amount: Float): Boolean = false

	override fun getBoundingBoxForCulling(): AABB = boundingBox.inflate(6.0, 6.0, 6.0)

	fun isAerial(): Boolean = entityData.get(DATA_AERIAL)

	fun setAerial(aerial: Boolean) {
		entityData.set(DATA_AERIAL, aerial)
	}

	/** Delivery stage of an air drop. Synced so the renderer can draw the cradle and the chute. */
	fun stage(): Stage = if (entityData.get(DATA_FREEFALL)) Stage.FREEFALL else Stage.EXTRACTION

	/** 0 = horizontal (on the cradle), 1 = nose-down. Eased over [MoabDelivery.PITCH_TICKS] after separation. */
	fun pitchFraction(): Float = entityData.get(DATA_PITCH)

	fun hasParachute(): Boolean = entityData.get(DATA_PARACHUTE)

	fun setParachute(parachute: Boolean) {
		entityData.set(DATA_PARACHUTE, parachute)
	}

	fun fuse(): Int = entityData.get(DATA_FUSE)

	fun setFuse(fuseTicks: Int) {
		entityData.set(DATA_FUSE, fuseTicks.coerceAtLeast(0))
	}

	fun bombYaw(): Float = entityData.get(DATA_YAW)

	fun setBombYaw(yaw: Float) {
		val safeYaw = if (yaw.isFinite()) yaw else 0.0f
		entityData.set(DATA_YAW, safeYaw)
		yRot = safeYaw
	}

	fun powerMult(): Float = entityData.get(DATA_POWER)

	fun setPowerMult(mult: Float) {
		val clamped = if (mult.isFinite()) {
			mult.coerceIn(OrdnanceSpec.MIN_POWER_MULT, OrdnanceSpec.MAX_POWER_MULT)
		} else {
			1.0f
		}
		entityData.set(DATA_POWER, clamped)
	}

	/**
	 * Starts an air drop in the EXTRACTION stage. The caller sets the velocity to the plane's velocity and
	 * the position to the ramp. The bomb is steered onto ([aimX], [aimZ]) once it is in freefall.
	 */
	fun beginExtraction(aimX: Double, aimZ: Double) {
		setAerial(true)
		entityData.set(DATA_FREEFALL, false)
		entityData.set(DATA_PITCH, 0.0f)
		stageTicks = 0
		guided = true
		guideX = aimX
		guideZ = aimZ
	}

	/** Guidance state for diagnostics: whether the freefall steers, and onto which point. */
	fun guidanceDebug(): String = "guided=$guided guide=(${"%.2f".format(guideX)},${"%.2f".format(guideZ)})"

	override fun effectiveYield(): Float {
		val entry = OrdnanceRegistry.resolveOrDefault(ordnanceId)
		return OrdnanceSpec.effectiveYield(entry, powerMult())
	}

	override fun tick() {
		super.tick()
		yRot = bombYaw()

		val currentLevel = level()
		if (isAerial()) {
			// Delivery motion, the fuze and the siren run on the server only. Clients interpolate the synced position.
			if (currentLevel is ServerLevel) tickAerial(currentLevel)
			return
		}

		if (currentLevel is ServerLevel) tickSurfaceShot(currentLevel)
		OrdnanceEntitySupport.tickPlacedCommon(
			entity = this,
			level = currentLevel,
			fuse = fuse(),
			setFuse = ::setFuse,
			onDetonate = { serverLevel -> detonate(serverLevel) },
		)
	}

	/**
	 * Feedback while a surface-shot device (Ivy Mike) counts down: a column of light over it that can be
	 * seen from far away, and a T-minus count on the action bar of its launcher and of everyone nearby.
	 */
	private fun tickSurfaceShot(level: ServerLevel) {
		val entry = OrdnanceRegistry.resolveOrDefault(ordnanceId)
		if (entry.deliveryType != DeliveryType.SURFACE_SHOT) return
		if (tickCount % 4 == 0) {
			for (i in 0 until SHOT_BEACON_STEPS) {
				OrdnanceEntitySupport.sendLongDistanceParticles(level, ParticleTypes.END_ROD, x, y + 2.0 + i * 3.0, z, 1, 0.05, 0.6, 0.05, 0.0)
			}
		}
		val fuse = fuse()
		if (fuse <= 0 || fuse % 20 != 0) return
		val text = Component.literal("${entry.code} · T-${fuse / 20} s")
			.withStyle { it.withColor(0xFF5555).withBold(true) }
		val near = level.players().filter { it.distanceToSqr(this) <= SHOT_COUNTDOWN_RANGE * SHOT_COUNTDOWN_RANGE }
		val owner = launcher?.let { level.server.playerList.getPlayer(it) }
		for (p in (near + listOfNotNull(owner)).distinct()) p.displayClientMessage(text, true)
	}

	private fun tickAerial(level: ServerLevel) {
		if (aerialDeadlineTick < 0) {
			aerialDeadlineTick = tickCount + MAX_AERIAL_TICKS
		}
		stageTicks++

		if (stage() == Stage.EXTRACTION) {
			val v = deltaMovement
			move(MoverType.SELF, Vec3(v.x, -MoabDelivery.EXTRACTION_SINK, v.z))
			// The chute drags the bomb: horizontal speed decays each tick, the sink rate stays gentle.
			deltaMovement = Vec3(v.x * MoabDelivery.EXTRACTION_DRAG, -MoabDelivery.EXTRACTION_SINK, v.z * MoabDelivery.EXTRACTION_DRAG)
			if (stageTicks >= MoabDelivery.EXTRACTION_TICKS) {
				separate(level)
			}
		} else {
			val terminal = MoabDelivery.terminalSpeed(hasParachute(), dropSpeed)
			val groundY = findGroundBelowY(level)
			val fallSpeed = minOf(-deltaMovement.y + MoabDelivery.GRAVITY, terminal)
			var vx = deltaMovement.x
			var vz = deltaMovement.z
			if (guided) {
				val ticksLeft = MoabDelivery.ticksToGround(y - groundY - OrdnanceSpec.MOAB_BURST_HEIGHT, fallSpeed, terminal)
				val (ax, az) = MoabDelivery.guidanceAccel(x, z, vx, vz, guideX, guideZ, ticksLeft)
				vx += ax
				vz += az
			}
			deltaMovement = Vec3(vx, -fallSpeed, vz)
			move(MoverType.SELF, deltaMovement)
			entityData.set(DATA_PITCH, MoabDelivery.pitchFraction(stageTicks).toFloat())
		}

		if (tickCount % 2 == 0) {
			OrdnanceEntitySupport.sendLongDistanceParticles(
				level,
				ParticleTypes.CAMPFIRE_COSY_SMOKE,
				x,
				y + 0.8,
				z,
				2,
				0.12,
				0.1,
				0.12,
				0.01,
			)
		}
		if (siren && tickCount % SIREN_INTERVAL_TICKS == 0) {
			playSiren(level, x, y, z)
		}

		val groundY = findGroundBelowY(level)
		// The fuze fires once the bomb is within the real burst height of the ground.
		val landed = onGround() || verticalCollision || y <= groundY + OrdnanceSpec.MOAB_BURST_HEIGHT
		val timedOut = tickCount >= aerialDeadlineTick
		if (landed || timedOut) {
			detonateAtGround(level, groundY)
		}
	}

	/**
	 * Ends extraction: the cradle, with its chute, is left behind and sinks on its own. The bomb falls
	 * free, nose-down (pitch eases in over [MoabDelivery.PITCH_TICKS]) and is steered onto the aim point.
	 */
	private fun separate(level: ServerLevel) {
		entityData.set(DATA_FREEFALL, true)
		stageTicks = 0
		entityData.set(DATA_PITCH, 0.0f)
		val cradle = MoabCradleEntity(level, x, y, z)
		cradle.launch(bombYaw(), deltaMovement.x, deltaMovement.z)
		level.addFreshEntity(cradle)
	}

	private fun findGroundBelowY(level: ServerLevel): Double =
		OrdnanceEntitySupport.findGroundBelowY(level, this)

	/**
	 * Aerial drops burst over the same spot a placed bomb sits: block centre in XZ, at exactly
	 * [OrdnanceSpec.MOAB_BURST_HEIGHT] above the MOTION_BLOCKING surface (fluids included) at [groundY].
	 */
	private fun detonateAtGround(level: ServerLevel, groundY: Double) {
		if (isRemoved) return
		setPos(floor(x) + 0.5, groundY, floor(z) + 0.5)
		detonate(level, groundY + OrdnanceSpec.MOAB_BURST_HEIGHT)
	}

	private fun playSiren(level: ServerLevel, px: Double, py: Double, pz: Double) {
		level.playSound(null, px, py, pz, ModSoundEvents.MOAB_SIREN, SoundSource.HOSTILE, 1.0f, 1.0f)
	}

	/**
	 * The single detonation path, used by placed and air-dropped devices alike. The fuze fires at
	 * [burstY], by default [OrdnanceSpec.MOAB_BURST_HEIGHT] above the device, or on the ground for a
	 * contact device (Ivy Mike, a surface shot). Both count as a surface burst (see
	 * [OrdnanceSpec.detonationPlan]): the engine digs a full crater. The entity is the source.
	 */
	fun detonate(level: ServerLevel, burstY: Double = y + placedBurstHeight()) {
		val entry = OrdnanceRegistry.resolveOrDefault(ordnanceId)
		OrdnanceEntitySupport.detonateWithPlan(this, level, entry, powerMult(), burstY)
	}

	private fun placedBurstHeight(): Double =
		if (OrdnanceRegistry.resolveOrDefault(ordnanceId).detonationMode == DetonationMode.CONTACT) 0.0
		else OrdnanceSpec.MOAB_BURST_HEIGHT

	override fun readAdditionalSaveData(tag: CompoundTag) {
		setAerial(if (tag.contains(TAG_AERIAL)) tag.getBoolean(TAG_AERIAL) else false)
		setParachute(if (tag.contains(TAG_PARACHUTE)) tag.getBoolean(TAG_PARACHUTE) else true)
		setFuse(if (tag.contains(TAG_FUSE)) tag.getInt(TAG_FUSE) else 80)
		setBombYaw(if (tag.contains(TAG_YAW)) tag.getFloat(TAG_YAW) else 0.0f)
		setPowerMult(if (tag.contains(TAG_POWER)) tag.getFloat(TAG_POWER) else 1.0f)
		// TAG_AIRBURST and TAG_BURST_HEIGHT from older saves are read and ignored: every detonation is a ground blast.
		siren = if (tag.contains(TAG_SIREN)) tag.getBoolean(TAG_SIREN) else true
		dropSpeed = if (tag.contains(TAG_DROP_SPEED)) tag.getFloat(TAG_DROP_SPEED) else 1.0f
		ordnanceId = if (tag.contains(TAG_ORDNANCE_ID)) tag.getString(TAG_ORDNANCE_ID) else OrdnanceRegistry.MOAB.id
		// Older air drops have no stage: they resume as a plain freefall with no guidance.
		entityData.set(DATA_FREEFALL, if (tag.contains(TAG_FREEFALL)) tag.getBoolean(TAG_FREEFALL) else true)
		guided = if (tag.contains(TAG_GUIDED)) tag.getBoolean(TAG_GUIDED) else false
		guideX = if (tag.contains(TAG_GUIDE_X)) tag.getDouble(TAG_GUIDE_X) else 0.0
		guideZ = if (tag.contains(TAG_GUIDE_Z)) tag.getDouble(TAG_GUIDE_Z) else 0.0
	}

	override fun addAdditionalSaveData(tag: CompoundTag) {
		tag.putBoolean(TAG_AERIAL, isAerial())
		tag.putBoolean(TAG_PARACHUTE, hasParachute())
		tag.putInt(TAG_FUSE, fuse())
		tag.putFloat(TAG_YAW, bombYaw())
		tag.putFloat(TAG_POWER, powerMult())
		tag.putBoolean(TAG_SIREN, siren)
		tag.putFloat(TAG_DROP_SPEED, dropSpeed)
		tag.putString(TAG_ORDNANCE_ID, ordnanceId)
		tag.putBoolean(TAG_FREEFALL, entityData.get(DATA_FREEFALL))
		tag.putBoolean(TAG_GUIDED, guided)
		tag.putDouble(TAG_GUIDE_X, guideX)
		tag.putDouble(TAG_GUIDE_Z, guideZ)
	}

	companion object {
		/**
		 * Re-sound the siren every this many ticks while an aerial MOAB falls.
		 * MUST equal the length of assets/realistic_tnt/sounds/moab/siren.ogg in ticks:
		 * 11.86 s * 20 = 237.2, rounded to 237. The clip is two full wail cycles, so it
		 * restarts seamlessly on the same pitch phase.
		 */
		const val SIREN_INTERVAL_TICKS: Int = 237

		/** Particles in the light column over a counting-down surface shot, 3 blocks apart. */
		private const val SHOT_BEACON_STEPS: Int = 24

		/** Players this close to a counting-down surface shot see its countdown, in blocks. */
		private const val SHOT_COUNTDOWN_RANGE: Double = 256.0

		/** An air drop that has not burst by then is forced to burst where it is. Far above any real drop time. */
		const val MAX_AERIAL_TICKS: Int = 20 * 90

		private const val TAG_AERIAL = "Aerial"
		private const val TAG_PARACHUTE = "Parachute"
		private const val TAG_FUSE = "Fuse"
		private const val TAG_YAW = "Yaw"
		private const val TAG_POWER = "PowerMult"
		private const val TAG_SIREN = "Siren"
		private const val TAG_DROP_SPEED = "DropSpeed"
		private const val TAG_ORDNANCE_ID = "OrdnanceId"
		private const val TAG_FREEFALL = "Freefall"
		private const val TAG_GUIDED = "Guided"
		private const val TAG_GUIDE_X = "GuideX"
		private const val TAG_GUIDE_Z = "GuideZ"

		private val DATA_AERIAL: EntityDataAccessor<Boolean> =
			SynchedEntityData.defineId(MoabEntity::class.java, EntityDataSerializers.BOOLEAN)
		private val DATA_PARACHUTE: EntityDataAccessor<Boolean> =
			SynchedEntityData.defineId(MoabEntity::class.java, EntityDataSerializers.BOOLEAN)
		private val DATA_FUSE: EntityDataAccessor<Int> =
			SynchedEntityData.defineId(MoabEntity::class.java, EntityDataSerializers.INT)
		private val DATA_YAW: EntityDataAccessor<Float> =
			SynchedEntityData.defineId(MoabEntity::class.java, EntityDataSerializers.FLOAT)
		private val DATA_POWER: EntityDataAccessor<Float> =
			SynchedEntityData.defineId(MoabEntity::class.java, EntityDataSerializers.FLOAT)
		private val DATA_FREEFALL: EntityDataAccessor<Boolean> =
			SynchedEntityData.defineId(MoabEntity::class.java, EntityDataSerializers.BOOLEAN)
		private val DATA_PITCH: EntityDataAccessor<Float> =
			SynchedEntityData.defineId(MoabEntity::class.java, EntityDataSerializers.FLOAT)
	}
}
