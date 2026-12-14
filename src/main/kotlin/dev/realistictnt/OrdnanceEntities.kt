package dev.realistictnt

import net.minecraft.core.particles.ParticleOptions
import net.minecraft.nbt.CompoundTag
import dev.realistictnt.core.DiveBombDelivery
import dev.realistictnt.core.MoabDelivery
import dev.realistictnt.core.OrdnanceEntry
import dev.realistictnt.core.OrdnanceRegistry
import dev.realistictnt.core.OrdnanceSpec
import net.minecraft.core.BlockPos
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.network.syncher.EntityDataAccessor
import net.minecraft.network.syncher.EntityDataSerializers
import net.minecraft.network.syncher.SynchedEntityData
import net.minecraft.server.level.ServerLevel
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.world.damagesource.DamageSource
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.EntityType
import net.minecraft.world.entity.MoverType
import net.minecraft.world.level.ClipContext
import net.minecraft.world.level.Level
import net.minecraft.world.level.levelgen.Heightmap
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import kotlin.math.atan2
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Shared ground-detection, detonation, placed-fuse ticking, and particle/sound helpers for all
 * heavy ordnance entities.
 */
object OrdnanceEntitySupport {
	fun findGroundBelowY(level: ServerLevel, entity: Entity): Double {
		val bx = entity.blockX
		val bz = entity.blockZ
		val hmY = level.getHeight(Heightmap.Types.MOTION_BLOCKING, bx, bz).toDouble()
		if (entity.y >= hmY - 1.0) {
			return hmY
		}
		val minScanY = max(level.minBuildHeight, entity.blockY - 64)
		val scanPos = BlockPos.MutableBlockPos()
		for (scanY in entity.blockY downTo minScanY) {
			scanPos.set(bx, scanY, bz)
			val state = level.getBlockState(scanPos)
			if (!state.isAir && (!state.fluidState.isEmpty || !state.getCollisionShape(level, scanPos).isEmpty)) {
				return (scanY + 1).toDouble()
			}
		}
		return level.minBuildHeight.toDouble()
	}

	fun detonateWithPlan(
		entity: Entity,
		level: ServerLevel,
		entry: OrdnanceEntry,
		powerMult: Float,
		burstY: Double,
		placed: Boolean = false,
	) {
		if (entity.isRemoved) return
		// 1.21.1 has no vanilla tntExplodes gamerule; TNT always explodes.
		val plan = OrdnanceSpec.detonationPlan(entry, powerMult, placed)
		entity.setPos(entity.x, burstY, entity.z)
		BlastEngine.withBlastOptions(plan.airburst, plan.noCrater, plan.profile) {
			level.explode(entity, entity.x, burstY, entity.z, plan.radius, false, Level.ExplosionInteraction.TNT)
		}
		entity.discard()
	}

	inline fun tickPlacedCommon(
		entity: Entity,
		level: Level,
		fuse: Int,
		setFuse: (Int) -> Unit,
		onDetonate: (ServerLevel) -> Unit,
	) {
		if (level !is ServerLevel) return

		if (!entity.isNoGravity) {
			entity.deltaMovement = entity.deltaMovement.add(0.0, -0.04, 0.0)
		}
		entity.move(MoverType.SELF, entity.deltaMovement)
		entity.deltaMovement = entity.deltaMovement.scale(0.98)
		if (entity.onGround()) {
			entity.deltaMovement = entity.deltaMovement.multiply(0.7, -0.5, 0.7)
		}

		val nextFuse = fuse - 1
		setFuse(nextFuse)
		if (nextFuse <= 0) {
			onDetonate(level)
			return
		}
		if (entity.tickCount % 2 == 0) {
			level.sendParticles(
				ParticleTypes.SMOKE,
				entity.x,
				entity.y + 0.85,
				entity.z,
				2,
				0.1,
				0.05,
				0.1,
				0.01,
			)
		}
		val tickInterval = if (nextFuse <= 20) 4 else 10
		if (nextFuse % tickInterval == 0) {
			val pitch = if (nextFuse <= 20) 1.45f else 0.95f
			level.playSound(
				null,
				entity.x,
				entity.y,
				entity.z,
				SoundEvents.NOTE_BLOCK_HAT.value(),
				SoundSource.BLOCKS,
				1.2f,
				pitch,
			)
		}
	}

