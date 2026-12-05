package dev.realistictnt

import dev.realistictnt.core.OrdnanceRegistry
import dev.realistictnt.core.OrdnanceSpec
import net.minecraft.network.syncher.EntityDataAccessor
import net.minecraft.world.damagesource.DamageSource
import net.minecraft.network.syncher.EntityDataSerializers
import net.minecraft.network.syncher.SynchedEntityData
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.EntityType
import net.minecraft.world.entity.MoverType
import net.minecraft.world.level.ChunkPos
import net.minecraft.world.level.Level
import net.minecraft.world.level.storage.ValueInput
import net.minecraft.world.level.storage.ValueOutput
import dev.realistictnt.core.MoabDelivery
import net.minecraft.world.phys.Vec3
import kotlin.math.atan2

/**
 * The MC-130 that carries a MOAB to its release point. It flies straight and level at [SPEED]
 * blocks per tick, passes the target along the heading it was launched with, opens the rear ramp
 * shortly before the release point, and drops the bomb through the ramp. It never leaves a
 * saved entity behind: it is not saved, it discards itself after it has flown past the target, and
 * it keeps its own chunks loaded while it flies.
 *
 * The bomb leaves the ramp in the EXTRACTION stage and is then guided onto the aim point (see
 * MoabEntity and MoabDelivery). The plane releases it [MoabDelivery.extractionDrift] blocks before the
 * aim point, because the bomb keeps about that much of the plane's speed while the chute drags it out.
 */
class CargoPlaneEntity(type: EntityType<CargoPlaneEntity>, level: Level) : Entity(type, level) {
	/** Flight phase, synced so the renderer and the client effects can follow it. */
	enum class Phase { APPROACH, RAMP_OPENING, RELEASE, DEPARTING }

	private var headingX: Double = 1.0
	private var headingZ: Double = 0.0
	private var targetX: Double = 0.0
	private var targetZ: Double = 0.0
	private var released: Boolean = false
	private var releaseTick: Int = -1
	private var ticketChunk: ChunkPos? = null

	var ordnanceId: String
		get() = entityData.get(DATA_ORDNANCE_ID)
		private set(value) {
			entityData.set(DATA_ORDNANCE_ID, OrdnanceRegistry.resolveOrDefault(value).id)
		}
	private var siren: Boolean = true
	private var parachute: Boolean = true
	private var dropSpeed: Float = 1.0f
	private var powerMult: Float = 1.0f

	init {
		noPhysics = true
		setNoGravity(true)
	}

	/**
	 * Server-side setup, called before the plane is added to the level. The plane starts
	 * [APPROACH_BLOCKS] behind the release point and flies along the unit heading (hx, hz).
	 * [targetX]/[targetZ] is the bomb's aim point.
	 */
	fun launch(
		hx: Double,
		hz: Double,
		targetX: Double,
		targetZ: Double,
		ordnanceId: String,
		siren: Boolean,
		parachute: Boolean,
		dropSpeed: Float,
		powerMult: Float,
	) {
		headingX = hx
		headingZ = hz
		this.targetX = targetX
		this.targetZ = targetZ
		this.ordnanceId = OrdnanceRegistry.resolveOrDefault(ordnanceId).id
		this.siren = siren
		this.parachute = parachute
		this.dropSpeed = if (dropSpeed.isFinite()) dropSpeed.coerceIn(OrdnanceSpec.MIN_DROP_SPEED, OrdnanceSpec.MAX_DROP_SPEED) else 1.0f
		this.powerMult = if (powerMult.isFinite()) powerMult.coerceIn(OrdnanceSpec.MIN_POWER_MULT, OrdnanceSpec.MAX_POWER_MULT) else 1.0f
		val yaw = yawDegrees()
		entityData.set(DATA_YAW, yaw)
		// Ticket the start chunk now: until its chunk is entity-ticking the plane stays hidden from the
		// level, and its own tick (which would add the ticket) never runs.
		(level() as? ServerLevel)?.let { updateTicket(it) }
		yRot = yaw
		deltaMovement = Vec3(hx * SPEED, 0.0, hz * SPEED)
	}

	override fun defineSynchedData(builder: SynchedEntityData.Builder) {
		builder.define(DATA_YAW, 0.0f)
		builder.define(DATA_PHASE, Phase.APPROACH.ordinal)
		builder.define(DATA_RAMP, 0.0f)
		builder.define(DATA_ORDNANCE_ID, OrdnanceRegistry.MOAB.id)
	}

