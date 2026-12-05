package dev.realistictnt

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
import net.minecraft.world.level.Level
import net.minecraft.world.level.levelgen.Heightmap
import net.minecraft.world.level.storage.ValueInput
import net.minecraft.world.level.storage.ValueOutput
import kotlin.math.floor
import kotlin.math.max

class MoabEntity(type: EntityType<MoabEntity>, level: Level) : Entity(type, level) {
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

	/** Tick at which an aerial drop that has not landed is forced onto the ground. Not saved. */
	private var aerialDeadlineTick: Int = -1

	constructor(level: Level, x: Double, y: Double, z: Double) : this(ModContent.MOAB_ENTITY, level) {
		setPos(x, y, z)
	}

	override fun defineSynchedData(builder: SynchedEntityData.Builder) {
		builder.define(DATA_AERIAL, false)
		builder.define(DATA_PARACHUTE, true)
		builder.define(DATA_FUSE, 80)
		builder.define(DATA_YAW, 0.0f)
		builder.define(DATA_POWER, 1.0f)
	}

	override fun getMovementEmission(): MovementEmission = MovementEmission.NONE

	override fun isPickable(): Boolean = !isRemoved

	override fun hurtServer(level: ServerLevel, source: DamageSource, amount: Float): Boolean = false

	fun isAerial(): Boolean = entityData.get(DATA_AERIAL)

	fun setAerial(aerial: Boolean) {
		entityData.set(DATA_AERIAL, aerial)
	}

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

	fun effectiveYield(): Float {
		val entry = OrdnanceRegistry.resolveOrDefault(ordnanceId)
		return OrdnanceSpec.effectiveYield(entry.baseYield, powerMult())
	}