	fun sendLongDistanceParticles(
		level: ServerLevel,
		particle: ParticleOptions,
		x: Double,
		y: Double,
		z: Double,
		count: Int,
		dx: Double,
		dy: Double,
		dz: Double,
		speed: Double,
	) {
		for (player in level.players()) {
			level.sendParticles(player, particle, true, x, y, z, count, dx, dy, dz, speed)
		}
	}

	fun spawnAerialSmoke(level: ServerLevel, x: Double, y: Double, z: Double) {
		if (level.server.tickCount % 2 == 0) {
			sendLongDistanceParticles(
				level,
				ParticleTypes.CAMPFIRE_COSY_SMOKE,
				x,
				y,
				z,
				2,
				0.12,
				0.1,
				0.12,
				0.01,
			)
		}
	}

	fun tickSiren(level: ServerLevel, siren: Boolean, tickCount: Int, x: Double, y: Double, z: Double) {
		if (siren && tickCount % MoabEntity.SIREN_INTERVAL_TICKS == 0) {
			level.playSound(null, x, y, z, ModSoundEvents.MOAB_SIREN, SoundSource.HOSTILE, 1.0f, 1.0f)
		}
	}
}

/**
 * Shared base for new heavy ordnance entities ([TrocanoEntity], [Rds37Entity], [Sc500Entity]).
 */
