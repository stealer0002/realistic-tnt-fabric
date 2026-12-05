package dev.realistictnt

import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.server.level.ServerLevel
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.util.StringRepresentable
import net.minecraft.world.InteractionHand
import net.minecraft.world.InteractionResult
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.context.BlockPlaceContext
import net.minecraft.world.level.BlockGetter
import net.minecraft.world.level.Explosion
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.Mirror
import net.minecraft.world.level.block.Rotation
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.block.state.StateDefinition
import net.minecraft.world.level.block.state.properties.BlockStateProperties
import net.minecraft.world.level.block.state.properties.EnumProperty
import net.minecraft.world.level.gamerules.GameRules
import net.minecraft.world.level.redstone.Orientation
import net.minecraft.world.level.storage.loot.LootParams
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.shapes.CollisionContext
import net.minecraft.world.phys.shapes.Shapes
import net.minecraft.world.phys.shapes.VoxelShape
import java.util.function.BiConsumer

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

class MoabBlock(properties: Properties) : Block(properties) {
	init {
		registerDefaultState(
			stateDefinition.any()
				.setValue(FACING, Direction.NORTH)
				.setValue(PART, MoabPart.CORE)
		)
	}

	override fun createBlockStateDefinition(builder: StateDefinition.Builder<Block, BlockState>) {
		builder.add(FACING, PART)
	}

	override fun getShape(
		state: BlockState,
		level: BlockGetter,
		pos: BlockPos,
		context: CollisionContext,
	): VoxelShape {
		val facing = state.getValue(FACING)
		val part = state.getValue(PART)
		return SHAPES[facing to part] ?: Shapes.block()
	}

	override fun rotate(state: BlockState, rotation: Rotation): BlockState =
		state.setValue(FACING, rotation.rotate(state.getValue(FACING)))

	override fun mirror(state: BlockState, mirror: Mirror): BlockState =
		state.rotate(mirror.getRotation(state.getValue(FACING)))

	override fun getStateForPlacement(context: BlockPlaceContext): BlockState? {
		val level = context.level
		val core = context.clickedPos
		val facing = context.horizontalDirection
		val nose = core.relative(facing)
		val tail = core.relative(facing.opposite)

		val positions = arrayOf(core, nose, tail)
		for (p in positions) {
			if (!level.isInWorldBounds(p) || !level.worldBorder.isWithinBounds(p)) {
				return null
			}
			if (!level.getBlockState(p).canBeReplaced(context)) {
				return null
			}
		}
		return defaultBlockState().setValue(FACING, facing).setValue(PART, MoabPart.CORE)
	}

	override fun setPlacedBy(
		level: Level,
		pos: BlockPos,
		state: BlockState,
		placer: LivingEntity?,
		stack: ItemStack,
	) {
		super.setPlacedBy(level, pos, state, placer, stack)
		if (level.isClientSide) return

		val facing = state.getValue(FACING)
		val nose = pos.relative(facing)
		val tail = pos.relative(facing.opposite)
		level.setBlock(nose, state.setValue(PART, MoabPart.NOSE), UPDATE_ALL)
		level.setBlock(tail, state.setValue(PART, MoabPart.TAIL), UPDATE_ALL)

		if (level is ServerLevel && hasAnyRedstoneSignal(level, pos, nose, tail)) {
			ignite(level, pos)
		}
	}

	override fun onPlace(
		state: BlockState,
		level: Level,
		pos: BlockPos,
		oldState: BlockState,
		movedByPiston: Boolean,
	) {
		if (oldState.`is`(state.block)) return
		if (level !is ServerLevel) return
		val facing = state.getValue(FACING)
		val core = corePos(pos, state)
		val nose = core.relative(facing)
		val tail = core.relative(facing.opposite)
		// Avoid igniting mid-placement before setPlacedBy creates NOSE and TAIL.
		if (!level.getBlockState(core).`is`(this) ||
			!level.getBlockState(nose).`is`(this) ||
			!level.getBlockState(tail).`is`(this)
		) {
			return
		}
		if (hasAnyRedstoneSignal(level, core, nose, tail)) {
			ignite(level, core)
		}
	}

	override fun neighborChanged(
		state: BlockState,
		level: Level,
		pos: BlockPos,
		neighborBlock: Block,
		orientation: Orientation?,
		movedByPiston: Boolean,
	) {
		if (level !is ServerLevel) return
		if (level.hasNeighborSignal(pos)) {
			ignite(level, pos)
		}
	}

