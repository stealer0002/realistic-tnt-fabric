package dev.realistictnt

import dev.realistictnt.core.DiveBombDelivery
import dev.realistictnt.core.MoabDelivery
import dev.realistictnt.core.OrdnanceRegistry
import net.minecraft.network.syncher.EntityDataAccessor
import net.minecraft.network.syncher.EntityDataSerializers
import net.minecraft.network.syncher.SynchedEntityData
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.entity.EntityType
import net.minecraft.world.level.Level
import net.minecraft.world.phys.Vec3
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin

/**
 * Junkers Ju 87 "Stuka" dive bomber delivering an [Sc500Entity].
 *
 * Orientation convention for synced angles:
 * - [planeYaw]: Minecraft horizontal yaw in degrees (`forward = (-sin yaw, cos yaw)`).
 * - [pitchDeg]: nose-down angle in degrees (`0` = level, `+75` = 75° dive, negative = nose-up climb).
 * - [rollDeg]: bank/roll angle in degrees (`0` = upright, `180` = inverted during roll-in).
 */
class StukaEntity(type: EntityType<StukaEntity>, level: Level) : AbstractStrikeAircraft(type, level) {
	enum class Phase { APPROACH, ROLL_IN, DIVE, PULL_OUT, DEPARTING }

	private var plan: DiveBombDelivery.DivePlan? = null
	private var phaseTicks: Int = 0
	private var currentSpeed: Double = DiveBombDelivery.LEVEL_SPEED
	private var pullOutStartPitchDeg: Double = DiveBombDelivery.DIVE_ANGLE_DEG
	private var powerMult: Float = 1.0f

	fun launch(
		divePlan: DiveBombDelivery.DivePlan,
		siren: Boolean,
		powerMult: Float,
	) {
		this.plan = divePlan
		headingX = divePlan.hx
		headingZ = divePlan.hz
		targetX = divePlan.targetX
		targetY = divePlan.targetY
		targetZ = divePlan.targetZ
		val entry = OrdnanceRegistry.SC500
		this.powerMult = if (powerMult.isFinite()) {
			powerMult.coerceIn(entry.minPowerMult, entry.maxPowerMult)
		} else {
			1.0f
		}
		phaseTicks = 0
		currentSpeed = DiveBombDelivery.LEVEL_SPEED

		val yaw = DiveBombDelivery.yawDegrees(divePlan.hx, divePlan.hz)
		entityData.set(DATA_YAW, yaw)
		entityData.set(DATA_PITCH, 0.0f)
		entityData.set(DATA_ROLL, 0.0f)
		entityData.set(DATA_DIVE_BRAKES, 0.0f)
		entityData.set(DATA_PHASE, Phase.APPROACH.ordinal)
		entityData.set(DATA_SPEED, currentSpeed.toFloat())
		entityData.set(DATA_SIREN, siren)

		(level() as? ServerLevel)?.let { updateTicket(it) }
		yRot = yaw
		deltaMovement = Vec3(divePlan.hx * currentSpeed, 0.0, divePlan.hz * currentSpeed)
	}

	override fun defineSynchedData(builder: SynchedEntityData.Builder) {
		builder.define(DATA_YAW, 0.0f)
		builder.define(DATA_PITCH, 0.0f)
		builder.define(DATA_ROLL, 0.0f)
		builder.define(DATA_DIVE_BRAKES, 0.0f)
		builder.define(DATA_PHASE, Phase.APPROACH.ordinal)
		builder.define(DATA_SPEED, DiveBombDelivery.LEVEL_SPEED.toFloat())
		builder.define(DATA_SIREN, true)
	}

	fun planeYaw(): Float = entityData.get(DATA_YAW)

	fun pitchDeg(): Float = entityData.get(DATA_PITCH)

	fun rollDeg(): Float = entityData.get(DATA_ROLL)

	fun diveBrakes(): Float = entityData.get(DATA_DIVE_BRAKES)

	fun phase(): Phase = Phase.entries[entityData.get(DATA_PHASE).coerceIn(0, Phase.entries.size - 1)]

	fun speed(): Float = entityData.get(DATA_SPEED)

	fun sirenEnabled(): Boolean = entityData.get(DATA_SIREN)

	override fun tick() {
		super.tick()
		val serverLevel = level() as? ServerLevel ?: return
		val activePlan = plan ?: run {
			discard()
			return
		}

		yRot = planeYaw()
		phaseTicks++

		when (phase()) {
			Phase.APPROACH -> tickApproach(activePlan)
			Phase.ROLL_IN -> tickRollIn(activePlan)
			Phase.DIVE -> tickDive(serverLevel, activePlan)
			Phase.PULL_OUT -> tickPullOut(serverLevel, activePlan)
			Phase.DEPARTING -> tickDeparting(serverLevel)
		}

		updateTicket(serverLevel)
		if (tickCount > MAX_AGE_TICKS) {
			discard()
		}
	}