abstract class AbstractOrdnanceEntity(
	type: EntityType<out AbstractOrdnanceEntity>,
	level: Level,
) : Entity(type, level), OrdnanceYieldSource {
	protected abstract val entry: OrdnanceEntry

	var siren: Boolean = false
	var dropSpeed: Float = 1.0f
		set(value) {
			field = if (value.isFinite()) {
				value.coerceIn(OrdnanceSpec.MIN_DROP_SPEED, OrdnanceSpec.MAX_DROP_SPEED)
			} else {
				1.0f
			}
		}

	protected var aerialDeadlineTick: Int = -1

	init {
		siren = entry.sounds.warningSirenSoundId != null
		setParachute(entry.supportsParachute)
	}

	override fun defineSynchedData(builder: SynchedEntityData.Builder) {
		builder.define(DATA_AERIAL, false)
		builder.define(DATA_PARACHUTE, false)
		builder.define(DATA_FUSE, 80)
		builder.define(DATA_YAW, 0.0f)
		builder.define(DATA_POWER, 1.0f)
	}

	override fun getMovementEmission(): MovementEmission = MovementEmission.NONE

	override fun isPickable(): Boolean = !isRemoved

	override fun hurt(source: DamageSource, amount: Float): Boolean = false

	fun isAerial(): Boolean = entityData.get(DATA_AERIAL)

	fun setAerial(aerial: Boolean) {
		entityData.set(DATA_AERIAL, aerial)
	}

	fun hasParachute(): Boolean = entityData.get(DATA_PARACHUTE)

	fun setParachute(parachute: Boolean) {
		entityData.set(DATA_PARACHUTE, if (entry.supportsParachute) parachute else false)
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
			mult.coerceIn(entry.minPowerMult, entry.maxPowerMult)
		} else {
			1.0f.coerceIn(entry.minPowerMult, entry.maxPowerMult)
		}
		entityData.set(DATA_POWER, clamped)
	}

	override fun effectiveYield(): Float = OrdnanceSpec.effectiveYield(entry, powerMult())

	protected abstract fun tickAerial(level: ServerLevel)

	override fun tick() {
		super.tick()
		yRot = bombYaw()

		val currentLevel = level()
		if (isAerial()) {
			if (currentLevel is ServerLevel) {
				tickAerial(currentLevel)
			}
			return
		}

		OrdnanceEntitySupport.tickPlacedCommon(
			entity = this,
			level = currentLevel,
			fuse = fuse(),
			setFuse = ::setFuse,
			onDetonate = { serverLevel ->
				val burstOffset = OrdnanceSpec.placedBurstHeight(entry, y, (serverLevel.maxBuildHeight - 1).toDouble())
				detonate(serverLevel, y + burstOffset, placed = true)
			},
		)
	}

	fun detonate(
		level: ServerLevel,
		burstY: Double = y + entry.effectiveBurstHeight(y, (level.maxBuildHeight - 1).toDouble()),
		placed: Boolean = false,
	) {
		OrdnanceEntitySupport.detonateWithPlan(this, level, entry, powerMult(), burstY, placed)
	}

	override fun readAdditionalSaveData(tag: CompoundTag) {
		setAerial(if (tag.contains(TAG_AERIAL)) tag.getBoolean(TAG_AERIAL) else false)
		setParachute(if (tag.contains(TAG_PARACHUTE)) tag.getBoolean(TAG_PARACHUTE) else entry.supportsParachute)
		setFuse(if (tag.contains(TAG_FUSE)) tag.getInt(TAG_FUSE) else 80)
		setBombYaw(if (tag.contains(TAG_YAW)) tag.getFloat(TAG_YAW) else 0.0f)
		setPowerMult(if (tag.contains(TAG_POWER)) tag.getFloat(TAG_POWER) else 1.0f)
		siren = if (tag.contains(TAG_SIREN)) tag.getBoolean(TAG_SIREN) else (entry.sounds.warningSirenSoundId != null)
		dropSpeed = if (tag.contains(TAG_DROP_SPEED)) tag.getFloat(TAG_DROP_SPEED) else 1.0f
	}

	override fun addAdditionalSaveData(tag: CompoundTag) {
		tag.putBoolean(TAG_AERIAL, isAerial())
		tag.putBoolean(TAG_PARACHUTE, hasParachute())
		tag.putInt(TAG_FUSE, fuse())
		tag.putFloat(TAG_YAW, bombYaw())
		tag.putFloat(TAG_POWER, powerMult())
		tag.putBoolean(TAG_SIREN, siren)
		tag.putFloat(TAG_DROP_SPEED, dropSpeed)
	}

	companion object {
		private const val TAG_AERIAL = "Aerial"
		private const val TAG_PARACHUTE = "Parachute"
		private const val TAG_FUSE = "Fuse"
		private const val TAG_YAW = "Yaw"
		private const val TAG_POWER = "PowerMult"
		private const val TAG_SIREN = "Siren"
		private const val TAG_DROP_SPEED = "DropSpeed"

		private val DATA_AERIAL: EntityDataAccessor<Boolean> =
			SynchedEntityData.defineId(AbstractOrdnanceEntity::class.java, EntityDataSerializers.BOOLEAN)
		private val DATA_PARACHUTE: EntityDataAccessor<Boolean> =
			SynchedEntityData.defineId(AbstractOrdnanceEntity::class.java, EntityDataSerializers.BOOLEAN)
		private val DATA_FUSE: EntityDataAccessor<Int> =
			SynchedEntityData.defineId(AbstractOrdnanceEntity::class.java, EntityDataSerializers.INT)
		private val DATA_YAW: EntityDataAccessor<Float> =
			SynchedEntityData.defineId(AbstractOrdnanceEntity::class.java, EntityDataSerializers.FLOAT)
		private val DATA_POWER: EntityDataAccessor<Float> =
			SynchedEntityData.defineId(AbstractOrdnanceEntity::class.java, EntityDataSerializers.FLOAT)
	}
}

/**
 * Trocano 3-block thermobaric bomb: C-130 cradle extraction/freefall with lateral guidance,
 * 1.8 m airburst, and [dev.realistictnt.core.BlastProfile.THERMOBARIC].
 */
