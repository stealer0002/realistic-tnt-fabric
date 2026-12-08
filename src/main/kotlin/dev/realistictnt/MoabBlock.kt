package dev.realistictnt

import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.server.level.ServerLevel
import net.minecraft.sounds.SoundEvent
import net.minecraft.util.StringRepresentable
import net.minecraft.world.entity.Entity
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.block.state.properties.EnumProperty

enum class MoabPart(private val wireName: String) : StringRepresentable {
	NOSE("nose"),
	CORE("core"),
	TAIL("tail"),
	PARACHUTE("parachute"),
	NOSE_AIR("nose_air"),
	CORE_AIR("core_air"),
	TAIL_AIR("tail_air");

	override fun getSerializedName(): String = wireName
}

class MoabBlock(properties: Properties) : ThreeBlockOrdnanceBlock(properties) {
	// Ivy Mike was a test shot on an evacuated atoll: no air-raid siren, only the fuze ticking.
	override val ignitionSiren: SoundEvent? = null

	override fun createPrimedEntity(
		level: ServerLevel,
		core: BlockPos,
		yaw: Float,
		fuseTicks: Int,
		powerMult: Float,
	): Entity = MoabEntity(
		level = level,
		x = core.x + 0.5,
		y = core.y.toDouble(),
		z = core.z + 0.5,
	).apply {
		setAerial(false)
		setParachute(false)
		setFuse(fuseTicks)
		setPowerMult(powerMult)
		setBombYaw(yaw)
		yRot = yaw
	}

	companion object {
		val FACING: EnumProperty<Direction> = ThreeBlockOrdnanceBlock.FACING
		val PART: EnumProperty<MoabPart> = ThreeBlockOrdnanceBlock.PART

		fun corePos(pos: BlockPos, state: BlockState): BlockPos =
			ThreeBlockOrdnanceBlock.corePos(pos, state)

		fun ignite(
			level: ServerLevel,
			anyPos: BlockPos,
			fuseTicks: Int = 80,
			powerMult: Float = 1.0f,
		): MoabEntity? =
			ModContent.MOAB.igniteBlock(level, anyPos, fuseTicks, powerMult) as? MoabEntity
	}
}