	private fun tickApproach(p: DiveBombDelivery.DivePlan) {
		currentSpeed = DiveBombDelivery.LEVEL_SPEED
		val vx = p.hx * currentSpeed
		val vz = p.hz * currentSpeed
		setPos(x + vx, p.approachY, z + vz)
		deltaMovement = Vec3(vx, 0.0, vz)
		syncFlightState(pitchDeg = 0.0f, rollDeg = 0.0f, brakes = 0.0f, speed = currentSpeed)

		val diveDrop = p.approachY - p.releaseY
		val rollLead = if (diveDrop > 20.0) min(24.0, diveDrop * 0.2) else 0.0
		val remaining = (p.diveStartX - x) * p.hx + (p.diveStartZ - z) * p.hz
		if (remaining <= rollLead) {
			transitionTo(if (diveDrop > 20.0) Phase.ROLL_IN else Phase.DIVE)
		}
	}

	private fun tickRollIn(p: DiveBombDelivery.DivePlan) {
		val t = phaseTicks.toDouble() / DiveBombDelivery.ROLL_IN_TICKS.toDouble()
		val s = MoabDelivery.smooth(t)
		currentSpeed = DiveBombDelivery.LEVEL_SPEED + (DiveBombDelivery.DIVE_START_SPEED - DiveBombDelivery.LEVEL_SPEED) * s
		val pitch = (p.diveAngleDeg * 0.55 * s)
		val roll = (180.0 * s).toFloat()
		val brakes = s.toFloat()

		val pitchRad = Math.toRadians(pitch)
		val vx = p.hx * cos(pitchRad) * currentSpeed
		val vy = -sin(pitchRad) * currentSpeed
		val vz = p.hz * cos(pitchRad) * currentSpeed
		setPos(x + vx, y + vy, z + vz)
		deltaMovement = Vec3(vx, vy, vz)
		syncFlightState(pitchDeg = pitch.toFloat(), rollDeg = roll, brakes = brakes, speed = currentSpeed)

		if (phaseTicks >= DiveBombDelivery.ROLL_IN_TICKS || y <= p.releaseY + 8.0) {
			transitionTo(Phase.DIVE)
		}
	}

	private fun tickDive(level: ServerLevel, p: DiveBombDelivery.DivePlan) {
		val rollProgress = MoabDelivery.smooth(phaseTicks.toDouble() / ROLL_RECOVER_TICKS.toDouble())
		val roll = ((180.0 + 180.0 * rollProgress) % 360.0).toFloat()
		currentSpeed = min(DiveBombDelivery.DIVE_MAX_SPEED, currentSpeed + DIVE_ACCEL_PER_TICK)

		val dx = p.releaseX - x
		val dy = p.releaseY - y
		val dz = p.releaseZ - z
		val dist = sqrtLen(dx, dy, dz)
		val horiz = hypot(dx, dz)
		val pitch = if (dist > 1e-6) Math.toDegrees(atan2(-dy, horiz)) else p.diveAngleDeg

		if (dist <= currentSpeed || y <= p.releaseY) {
			setPos(p.releaseX, p.releaseY, p.releaseZ)
			deltaMovement = Vec3(p.releaseVx, p.releaseVy, p.releaseVz)
			syncFlightState(pitchDeg = pitch.toFloat(), rollDeg = 0.0f, brakes = 1.0f, speed = currentSpeed)
			releaseBomb(level, p)
			pullOutStartPitchDeg = pitch
			transitionTo(Phase.PULL_OUT)
			return
		}

		val scale = currentSpeed / dist
		val vx = dx * scale
		val vy = dy * scale
		val vz = dz * scale
		setPos(x + vx, y + vy, z + vz)
		deltaMovement = Vec3(vx, vy, vz)
		syncFlightState(pitchDeg = pitch.toFloat(), rollDeg = roll, brakes = 1.0f, speed = currentSpeed)
	}