open class TrocanoEntity(
	type: EntityType<out TrocanoEntity>,
	level: Level,
) : AbstractOrdnanceEntity(type, level) {
	override val entry: OrdnanceEntry
		get() = OrdnanceRegistry.TROCANO

	enum class Stage { EXTRACTION, FREEFALL }

	private var stageTicks: Int = 0
	private var guided: Boolean = false
	private var guideX: Double = 0.0
	private var guideZ: Double = 0.0

	constructor(level: Level, x: Double, y: Double, z: Double) : this(ModContent.TROCANO_ENTITY, level) {
		setPos(x, y, z)
	}

	override fun getBoundingBoxForCulling(): AABB = boundingBox.inflate(6.0, 6.0, 6.0)

	override fun defineSynchedData(builder: SynchedEntityData.Builder) {
		super.defineSynchedData(builder)
		builder.define(DATA_FREEFALL, true)
		builder.define(DATA_PITCH, 0.0f)
	}

	fun stage(): Stage = if (entityData.get(DATA_FREEFALL)) Stage.FREEFALL else Stage.EXTRACTION

	fun pitchFraction(): Float = entityData.get(DATA_PITCH)

	fun beginExtraction(aimX: Double, aimZ: Double) {
		setAerial(true)
		entityData.set(DATA_FREEFALL, false)
		entityData.set(DATA_PITCH, 0.0f)
		stageTicks = 0
		guided = true
		guideX = aimX
		guideZ = aimZ
	}

	override fun tickAerial(level: ServerLevel) {
		if (aerialDeadlineTick < 0) {
			aerialDeadlineTick = tickCount + MoabEntity.MAX_AERIAL_TICKS
		}
		stageTicks++

		if (stage() == Stage.EXTRACTION) {
			val v = deltaMovement
			move(MoverType.SELF, Vec3(v.x, -MoabDelivery.EXTRACTION_SINK, v.z))
			deltaMovement = Vec3(
				v.x * MoabDelivery.EXTRACTION_DRAG,
				-MoabDelivery.EXTRACTION_SINK,
				v.z * MoabDelivery.EXTRACTION_DRAG,
			)
			if (stageTicks >= MoabDelivery.EXTRACTION_TICKS) {
				separate(level)
			}
		} else {
			val terminal = MoabDelivery.terminalSpeed(hasParachute(), dropSpeed)
			val groundY = OrdnanceEntitySupport.findGroundBelowY(level, this)
			val burstHeight = entry.effectiveBurstHeight(groundY, (level.maxBuildHeight - 1).toDouble())
			val fallSpeed = minOf(-deltaMovement.y + MoabDelivery.GRAVITY, terminal)
			var vx = deltaMovement.x
			var vz = deltaMovement.z
			if (guided) {
				val ticksLeft = MoabDelivery.ticksToGround(y - groundY - burstHeight, fallSpeed, terminal)
				val (ax, az) = MoabDelivery.guidanceAccel(x, z, vx, vz, guideX, guideZ, ticksLeft)
				vx += ax
				vz += az
			}
			deltaMovement = Vec3(vx, -fallSpeed, vz)
			move(MoverType.SELF, deltaMovement)
			entityData.set(DATA_PITCH, MoabDelivery.pitchFraction(stageTicks).toFloat())
		}

		OrdnanceEntitySupport.spawnAerialSmoke(level, x, y + 0.8, z)
		OrdnanceEntitySupport.tickSiren(level, siren, tickCount, x, y, z)

		val groundY = OrdnanceEntitySupport.findGroundBelowY(level, this)
		val burstHeight = entry.effectiveBurstHeight(groundY, (level.maxBuildHeight - 1).toDouble())
		val landed = onGround() || verticalCollision || y <= groundY + burstHeight
		val timedOut = tickCount >= aerialDeadlineTick
		if (landed || timedOut) {
			if (!isRemoved) {
				setPos(floor(x) + 0.5, groundY, floor(z) + 0.5)
				detonate(level, groundY + burstHeight)
			}
		}
	}

	private fun separate(level: ServerLevel) {
		entityData.set(DATA_FREEFALL, true)
		stageTicks = 0
		entityData.set(DATA_PITCH, 0.0f)
		val cradle = MoabCradleEntity(level, x, y, z)
		cradle.ordnanceId = entry.id
		cradle.launch(bombYaw(), deltaMovement.x, deltaMovement.z)
		level.addFreshEntity(cradle)
	}

	override fun readAdditionalSaveData(tag: CompoundTag) {
		super.readAdditionalSaveData(tag)
		entityData.set(DATA_FREEFALL, if (tag.contains(TAG_FREEFALL)) tag.getBoolean(TAG_FREEFALL) else true)
		guided = if (tag.contains(TAG_GUIDED)) tag.getBoolean(TAG_GUIDED) else false
		guideX = if (tag.contains(TAG_GUIDE_X)) tag.getDouble(TAG_GUIDE_X) else 0.0
		guideZ = if (tag.contains(TAG_GUIDE_Z)) tag.getDouble(TAG_GUIDE_Z) else 0.0
	}

	override fun addAdditionalSaveData(tag: CompoundTag) {
		super.addAdditionalSaveData(tag)
		tag.putBoolean(TAG_FREEFALL, entityData.get(DATA_FREEFALL))
		tag.putBoolean(TAG_GUIDED, guided)
		tag.putDouble(TAG_GUIDE_X, guideX)
		tag.putDouble(TAG_GUIDE_Z, guideZ)
	}

	companion object {
		private const val TAG_FREEFALL = "Freefall"
		private const val TAG_GUIDED = "Guided"
		private const val TAG_GUIDE_X = "GuideX"
		private const val TAG_GUIDE_Z = "GuideZ"

		private val DATA_FREEFALL: EntityDataAccessor<Boolean> =
			SynchedEntityData.defineId(TrocanoEntity::class.java, EntityDataSerializers.BOOLEAN)
		private val DATA_PITCH: EntityDataAccessor<Float> =
			SynchedEntityData.defineId(TrocanoEntity::class.java, EntityDataSerializers.FLOAT)
	}
}