	override fun tick() {
		super.tick()
		yRot = bombYaw()

		val currentLevel = level()
		if (isAerial()) {
			val fallPerTick = OrdnanceSpec.fallSpeedPerTick(hasParachute(), dropSpeed)
			setDeltaMovement(0.0, -fallPerTick, 0.0)
			move(MoverType.SELF, deltaMovement)

			if (currentLevel is ServerLevel) {
				if (tickCount % 2 == 0) {
					currentLevel.sendParticles(
						ParticleTypes.CAMPFIRE_COSY_SMOKE,
						true,
						false,
						x,
						y + 0.8,
						z,
						2,
						0.12,
						0.1,
						0.12,
						0.01,
					)
					if (hasParachute()) {
						currentLevel.sendParticles(
							ParticleTypes.CLOUD,
							true,
							false,
							x,
							y + 2.4,
							z,
							1,
							0.25,
							0.08,
							0.25,
							0.005,
						)
					}
				}
				if (siren && tickCount % SIREN_INTERVAL_TICKS == 0) {
					playSiren(currentLevel, x, y, z)
				}

				val groundY = findGroundBelowY(currentLevel)
				if (aerialDeadlineTick < 0) {
					aerialDeadlineTick = tickCount + OrdnanceSpec.aerialSafetyTicks(max(0.0, y - groundY), fallPerTick)
				}
				// The fuze fires once the bomb is within the real burst height of the ground.
				val landed = onGround() || verticalCollision || y <= groundY + OrdnanceSpec.MOAB_BURST_HEIGHT
				val timedOut = tickCount >= aerialDeadlineTick
				if (landed || timedOut) {
					detonateAtGround(currentLevel, groundY)
					return
				}
			}
		} else {
			if (!isNoGravity) {
				deltaMovement = deltaMovement.add(0.0, -0.04, 0.0)
			}
			move(MoverType.SELF, deltaMovement)
			deltaMovement = deltaMovement.scale(0.98)
			if (onGround()) {
				deltaMovement = deltaMovement.multiply(0.7, -0.5, 0.7)
			}

			if (currentLevel is ServerLevel) {
				val nextFuse = fuse() - 1
				setFuse(nextFuse)
				if (nextFuse <= 0) {
					detonate(currentLevel)
					return
				}
				if (tickCount % 2 == 0) {
					currentLevel.sendParticles(
						ParticleTypes.SMOKE,
						x,
						y + 0.85,
						z,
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
					currentLevel.playSound(
						null,
						x,
						y,
						z,
						SoundEvents.NOTE_BLOCK_HAT.value(),
						SoundSource.BLOCKS,
						1.2f,
						pitch,
					)
				}
			}
		}
	}

	private fun findGroundBelowY(level: ServerLevel): Double {
		val bx = blockX
		val bz = blockZ
		val hmY = level.getHeight(Heightmap.Types.MOTION_BLOCKING, bx, bz).toDouble()
		if (y >= hmY - 1.0) {
			return hmY
		}
		val minScanY = max(level.minY, blockY - 64)
		val scanPos = BlockPos.MutableBlockPos()
		for (scanY in blockY downTo minScanY) {
			scanPos.set(bx, scanY, bz)
			val state = level.getBlockState(scanPos)
			if (!state.isAir && (!state.fluidState.isEmpty || !state.getCollisionShape(level, scanPos).isEmpty)) {
				return (scanY + 1).toDouble()
			}
		}
		return level.minY.toDouble()
	}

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
	 * The single MOAB detonation path, used by placed and air-dropped bombs alike. The fuze fires at
	 * [burstY], by default [OrdnanceSpec.MOAB_BURST_HEIGHT] above the bomb. Always an airburst (see
	 * [OrdnanceSpec.detonationPlan]): the engine scrapes only the surface skin. The entity is the source.
	 */
	fun detonate(level: ServerLevel, burstY: Double = y + OrdnanceSpec.MOAB_BURST_HEIGHT) {
		if (isRemoved) return
		val plan = OrdnanceSpec.detonationPlan(OrdnanceRegistry.resolveOrDefault(ordnanceId).baseYield, powerMult())
		setPos(x, burstY, z)
		val explode = { level.explode(this, x, burstY, z, plan.radius, false, Level.ExplosionInteraction.TNT) }
		if (plan.airburst) BlastEngine.withAirburst(explode) else explode()
		discard()
	}
	override fun readAdditionalSaveData(input: ValueInput) {
		setAerial(input.getBooleanOr(TAG_AERIAL, false))
		setParachute(input.getBooleanOr(TAG_PARACHUTE, true))
		setFuse(input.getIntOr(TAG_FUSE, 80))
		setBombYaw(input.getFloatOr(TAG_YAW, 0.0f))
		setPowerMult(input.getFloatOr(TAG_POWER, 1.0f))
		// TAG_AIRBURST and TAG_BURST_HEIGHT from older saves are read and ignored: every detonation is a ground blast.
		siren = input.getBooleanOr(TAG_SIREN, true)
		dropSpeed = input.getFloatOr(TAG_DROP_SPEED, 1.0f)
		ordnanceId = input.getStringOr(TAG_ORDNANCE_ID, OrdnanceRegistry.MOAB.id)
	}

	override fun addAdditionalSaveData(output: ValueOutput) {
		output.putBoolean(TAG_AERIAL, isAerial())
		output.putBoolean(TAG_PARACHUTE, hasParachute())
		output.putInt(TAG_FUSE, fuse())
		output.putFloat(TAG_YAW, bombYaw())
		output.putFloat(TAG_POWER, powerMult())
		output.putBoolean(TAG_SIREN, siren)
		output.putFloat(TAG_DROP_SPEED, dropSpeed)
		output.putString(TAG_ORDNANCE_ID, ordnanceId)
	}

	companion object {
		/**
		 * Re-sound the siren every this many ticks while an aerial MOAB falls.
		 * MUST equal the length of assets/realistic_tnt/sounds/moab/siren.ogg in ticks:
		 * 11.86 s * 20 = 237.2, rounded to 237. The clip is two full wail cycles, so it
		 * restarts seamlessly on the same pitch phase.
		 */
		const val SIREN_INTERVAL_TICKS: Int = 237

		private const val TAG_AERIAL = "Aerial"
		private const val TAG_PARACHUTE = "Parachute"
		private const val TAG_FUSE = "Fuse"
		private const val TAG_YAW = "Yaw"
		private const val TAG_POWER = "PowerMult"
		private const val TAG_SIREN = "Siren"
		private const val TAG_DROP_SPEED = "DropSpeed"
		private const val TAG_ORDNANCE_ID = "OrdnanceId"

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
	}
}
