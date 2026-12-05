package dev.realistictnt

import dev.realistictnt.core.BlastMath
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
import kotlin.math.max

class MoabEntity(type: EntityType<MoabEntity>, level: Level) : Entity(type, level) {
	var airburst: Boolean = false
	var siren: Boolean = true
	var burstHeight: Int = 10
		set(value) {
			field = value.coerceIn(0, 24)
		}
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
				if (siren && tickCount % 8 == 0) {
					val pitch = if ((tickCount / 8) % 2 == 0) 0.72f else 1.08f
					currentLevel.playSound(
						null,
						x,
						y,
						z,
						SoundEvents.NOTE_BLOCK_PLING.value(),
						SoundSource.HOSTILE,
						3.5f,
						pitch,
					)
				}

				val groundY = findGroundBelowY(currentLevel)
				val triggerY = OrdnanceSpec.airburstDetonationY(groundY, burstHeight, airburst)
				val hitAirburst = airburst && burstHeight > 0 && y <= triggerY
				if (hitAirburst || onGround() || y <= groundY + 0.5 || tickCount > MAX_AERIAL_TICKS) {
					detonate(currentLevel)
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

	fun detonate(level: ServerLevel) {
		if (isRemoved) return
		val yieldTnt = effectiveYield()
		val radius = BlastMath.craterRadius(yieldTnt).toFloat().coerceAtLeast(8.0f)
		val explodeAction = {
			level.explode(this, x, y, z, radius, false, Level.ExplosionInteraction.TNT)
		}
		if (airburst) {
			BlastEngine.withAirburst(explodeAction)
		} else {
			explodeAction()
		}
		discard()
	}

	override fun readAdditionalSaveData(input: ValueInput) {
		setAerial(input.getBooleanOr(TAG_AERIAL, false))
		setParachute(input.getBooleanOr(TAG_PARACHUTE, true))
		setFuse(input.getIntOr(TAG_FUSE, 80))
		setBombYaw(input.getFloatOr(TAG_YAW, 0.0f))
		setPowerMult(input.getFloatOr(TAG_POWER, 1.0f))
		airburst = input.getBooleanOr(TAG_AIRBURST, false)
		siren = input.getBooleanOr(TAG_SIREN, true)
		burstHeight = input.getIntOr(TAG_BURST_HEIGHT, 10)
		dropSpeed = input.getFloatOr(TAG_DROP_SPEED, 1.0f)
		ordnanceId = input.getStringOr(TAG_ORDNANCE_ID, OrdnanceRegistry.MOAB.id)
	}

	override fun addAdditionalSaveData(output: ValueOutput) {
		output.putBoolean(TAG_AERIAL, isAerial())
		output.putBoolean(TAG_PARACHUTE, hasParachute())
		output.putInt(TAG_FUSE, fuse())
		output.putFloat(TAG_YAW, bombYaw())
		output.putFloat(TAG_POWER, powerMult())
		output.putBoolean(TAG_AIRBURST, airburst)
		output.putBoolean(TAG_SIREN, siren)
		output.putInt(TAG_BURST_HEIGHT, burstHeight)
		output.putFloat(TAG_DROP_SPEED, dropSpeed)
		output.putString(TAG_ORDNANCE_ID, ordnanceId)
	}

	companion object {
		private const val MAX_AERIAL_TICKS: Int = 400

		private const val TAG_AERIAL = "Aerial"
		private const val TAG_PARACHUTE = "Parachute"
		private const val TAG_FUSE = "Fuse"
		private const val TAG_YAW = "Yaw"
		private const val TAG_POWER = "PowerMult"
		private const val TAG_AIRBURST = "Airburst"
		private const val TAG_SIREN = "Siren"
		private const val TAG_BURST_HEIGHT = "BurstHeight"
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