	override fun getMovementEmission(): MovementEmission = MovementEmission.NONE

	override fun isPickable(): Boolean = false

	override fun isAttackable(): Boolean = false

	override fun isInvulnerable(): Boolean = true

	override fun hurtServer(level: ServerLevel, source: DamageSource, amount: Float): Boolean = false

	override fun shouldBeSaved(): Boolean = false

	override fun shouldRenderAtSqrDistance(distanceSq: Double): Boolean = distanceSq < RENDER_RANGE * RENDER_RANGE

	override fun shouldRender(cameraX: Double, cameraY: Double, cameraZ: Double): Boolean {
		val dx = x - cameraX
		val dy = y - cameraY
		val dz = z - cameraZ
		return dx * dx + dy * dy + dz * dz < RENDER_RANGE * RENDER_RANGE
	}

	/** Yaw in Minecraft convention: forward is (-sin yaw, cos yaw). */
	fun yawDegrees(): Float = Math.toDegrees(atan2(-headingX, headingZ)).toFloat()

	fun planeYaw(): Float = entityData.get(DATA_YAW)

	fun phase(): Phase = Phase.entries[entityData.get(DATA_PHASE).coerceIn(0, Phase.entries.size - 1)]

	/** 0 = ramp closed, 1 = ramp fully lowered. Synced for the model. */
	fun rampOpen(): Float = entityData.get(DATA_RAMP)

	fun ordnanceId(): String = entityData.get(DATA_ORDNANCE_ID)

	override fun tick() {
		super.tick()
		if (level() !is ServerLevel) return
		val serverLevel = level() as ServerLevel

		setPos(x + headingX * SPEED, y, z + headingZ * SPEED)
		deltaMovement = Vec3(headingX * SPEED, 0.0, headingZ * SPEED)
		yRot = planeYaw()
		updateTicket(serverLevel)

		val along = alongTrack()
		val ticksToRelease = (RELEASE_ALONG - along) / SPEED
		if (!released && ticksToRelease <= 0.0) {
			release(serverLevel)
		}

		val phase = when {
			released -> Phase.DEPARTING
			ticksToRelease > RAMP_OPEN_LEAD_TICKS -> Phase.APPROACH
			else -> Phase.RAMP_OPENING
		}
		entityData.set(DATA_PHASE, phase.ordinal)
		entityData.set(DATA_RAMP, rampOpenFraction(ticksToRelease))

		if (along >= DEPART_BLOCKS || tickCount > MAX_AGE_TICKS) {
			discard()
		}
	}

	/** Distance of the plane centre past the target along the heading, in blocks. */
	private fun alongTrack(): Double = (x - targetX) * headingX + (z - targetZ) * headingZ

	private fun rampOpenFraction(ticksToRelease: Double): Float {
		if (released) {
			val sinceRelease = (tickCount - releaseTick).toDouble()
			return (1.0 - smooth(sinceRelease / RAMP_MOVE_TICKS)).toFloat()
		}
		return smooth((RAMP_OPEN_LEAD_TICKS - ticksToRelease) / RAMP_MOVE_TICKS).toFloat()
	}

	/**
	 * The ramp is at the plane's tail. The bomb leaves the ramp where the hinge crosses the release point,
	 * [MoabDelivery.extractionDrift] blocks before the aim point, at the plane's altitude and speed. The
	 * extraction stage then carries it onto the aim point.
	 */
	private fun release(level: ServerLevel) {
		released = true
		releaseTick = tickCount
		val lead = MoabDelivery.extractionDrift(SPEED)
		val rx = targetX - headingX * lead
		val rz = targetZ - headingZ * lead
		val bomb: Entity = if (ordnanceId == OrdnanceRegistry.TROCANO.id) {
			TrocanoEntity(level, rx, y, rz).apply {
				setParachute(parachute)
				siren = this@CargoPlaneEntity.siren
				dropSpeed = this@CargoPlaneEntity.dropSpeed
				setPowerMult(powerMult)
				setBombYaw(this@CargoPlaneEntity.yRot)
				setFuse(400)
				deltaMovement = this@CargoPlaneEntity.deltaMovement
				beginExtraction(targetX, targetZ)
			}
		} else {
			MoabEntity(level, rx, y, rz).apply {
				ordnanceId = this@CargoPlaneEntity.ordnanceId
				setParachute(parachute)
				siren = this@CargoPlaneEntity.siren
				dropSpeed = this@CargoPlaneEntity.dropSpeed
				setPowerMult(powerMult)
				setBombYaw(this@CargoPlaneEntity.yRot)
				setFuse(400)
				deltaMovement = this@CargoPlaneEntity.deltaMovement
				beginExtraction(targetX, targetZ)
			}
		}
		level.addFreshEntity(bomb)
	}