/**
 * Castle Bravo "Shrimp" (TX-21): same C-130 cradle extraction as the [TrocanoEntity], but a nuclear
 * surface burst, so it leaves the heaviest fallout plume in the mod.
 */
class CastleBravoEntity(
	type: EntityType<CastleBravoEntity>,
	level: Level,
) : TrocanoEntity(type, level) {
	override val entry: OrdnanceEntry
		get() = OrdnanceRegistry.CASTLE_BRAVO

	constructor(level: Level, x: Double, y: Double, z: Double) : this(ModContent.CASTLE_BRAVO_ENTITY, level) {
		setPos(x, y, z)
	}
}

/**
 * GBU-43/B MOAB: the real conventional MOAB, extracted from an MC-130 like the [TrocanoEntity].
 * (The legacy `moab` id belongs to the Ivy Mike and stays for old saves.)
 */
class Gbu43Entity(
	type: EntityType<Gbu43Entity>,
	level: Level,
) : TrocanoEntity(type, level) {
	override val entry: OrdnanceEntry
		get() = OrdnanceRegistry.GBU43

	constructor(level: Level, x: Double, y: Double, z: Double) : this(ModContent.GBU43_ENTITY, level) {
		setPos(x, y, z)
	}
}

/**
 * Mk 16 (EC-16): the weaponized Ivy Mike, dropped by parachute from a B-36 like the RDS-37 from its Tu-16.
 */
class Mk16Entity(
	type: EntityType<Mk16Entity>,
	level: Level,
) : Rds37Entity(type, level) {
	override val entry: OrdnanceEntry
		get() = OrdnanceRegistry.MK16

	constructor(level: Level, x: Double, y: Double, z: Double) : this(ModContent.MK16_ENTITY, level) {
		setPos(x, y, z)
	}
}

/**
 * Deterministic ballistics/drag helper shared by [Tu16BomberEntity] (to compute release lead)
 * and [Rds37Entity] (for guided parachute descent).
 */
