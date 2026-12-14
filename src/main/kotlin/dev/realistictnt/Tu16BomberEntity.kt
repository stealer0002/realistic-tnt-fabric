package dev.realistictnt

import dev.realistictnt.core.OrdnanceEntry
import dev.realistictnt.core.OrdnanceRegistry
import dev.realistictnt.core.OrdnanceSpec
import net.minecraft.nbt.CompoundTag
import net.minecraft.network.syncher.EntityDataAccessor
import net.minecraft.network.syncher.EntityDataSerializers
import net.minecraft.network.syncher.SynchedEntityData
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.damagesource.DamageSource
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.EntityType
import net.minecraft.world.level.Level
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import kotlin.math.atan2
import kotlin.math.max

/**
 * Shared chunk-ticketed, non-persisted strike aircraft base for [Tu16BomberEntity] and [StukaEntity].
 */
abstract class AbstractStrikeAircraft(
	type: EntityType<out AbstractStrikeAircraft>,
	level: Level,
) : Entity(type, level) {
	protected var headingX: Double = 1.0
	protected var headingZ: Double = 0.0
	protected var targetX: Double = 0.0
	protected var targetY: Double = 0.0
	protected var targetZ: Double = 0.0

	init {
		noPhysics = true
		setNoGravity(true)
	}

	override fun getMovementEmission(): MovementEmission = MovementEmission.NONE

	override fun isPickable(): Boolean = false

	override fun isAttackable(): Boolean = false

	override fun isInvulnerable(): Boolean = true

	override fun hurt(source: DamageSource, amount: Float): Boolean = false

	override fun shouldBeSaved(): Boolean = false

	override fun shouldRenderAtSqrDistance(distanceSq: Double): Boolean =
		distanceSq < RENDER_RANGE * RENDER_RANGE

	override fun shouldRender(cameraX: Double, cameraY: Double, cameraZ: Double): Boolean {
		val dx = x - cameraX
		val dy = y - cameraY
		val dz = z - cameraZ
		return dx * dx + dy * dy + dz * dz < RENDER_RANGE * RENDER_RANGE
	}

	fun yawDegrees(): Float = Math.toDegrees(atan2(-headingX, headingZ)).toFloat()

	protected fun alongTrack(): Double = (x - targetX) * headingX + (z - targetZ) * headingZ

	protected fun updateTicket(level: ServerLevel) = StrikeChunkHolds.followAircraft(level, this)

	override fun remove(reason: RemovalReason) {
		StrikeChunkHolds.forgetAircraft(this)
		super.remove(reason)
	}

	override fun readAdditionalSaveData(tag: CompoundTag) {
		// Not persisted: shouldBeSaved() is false.
	}

	override fun addAdditionalSaveData(tag: CompoundTag) {
		// Not persisted.
	}

	companion object {
		const val TICKET_RADIUS: Int = 3
		const val RENDER_RANGE: Double = 1024.0
		const val MAX_AGE_TICKS: Int = 20 * 60
	}
}

/**
 * Tupolev Tu-16 Badger jet bomber delivering the RDS-37 thermonuclear bomb from its bomb bay.
 * Flies level high above the RDS-37 burst altitude and releases over the computed ballistic/drag lead point.
 */
open class Tu16BomberEntity(type: EntityType<out Tu16BomberEntity>, level: Level) : AbstractStrikeAircraft(type, level) {
	/** The bomb this bomber carries. [B36BomberEntity] overrides it with the Mk 16. */
	open val entry: OrdnanceEntry
		get() = OrdnanceRegistry.RDS37

	protected open fun createBomb(level: ServerLevel, x: Double, y: Double, z: Double): Rds37Entity =
		Rds37Entity(level, x, y, z)

	enum class Phase { APPROACH, RELEASE, DEPARTING }

	private var released: Boolean = false
	private var releaseTick: Int = -1
	private var releaseLead: Double = 0.0
	private var siren: Boolean = true
	private var parachute: Boolean = true
	private var dropSpeed: Float = 1.0f
	private var powerMult: Float = 1.0f

	override fun getBoundingBoxForCulling(): AABB = boundingBox.inflate(30.0, 20.0, 30.0)

	fun launch(
		hx: Double,
		hz: Double,
		targetX: Double,
		targetY: Double,
		targetZ: Double,
		siren: Boolean,
		parachute: Boolean,
		dropSpeed: Float,
		powerMult: Float,
	) {
		headingX = hx
		headingZ = hz
		this.targetX = targetX
		this.targetY = targetY
		this.targetZ = targetZ
		this.siren = siren
		this.parachute = parachute
		this.dropSpeed = if (dropSpeed.isFinite()) {
			dropSpeed.coerceIn(OrdnanceSpec.MIN_DROP_SPEED, OrdnanceSpec.MAX_DROP_SPEED)
		} else {
			1.0f
		}
		this.powerMult = if (powerMult.isFinite()) {
			powerMult.coerceIn(entry.minPowerMult, entry.maxPowerMult)
		} else {
			1.0f
		}
		val burstY = targetY + entry.effectiveBurstHeight(targetY, (level().maxBuildHeight - 1).toDouble())
		releaseLead = Rds37Ballistics.releaseLead(
			startY = y - BELLY_DROP_OFFSET,
			burstY = burstY,
			forwardSpeed = SPEED,
			hasParachute = this.parachute,
			dropSpeedMult = this.dropSpeed,
		)

		val yaw = yawDegrees()
		entityData.set(DATA_YAW, yaw)
		entityData.set(DATA_PHASE, Phase.APPROACH.ordinal)
		(level() as? ServerLevel)?.let { updateTicket(it) }
		yRot = yaw
		deltaMovement = Vec3(hx * SPEED, 0.0, hz * SPEED)
	}