	override fun useItemOn(
		stack: ItemStack,
		state: BlockState,
		level: Level,
		pos: BlockPos,
		player: Player,
		hand: InteractionHand,
		hitResult: BlockHitResult,
	): InteractionResult {
		val isFlint = stack.`is`(Items.FLINT_AND_STEEL)
		val isFireCharge = stack.`is`(Items.FIRE_CHARGE)
		if (!isFlint && !isFireCharge) {
			return InteractionResult.PASS
		}
		if (level !is ServerLevel) {
			return InteractionResult.SUCCESS
		}
		val ignited = ignite(level, pos) ?: return InteractionResult.PASS
		if (isFlint) {
			stack.hurtAndBreak(1, player, hand.asEquipmentSlot())
			level.playSound(null, ignited.x, ignited.y, ignited.z, SoundEvents.FLINTANDSTEEL_USE, SoundSource.BLOCKS, 1.0f, level.random.nextFloat() * 0.4f + 0.8f)
		} else {
			if (!player.isCreative) {
				stack.shrink(1)
			}
			level.playSound(null, ignited.x, ignited.y, ignited.z, SoundEvents.FIRECHARGE_USE, SoundSource.BLOCKS, 1.0f, (level.random.nextFloat() - level.random.nextFloat()) * 0.2f + 1.0f)
		}
		return InteractionResult.SUCCESS
	}

	override fun playerWillDestroy(
		level: Level,
		pos: BlockPos,
		state: BlockState,
		player: Player,
	): BlockState {
		if (!level.isClientSide && state.`is`(this)) {
			val facing = state.getValue(FACING)
			val core = corePos(pos, state)
			val parts = listOf(core, core.relative(facing), core.relative(facing.opposite))
			val air = Blocks.AIR.defaultBlockState()
			for (partPos in parts) {
				if (partPos != pos && level.getBlockState(partPos).`is`(this)) {
					level.setBlock(partPos, air, UPDATE_ALL)
				}
			}
			if (!player.isCreative) {
				popResource(level, core, ItemStack(ModContent.MOAB))
			}
		}
		return super.playerWillDestroy(level, pos, state, player)
	}

	override fun getDrops(state: BlockState, params: LootParams.Builder): List<ItemStack> = emptyList()

	override fun dropFromExplosion(explosion: Explosion): Boolean = false

	override fun onExplosionHit(
		state: BlockState,
		level: ServerLevel,
		pos: BlockPos,
		explosion: Explosion,
		dropConsumer: BiConsumer<ItemStack, BlockPos>,
	) {
		if (state.isAir || explosion.blockInteraction == Explosion.BlockInteraction.TRIGGER_BLOCK) {
			return
		}
		if (!level.gameRules.get(GameRules.TNT_EXPLODES)) {
			super.onExplosionHit(state, level, pos, explosion, dropConsumer)
			return
		}
		if (state.`is`(this)) {
			val shortFuse = 15 + level.random.nextInt(15)
			ignite(level, pos, fuseTicks = shortFuse)
		}
	}

	override fun wasExploded(level: ServerLevel, pos: BlockPos, explosion: Explosion) {
		if (!level.gameRules.get(GameRules.TNT_EXPLODES)) {
			return
		}
		if (level.getBlockState(pos).`is`(this)) {
			val shortFuse = 15 + level.random.nextInt(15)
			ignite(level, pos, fuseTicks = shortFuse)
		}
	}