object Rds37Ballistics {
	const val CHUTE_OPEN_TICKS: Int = 6
	const val TERMINAL_CHUTE: Double = 1.6
	const val TERMINAL_FREEFALL: Double = 4.5
	const val CHUTE_HORIZ_DRAG: Double = 0.88
	const val FREEFALL_HORIZ_DRAG: Double = 0.96
	const val GUIDANCE_GAIN: Double = 0.25
	const val MAX_LATERAL_ACCEL: Double = 0.22

	fun terminalSpeed(chuteOpen: Boolean, dropSpeedMult: Float): Double {
		val base = if (chuteOpen) TERMINAL_CHUTE else TERMINAL_FREEFALL
		val mult = if (dropSpeedMult.isFinite()) {
			dropSpeedMult.coerceIn(OrdnanceSpec.MIN_DROP_SPEED, OrdnanceSpec.MAX_DROP_SPEED).toDouble()
		} else {
			1.0
		}
		return base * mult
	}

	fun releaseLead(
		startY: Double,
		burstY: Double,
		forwardSpeed: Double,
		hasParachute: Boolean,
		dropSpeedMult: Float,
	): Double {
		if (startY <= burstY) return 0.0
		var y = startY
		var vy = 0.0
		var vx = forwardSpeed
		var dist = 0.0
		for (tick in 1..400) {
			val chuteOpen = hasParachute && tick >= CHUTE_OPEN_TICKS
			val terminal = terminalSpeed(chuteOpen, dropSpeedMult)
			val fallSpeed = minOf(-vy + MoabDelivery.GRAVITY, terminal)
			val drag = if (chuteOpen) CHUTE_HORIZ_DRAG else FREEFALL_HORIZ_DRAG
			vx *= drag
			vy = -fallSpeed
			dist += vx
			y += vy
			if (y <= burstY) break
		}
		return dist
	}

	fun guidanceAccel(
		x: Double,
		z: Double,
		vx: Double,
		vz: Double,
		tx: Double,
		tz: Double,
		ticksLeft: Double,
	): Pair<Double, Double> {
		val t = max(ticksLeft, 1.0)
		val desVx = (tx - x) / t
		val desVz = (tz - z) / t
		val ax = (desVx - vx) * GUIDANCE_GAIN
		val az = (desVz - vz) * GUIDANCE_GAIN
		val mag = sqrt(ax * ax + az * az)
		if (mag <= MAX_LATERAL_ACCEL || mag == 0.0) return Pair(ax, az)
		val k = MAX_LATERAL_ACCEL / mag
		return Pair(ax * k, az * k)
	}
}

/**
 * RDS-37 3-block Soviet thermonuclear device: belly drop from Tu-16 straight into freefall,
 * big brake parachute deploying shortly after release, guided laterally onto target, and
 * detonating at high-altitude airburst (>= 150 m above surface, clamped below build ceiling) with
 * no crater.
 */
