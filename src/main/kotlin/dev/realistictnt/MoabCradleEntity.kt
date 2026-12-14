package dev.realistictnt

import dev.realistictnt.core.MoabDelivery
import dev.realistictnt.core.OrdnanceRegistry
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.nbt.CompoundTag
import net.minecraft.network.syncher.EntityDataAccessor
import net.minecraft.network.syncher.EntityDataSerializers
import net.minecraft.network.syncher.SynchedEntityData
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.damagesource.DamageSource
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.EntityType
import net.minecraft.world.entity.MoverType
import net.minecraft.world.level.Level
import net.minecraft.world.level.levelgen.Heightmap
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3

/**
 * The empty cradle (pallet) of a MOAB drop and the extraction chute that still hangs from it. It is
 * left behind when the bomb separates: it drifts on with the drag it inherited and sinks at
 * [MoabDelivery.CRADLE_DESCENT] under its canopy. It removes itself with a small puff when it lands,
 * or after [MoabDelivery.CRADLE_LIFETIME_TICKS] at the latest. It is never saved, so it cannot survive
 * a reload.
 */
class MoabCradleEntity(type: EntityType<MoabCradleEntity>, level: Level) : Entity(type, level) {
	private var driftX: Double = 0.0
	private var driftZ: Double = 0.0

	init {
		setNoGravity(true)
	}

	constructor(level: Level, x: Double, y: Double, z: Double) : this(ModContent.MOAB_CRADLE_ENTITY, level) {
		setPos(x, y, z)
	}

	override fun defineSynchedData(builder: SynchedEntityData.Builder) {
		builder.define(DATA_YAW, 0.0f)
		builder.define(DATA_ORDNANCE_ID, OrdnanceRegistry.MOAB.id)
	}

	/** Sets the heading (Minecraft yaw) and the horizontal drift the cradle inherits from the bomb. */
	fun launch(yaw: Float, vx: Double, vz: Double) {
		val safeYaw = if (yaw.isFinite()) yaw else 0.0f
		entityData.set(DATA_YAW, safeYaw)
		yRot = safeYaw
		driftX = if (vx.isFinite()) vx else 0.0
		driftZ = if (vz.isFinite()) vz else 0.0
	}

	fun cradleYaw(): Float = entityData.get(DATA_YAW)

	/** Id of the ordnance this cradle carried; picks the matching parachute model on the client. */
	var ordnanceId: String
		get() = entityData.get(DATA_ORDNANCE_ID)
		set(value) {
			entityData.set(DATA_ORDNANCE_ID, OrdnanceRegistry.resolveOrDefault(value).id)
		}

	override fun getMovementEmission(): MovementEmission = MovementEmission.NONE

	override fun isPickable(): Boolean = false

	override fun isAttackable(): Boolean = false

	override fun isInvulnerable(): Boolean = true

	override fun hurt(source: DamageSource, amount: Float): Boolean = false

	override fun getBoundingBoxForCulling(): AABB = boundingBox.inflate(4.0, 8.0, 4.0)

	override fun shouldBeSaved(): Boolean = false

	override fun tick() {
		super.tick()
		val serverLevel = level() as? ServerLevel ?: return

		if (tickCount >= MoabDelivery.CRADLE_LIFETIME_TICKS) {
			puff(serverLevel)
			discard()
			return
		}

		move(MoverType.SELF, Vec3(driftX, -MoabDelivery.CRADLE_DESCENT, driftZ))
		driftX *= MoabDelivery.EXTRACTION_DRAG
		driftZ *= MoabDelivery.EXTRACTION_DRAG

		val surface = serverLevel.getHeight(Heightmap.Types.MOTION_BLOCKING, blockX, blockZ).toDouble()
		if (onGround() || verticalCollision || y <= surface) {
			puff(serverLevel)
			discard()
		}
	}

	private fun puff(level: ServerLevel) {
		OrdnanceEntitySupport.sendLongDistanceParticles(level, ParticleTypes.CLOUD, x, y + 0.6, z, 14, 1.2, 0.3, 1.2, 0.02)
	}

	override fun readAdditionalSaveData(tag: CompoundTag) {
		// Not normally persisted (shouldBeSaved() is false); kept so old or forced saves load as MOAB.
		ordnanceId = if (tag.contains(TAG_ORDNANCE_ID)) tag.getString(TAG_ORDNANCE_ID) else OrdnanceRegistry.MOAB.id
	}

	override fun addAdditionalSaveData(tag: CompoundTag) {
		tag.putString(TAG_ORDNANCE_ID, ordnanceId)
	}

	companion object {
		private const val TAG_ORDNANCE_ID = "ordnance_id"

		private val DATA_ORDNANCE_ID: EntityDataAccessor<String> =
			SynchedEntityData.defineId(MoabCradleEntity::class.java, EntityDataSerializers.STRING)

		private val DATA_YAW: EntityDataAccessor<Float> =
			SynchedEntityData.defineId(MoabCradleEntity::class.java, EntityDataSerializers.FLOAT)
	}
}