	private fun tickPullOut(level: ServerLevel, p: DiveBombDelivery.DivePlan) {
		val t = phaseTicks.toDouble() / DiveBombDelivery.PULL_OUT_TICKS.toDouble()
		val s = MoabDelivery.smooth(t)
		currentSpeed = DiveBombDelivery.DIVE_MAX_SPEED + (DiveBombDelivery.LEVEL_SPEED - DiveBombDelivery.DIVE_MAX_SPEED) * s
		val pitch = pullOutStartPitchDeg + (CLIMB_PITCH_DEG - pullOutStartPitchDeg) * s
		val brakes = (1.0 - s).toFloat()

		val pitchRad = Math.toRadians(pitch)
		val vx = p.hx * cos(pitchRad) * currentSpeed
		val vy = -sin(pitchRad) * currentSpeed
		val vz = p.hz * cos(pitchRad) * currentSpeed
		val nextY = min(y + vy, (level.maxY - 6).toDouble())
		setPos(x + vx, nextY, z + vz)
		deltaMovement = Vec3(vx, nextY - y, vz)
		syncFlightState(pitchDeg = pitch.toFloat(), rollDeg = 0.0f, brakes = brakes, speed = currentSpeed)

		if (phaseTicks >= DiveBombDelivery.PULL_OUT_TICKS) {
			transitionTo(Phase.DEPARTING)
		}
	}

	private fun tickDeparting(level: ServerLevel) {
		currentSpeed = DiveBombDelivery.LEVEL_SPEED
		val ceilingY = (level.maxY - 10).toDouble()
		val pitch = if (y >= ceilingY) 0.0 else DEPART_CLIMB_PITCH_DEG
		val pitchRad = Math.toRadians(pitch)
		val vx = headingX * cos(pitchRad) * currentSpeed
		val vy = -sin(pitchRad) * currentSpeed
		val vz = headingZ * cos(pitchRad) * currentSpeed
		val nextY = min(y + vy, (level.maxY - 6).toDouble())
		setPos(x + vx, nextY, z + vz)
		deltaMovement = Vec3(vx, nextY - y, vz)
		syncFlightState(pitchDeg = pitch.toFloat(), rollDeg = 0.0f, brakes = 0.0f, speed = currentSpeed)

		if (alongTrack() >= DiveBombDelivery.DEPART_BLOCKS) {
			discard()
		}
	}

	private fun releaseBomb(level: ServerLevel, p: DiveBombDelivery.DivePlan) {
		val bomb = Sc500Entity(level, p.releaseX, p.releaseY, p.releaseZ).apply {
			setPowerMult(this@StukaEntity.powerMult)
			beginDiveRelease(p.releaseVx, p.releaseVy, p.releaseVz, this@StukaEntity.planeYaw())
		}
		level.addFreshEntity(bomb)
	}

	private fun transitionTo(next: Phase) {
		entityData.set(DATA_PHASE, next.ordinal)
		phaseTicks = 0
	}

	private fun syncFlightState(pitchDeg: Float, rollDeg: Float, brakes: Float, speed: Double) {
		entityData.set(DATA_PITCH, pitchDeg)
		entityData.set(DATA_ROLL, rollDeg)
		entityData.set(DATA_DIVE_BRAKES, brakes.coerceIn(0.0f, 1.0f))
		entityData.set(DATA_SPEED, speed.toFloat())
	}

	private fun sqrtLen(dx: Double, dy: Double, dz: Double): Double =
		kotlin.math.sqrt(dx * dx + dy * dy + dz * dz)

	companion object {
		private const val ROLL_RECOVER_TICKS: Int = 12
		private const val DIVE_ACCEL_PER_TICK: Double = 0.16
		private const val CLIMB_PITCH_DEG: Double = -16.0
		private const val DEPART_CLIMB_PITCH_DEG: Double = -12.0

		private val DATA_YAW: EntityDataAccessor<Float> =
			SynchedEntityData.defineId(StukaEntity::class.java, EntityDataSerializers.FLOAT)
		private val DATA_PITCH: EntityDataAccessor<Float> =
			SynchedEntityData.defineId(StukaEntity::class.java, EntityDataSerializers.FLOAT)
		private val DATA_ROLL: EntityDataAccessor<Float> =
			SynchedEntityData.defineId(StukaEntity::class.java, EntityDataSerializers.FLOAT)
		private val DATA_DIVE_BRAKES: EntityDataAccessor<Float> =
			SynchedEntityData.defineId(StukaEntity::class.java, EntityDataSerializers.FLOAT)
		private val DATA_PHASE: EntityDataAccessor<Int> =
			SynchedEntityData.defineId(StukaEntity::class.java, EntityDataSerializers.INT)
		private val DATA_SPEED: EntityDataAccessor<Float> =
			SynchedEntityData.defineId(StukaEntity::class.java, EntityDataSerializers.FLOAT)
		private val DATA_SIREN: EntityDataAccessor<Boolean> =
			SynchedEntityData.defineId(StukaEntity::class.java, EntityDataSerializers.BOOLEAN)
	}
}