open class Rds37Entity(
	type: EntityType<out Rds37Entity>,
	level: Level,
) : AbstractOrdnanceEntity(type, level) {
	override val entry: OrdnanceEntry
		get() = OrdnanceRegistry.RDS37

	private var stageTicks: Int = 0
	private var guided: Boolean = false
	private var guideX: Double = 0.0
	private var guideZ: Double = 0.0

	constructor(level: Level, x: Double, y: Double, z: Double) : this(ModContent.RDS37_ENTITY, level) {
		setPos(x, y, z)
	}

	override fun getBoundingBoxForCulling(): AABB = boundingBox.inflate(6.0, 8.0, 6.0)

	override fun defineSynchedData(builder: SynchedEntityData.Builder) {
		super.defineSynchedData(builder)
		builder.define(DATA_PITCH, 0.0f)
		builder.define(DATA_CHUTE_OPEN, false)
	}

	fun pitchFraction(): Float = entityData.get(DATA_PITCH)

	fun isChuteOpen(): Boolean = entityData.get(DATA_CHUTE_OPEN)

	fun beginFreefall(aimX: Double, aimZ: Double) {
		setAerial(true)
		stageTicks = 0
		entityData.set(DATA_PITCH, 0.0f)
		entityData.set(DATA_CHUTE_OPEN, false)
		guided = true
		guideX = aimX
		guideZ = aimZ
	}

	override fun tickAerial(level: ServerLevel) {
		if (aerialDeadlineTick < 0) {
			aerialDeadlineTick = tickCount + MoabEntity.MAX_AERIAL_TICKS
		}
		stageTicks++

		val chuteOpen = hasParachute() && stageTicks >= Rds37Ballistics.CHUTE_OPEN_TICKS
		entityData.set(DATA_CHUTE_OPEN, chuteOpen)

		val groundY = OrdnanceEntitySupport.findGroundBelowY(level, this)
		val burstHeight = entry.effectiveBurstHeight(groundY, (level.maxBuildHeight - 1).toDouble())
		val burstY = groundY + burstHeight

		val terminal = Rds37Ballistics.terminalSpeed(chuteOpen, dropSpeed)
		val fallSpeed = minOf(-deltaMovement.y + MoabDelivery.GRAVITY, terminal)
		val drag = if (chuteOpen) Rds37Ballistics.CHUTE_HORIZ_DRAG else Rds37Ballistics.FREEFALL_HORIZ_DRAG
		var vx = deltaMovement.x * drag
		var vz = deltaMovement.z * drag
		if (guided) {
			val ticksLeft = MoabDelivery.ticksToGround(y - burstY, fallSpeed, terminal)
			val (ax, az) = Rds37Ballistics.guidanceAccel(x, z, vx, vz, guideX, guideZ, ticksLeft)
			vx += ax
			vz += az
		}

		deltaMovement = Vec3(vx, -fallSpeed, vz)
		move(MoverType.SELF, deltaMovement)
		entityData.set(DATA_PITCH, MoabDelivery.pitchFraction(stageTicks).toFloat())

		OrdnanceEntitySupport.spawnAerialSmoke(level, x, y + 0.8, z)
		OrdnanceEntitySupport.tickSiren(level, siren, tickCount, x, y, z)

		val afterGroundY = OrdnanceEntitySupport.findGroundBelowY(level, this)
		val afterBurstY = afterGroundY + entry.effectiveBurstHeight(afterGroundY, (level.maxBuildHeight - 1).toDouble())
		val reached = onGround() || verticalCollision || y <= afterBurstY
		val timedOut = tickCount >= aerialDeadlineTick
		if (reached || timedOut) {
			detonate(level, afterBurstY)
		}
	}

	override fun readAdditionalSaveData(tag: CompoundTag) {
		super.readAdditionalSaveData(tag)
		guided = if (tag.contains(TAG_GUIDED)) tag.getBoolean(TAG_GUIDED) else false
		guideX = if (tag.contains(TAG_GUIDE_X)) tag.getDouble(TAG_GUIDE_X) else 0.0
		guideZ = if (tag.contains(TAG_GUIDE_Z)) tag.getDouble(TAG_GUIDE_Z) else 0.0
		entityData.set(DATA_CHUTE_OPEN, if (tag.contains(TAG_CHUTE_OPEN)) tag.getBoolean(TAG_CHUTE_OPEN) else false)
	}

	override fun addAdditionalSaveData(tag: CompoundTag) {
		super.addAdditionalSaveData(tag)
		tag.putBoolean(TAG_GUIDED, guided)
		tag.putDouble(TAG_GUIDE_X, guideX)
		tag.putDouble(TAG_GUIDE_Z, guideZ)
		tag.putBoolean(TAG_CHUTE_OPEN, isChuteOpen())
	}

	companion object {
		private const val TAG_GUIDED = "Guided"
		private const val TAG_GUIDE_X = "GuideX"
		private const val TAG_GUIDE_Z = "GuideZ"
		private const val TAG_CHUTE_OPEN = "ChuteOpen"

		private val DATA_PITCH: EntityDataAccessor<Float> =
			SynchedEntityData.defineId(Rds37Entity::class.java, EntityDataSerializers.FLOAT)
		private val DATA_CHUTE_OPEN: EntityDataAccessor<Boolean> =
			SynchedEntityData.defineId(Rds37Entity::class.java, EntityDataSerializers.BOOLEAN)
	}
}