	private fun updateTicket(level: ServerLevel) {
		val chunk = ChunkPos(blockX shr 4, blockZ shr 4)
		val previous = ticketChunk
		if (previous == chunk) return
		if (previous != null) {
			level.chunkSource.removeTicketWithRadius(ModContent.CARGO_PLANE_TICKET, previous, TICKET_RADIUS)
		}
		level.chunkSource.addTicketWithRadius(ModContent.CARGO_PLANE_TICKET, chunk, TICKET_RADIUS)
		ticketChunk = chunk
	}

	override fun remove(reason: RemovalReason) {
		val chunk = ticketChunk
		val serverLevel = level() as? ServerLevel
		if (chunk != null && serverLevel != null) {
			serverLevel.chunkSource.removeTicketWithRadius(ModContent.CARGO_PLANE_TICKET, chunk, TICKET_RADIUS)
		}
		ticketChunk = null
		super.remove(reason)
	}

	override fun readAdditionalSaveData(input: ValueInput) {
		// Not persisted: shouldBeSaved() is false, so a reload never resumes a half-finished flight.
	}

	override fun addAdditionalSaveData(output: ValueOutput) {
		// Not persisted.
	}

	companion object {
		/** Ground speed in blocks per tick (5 blocks/tick is about 100 m/s, the MC-130 drop-run speed). */
		const val SPEED: Double = 5.0

		/** Distance the plane flies from the start point to the release point. */
		const val APPROACH_BLOCKS: Double = 420.0

		/** Ramp hinge sits this far behind the plane centre. */
		const val RAMP_AFT: Double = 10.0

		/**
		 * Along-track position of the plane centre (measured from the aim point) at release. The hinge then
		 * sits [MoabDelivery.extractionDrift] blocks before the aim point.
		 */
		val RELEASE_ALONG: Double = RAMP_AFT - MoabDelivery.extractionDrift(SPEED)

		/** The ramp starts opening this many ticks before release and is fully down about 20 ticks before it. */
		const val RAMP_OPEN_LEAD_TICKS: Double = 60.0
		const val RAMP_MOVE_TICKS: Double = 40.0

		/** Plane is discarded once its centre is this far past the target. */
		const val DEPART_BLOCKS: Double = 500.0

		/** Hard safety limit: the plane never lives longer than this, whatever happens. */
		const val MAX_AGE_TICKS: Int = 20 * 60

		/** Chunk ticket radius around the plane so it keeps ticking while it crosses unloaded chunks. */
		const val TICKET_RADIUS: Int = 3

		/** Blocks at which the plane model is still drawn (the shot framing is about 150 blocks). */
		const val RENDER_RANGE: Double = 1024.0

		private val DATA_YAW: EntityDataAccessor<Float> =
			SynchedEntityData.defineId(CargoPlaneEntity::class.java, EntityDataSerializers.FLOAT)
		private val DATA_PHASE: EntityDataAccessor<Int> =
			SynchedEntityData.defineId(CargoPlaneEntity::class.java, EntityDataSerializers.INT)
		private val DATA_RAMP: EntityDataAccessor<Float> =
			SynchedEntityData.defineId(CargoPlaneEntity::class.java, EntityDataSerializers.FLOAT)
		private val DATA_ORDNANCE_ID: EntityDataAccessor<String> =
			SynchedEntityData.defineId(CargoPlaneEntity::class.java, EntityDataSerializers.STRING)

		/** Start position for a plane that reaches the release point after [APPROACH_BLOCKS]. */
		fun startX(targetX: Double, hx: Double): Double = targetX + hx * (RELEASE_ALONG - APPROACH_BLOCKS)

		fun startZ(targetZ: Double, hz: Double): Double = targetZ + hz * (RELEASE_ALONG - APPROACH_BLOCKS)

		/** Smoothstep on [0, 1], clamped. */
		fun smooth(t: Double): Double {
			val c = t.coerceIn(0.0, 1.0)
			return c * c * (3.0 - 2.0 * c)
		}
	}
}