	companion object {
		val FACING: EnumProperty<Direction> = BlockStateProperties.HORIZONTAL_FACING
		val PART: EnumProperty<MoabPart> = EnumProperty.create("part", MoabPart::class.java)

		private val SHAPES: Map<Pair<Direction, MoabPart>, VoxelShape> = buildShapes()

		fun corePos(pos: BlockPos, state: BlockState): BlockPos {
			if (!state.hasProperty(FACING) || !state.hasProperty(PART)) return pos
			val facing = state.getValue(FACING)
			return when (state.getValue(PART)) {
				MoabPart.CORE -> pos
				MoabPart.NOSE -> pos.relative(facing.opposite)
				MoabPart.TAIL -> pos.relative(facing)
				MoabPart.PARACHUTE,
				MoabPart.NOSE_AIR,
				MoabPart.CORE_AIR,
				MoabPart.TAIL_AIR -> pos
			}
		}

		fun ignite(
			level: ServerLevel,
			anyPos: BlockPos,
			fuseTicks: Int = 80,
			powerMult: Float = 1.0f,
		): MoabEntity? {
			if (!level.isInWorldBounds(anyPos)) return null
			val state = level.getBlockState(anyPos)
			if (!state.`is`(ModContent.MOAB)) return null

			val facing = state.getValue(FACING)
			val core = corePos(anyPos, state)
			val nose = core.relative(facing)
			val tail = core.relative(facing.opposite)
			val air = Blocks.AIR.defaultBlockState()

			for (p in listOf(nose, tail, core)) {
				if (level.isInWorldBounds(p) && level.getBlockState(p).`is`(ModContent.MOAB)) {
					level.setBlock(p, air, UPDATE_ALL)
				}
			}

			val yaw = facing.toYRot()
			val moab = MoabEntity(
				level = level,
				x = core.x + 0.5,
				y = core.y.toDouble(),
				z = core.z + 0.5,
			).apply {
				setAerial(false)
				setParachute(false)
				setFuse(fuseTicks.coerceAtLeast(1))
				setPowerMult(powerMult)
				setBombYaw(yaw)
				yRot = yaw
			}
			if (!level.addFreshEntity(moab)) {
				return null
			}
			level.playSound(
				null,
				moab.x,
				moab.y,
				moab.z,
				SoundEvents.TNT_PRIMED,
				SoundSource.BLOCKS,
				1.0f,
				0.85f,
			)
			// Siren once when the fuse starts; the TNT_PRIMED countdown above stays.
			level.playSound(null, moab.x, moab.y, moab.z, ModSoundEvents.MOAB_SIREN, SoundSource.HOSTILE, 1.0f, 1.0f)
			return moab
		}

		private fun hasAnyRedstoneSignal(level: Level, vararg positions: BlockPos): Boolean =
			positions.any { level.isInWorldBounds(it) && level.hasNeighborSignal(it) }

		private fun buildShapes(): Map<Pair<Direction, MoabPart>, VoxelShape> {
			val map = HashMap<Pair<Direction, MoabPart>, VoxelShape>()
			for (dir in Direction.Plane.HORIZONTAL) {
				val coreShape = Shapes.or(
					rotatedBox(dir, 1.0, 0.0, 0.0, 15.0, 3.0, 16.0),
					rotatedBox(dir, 2.0, 2.0, 0.0, 14.0, 14.0, 16.0),
				)
				val noseShape = Shapes.or(
					rotatedBox(dir, 1.0, 0.0, 6.0, 15.0, 3.0, 16.0),
					rotatedBox(dir, 2.0, 2.0, 6.0, 14.0, 14.0, 16.0),
					rotatedBox(dir, 4.0, 4.0, 1.0, 12.0, 12.0, 6.0),
				)
				val tailShape = Shapes.or(
					rotatedBox(dir, 1.0, 0.0, 0.0, 15.0, 3.0, 14.0),
					rotatedBox(dir, 2.0, 2.0, 0.0, 14.0, 14.0, 10.0),
					rotatedBox(dir, 1.0, 1.0, 8.0, 15.0, 15.0, 15.0),
				)
				map[dir to MoabPart.CORE] = coreShape
				map[dir to MoabPart.CORE_AIR] = coreShape
				map[dir to MoabPart.NOSE] = noseShape
				map[dir to MoabPart.NOSE_AIR] = noseShape
				map[dir to MoabPart.TAIL] = tailShape
				map[dir to MoabPart.TAIL_AIR] = tailShape
				map[dir to MoabPart.PARACHUTE] = box(2.0, 2.0, 2.0, 14.0, 14.0, 14.0)
			}
			return map
		}

		private fun rotatedBox(
			dir: Direction,
			minX: Double,
			minY: Double,
			minZ: Double,
			maxX: Double,
			maxY: Double,
			maxZ: Double,
		): VoxelShape = when (dir) {
			Direction.NORTH -> box(minX, minY, minZ, maxX, maxY, maxZ)
			Direction.EAST -> box(16.0 - maxZ, minY, minX, 16.0 - minZ, maxY, maxX)
			Direction.SOUTH -> box(16.0 - maxX, minY, 16.0 - maxZ, 16.0 - minX, maxY, 16.0 - minZ)
			Direction.WEST -> box(minZ, minY, 16.0 - maxX, maxZ, maxY, 16.0 - minX)
			else -> box(minX, minY, minZ, maxX, maxY, maxZ)
		}
	}
}