	override fun defineSynchedData(builder: SynchedEntityData.Builder) {
		builder.define(DATA_YAW, 0.0f)
		builder.define(DATA_PHASE, Phase.APPROACH.ordinal)
	}

	fun planeYaw(): Float = entityData.get(DATA_YAW)

	fun phase(): Phase = Phase.entries[entityData.get(DATA_PHASE).coerceIn(0, Phase.entries.size - 1)]

	override fun tick() {
		super.tick()
		val serverLevel = level() as? ServerLevel ?: return

		// Clamp the final approach step so the plane lands exactly on the release point.
		val toRelease = -releaseLead - alongTrack()
		val step = if (!released && toRelease > 0.0 && toRelease < SPEED) toRelease else SPEED
		setPos(x + headingX * step, y, z + headingZ * step)
		deltaMovement = Vec3(headingX * SPEED, 0.0, headingZ * SPEED)
		yRot = planeYaw()
		updateTicket(serverLevel)

		val along = alongTrack()
		val releaseAlong = -releaseLead
		val ticksToRelease = (releaseAlong - along) / SPEED
		if (!released && ticksToRelease <= 1e-6) {
			release(serverLevel)
		}

		val phase = when {
			released && tickCount - releaseTick > BAY_CLOSE_TICKS -> Phase.DEPARTING
			released || ticksToRelease <= BAY_OPEN_LEAD_TICKS -> Phase.RELEASE
			else -> Phase.APPROACH
		}
		entityData.set(DATA_PHASE, phase.ordinal)

		if (along >= DEPART_BLOCKS || tickCount > MAX_AGE_TICKS) {
			discard()
		}
	}

	private fun release(level: ServerLevel) {
		released = true
		releaseTick = tickCount
		val rds37 = createBomb(level, x, y - BELLY_DROP_OFFSET, z).apply {
			setParachute(this@Tu16BomberEntity.parachute)
			siren = this@Tu16BomberEntity.siren
			dropSpeed = this@Tu16BomberEntity.dropSpeed
			setPowerMult(this@Tu16BomberEntity.powerMult)
			setBombYaw(this@Tu16BomberEntity.yRot)
			setFuse(400)
			deltaMovement = this@Tu16BomberEntity.deltaMovement
			beginFreefall(targetX, targetZ)
		}
		if (level.addFreshEntity(rds37)) StrikeChunkHolds.onDrop(this, rds37)
	}

	companion object {
		const val SPEED: Double = 5.0
		const val APPROACH_BLOCKS: Double = 420.0
		const val DEPART_BLOCKS: Double = 500.0
		const val BELLY_DROP_OFFSET: Double = 2.0
		const val ALTITUDE_MARGIN_ABOVE_BURST: Double = 60.0
		private const val BAY_OPEN_LEAD_TICKS: Double = 10.0
		private const val BAY_CLOSE_TICKS: Int = 10

		private val DATA_YAW: EntityDataAccessor<Float> =
			SynchedEntityData.defineId(Tu16BomberEntity::class.java, EntityDataSerializers.FLOAT)
		private val DATA_PHASE: EntityDataAccessor<Int> =
			SynchedEntityData.defineId(Tu16BomberEntity::class.java, EntityDataSerializers.INT)

		data class FlightStart(val startX: Double, val startY: Double, val startZ: Double)

		fun computeFlightStart(
			targetX: Double,
			targetY: Double,
			targetZ: Double,
			hx: Double,
			hz: Double,
			dropAltitude: Int,
			parachute: Boolean,
			dropSpeed: Float,
			minBuildY: Int,
			maxBuildY: Int,
			entry: OrdnanceEntry = OrdnanceRegistry.RDS37,
		): FlightStart {
			val burstHeight = entry.effectiveBurstHeight(targetY, maxBuildY.toDouble())
			val burstY = targetY + burstHeight
			val minY = (minBuildY + 4).toDouble()
			val maxY = (maxBuildY - 6).toDouble().coerceAtLeast(minY)
			val desiredAlt = max(dropAltitude.toDouble(), burstHeight + ALTITUDE_MARGIN_ABOVE_BURST)
			val startY = (targetY + desiredAlt).coerceIn(minY, maxY)
			val lead = Rds37Ballistics.releaseLead(
				startY = startY - BELLY_DROP_OFFSET,
				burstY = burstY,
				forwardSpeed = SPEED,
				hasParachute = parachute,
				dropSpeedMult = dropSpeed,
			)
			val startX = targetX - hx * (lead + APPROACH_BLOCKS)
			val startZ = targetZ - hz * (lead + APPROACH_BLOCKS)
			return FlightStart(startX, startY, startZ)
		}
	}
}

/**
 * Convair B-36 Peacemaker delivering the Mk 16 (EC-16). Only one B-36 was modified to carry it.
 * Same level release over the ballistic lead point as the [Tu16BomberEntity].
 */
class B36BomberEntity(type: EntityType<B36BomberEntity>, level: Level) : Tu16BomberEntity(type, level) {
	override val entry: OrdnanceEntry
		get() = OrdnanceRegistry.MK16

	override fun getBoundingBoxForCulling(): AABB = boundingBox.inflate(45.0, 20.0, 45.0)

	override fun createBomb(level: ServerLevel, x: Double, y: Double, z: Double): Rds37Entity =
		Mk16Entity(level, x, y, z)
}