/**
 * 1-block SC 500 general-purpose contact bomb: no parachute, released by the Ju 87 Stuka along
 * its dive line under [DiveBombDelivery.BOMB_GRAVITY], detonating on ground contact.
 */
class Sc500Entity(
	type: EntityType<Sc500Entity>,
	level: Level,
) : AbstractOrdnanceEntity(type, level) {
	override val entry: OrdnanceEntry
		get() = OrdnanceRegistry.SC500

	constructor(level: Level, x: Double, y: Double, z: Double) : this(ModContent.SC500_ENTITY, level) {
		setPos(x, y, z)
	}

	override fun defineSynchedData(builder: SynchedEntityData.Builder) {
		super.defineSynchedData(builder)
		builder.define(DATA_PITCH_DEG, 0.0f)
	}

	fun bombPitchDeg(): Float = entityData.get(DATA_PITCH_DEG)

	fun setBombPitchDeg(pitchDeg: Float) {
		entityData.set(DATA_PITCH_DEG, if (pitchDeg.isFinite()) pitchDeg else 0.0f)
	}

	fun beginDiveRelease(vx: Double, vy: Double, vz: Double, yaw: Float) {
		setAerial(true)
		setParachute(false)
		setBombYaw(yaw)
		deltaMovement = Vec3(vx, vy, vz)
		updatePitchFromVelocity(vx, vy, vz)
	}

	private fun updatePitchFromVelocity(vx: Double, vy: Double, vz: Double) {
		val horiz = hypot(vx, vz)
		val pitch = Math.toDegrees(atan2(-vy, horiz)).toFloat()
		setBombPitchDeg(pitch)
	}

	override fun tickAerial(level: ServerLevel) {
		if (aerialDeadlineTick < 0) {
			aerialDeadlineTick = tickCount + MAX_DIVE_TICKS
		}
		val nextVel = Vec3(
			deltaMovement.x,
			deltaMovement.y - DiveBombDelivery.BOMB_GRAVITY,
			deltaMovement.z,
		)
		updatePitchFromVelocity(nextVel.x, nextVel.y, nextVel.z)

		val start = position()
		val end = start.add(nextVel)
		val hit = level.clip(
			ClipContext(
				start,
				end,
				ClipContext.Block.COLLIDER,
				ClipContext.Fluid.NONE,
				this,
			)
		)
		if (hit.type == HitResult.Type.BLOCK) {
			setPos(hit.location.x, hit.location.y, hit.location.z)
			detonate(level, hit.location.y)
			return
		}

		deltaMovement = nextVel
		move(MoverType.SELF, nextVel)
		OrdnanceEntitySupport.spawnAerialSmoke(level, x, y + 0.3, z)

		if (onGround() || verticalCollision || horizontalCollision || y <= level.minBuildHeight || tickCount >= aerialDeadlineTick) {
			detonate(level, y)
		}
	}

	override fun readAdditionalSaveData(tag: CompoundTag) {
		super.readAdditionalSaveData(tag)
		setBombPitchDeg(if (tag.contains(TAG_PITCH_DEG)) tag.getFloat(TAG_PITCH_DEG) else 0.0f)
	}

	override fun addAdditionalSaveData(tag: CompoundTag) {
		super.addAdditionalSaveData(tag)
		tag.putFloat(TAG_PITCH_DEG, bombPitchDeg())
	}

	companion object {
		private const val MAX_DIVE_TICKS: Int = 20 * 30
		private const val TAG_PITCH_DEG = "PitchDeg"

		private val DATA_PITCH_DEG: EntityDataAccessor<Float> =
			SynchedEntityData.defineId(Sc500Entity::class.java, EntityDataSerializers.FLOAT)
	}
}
