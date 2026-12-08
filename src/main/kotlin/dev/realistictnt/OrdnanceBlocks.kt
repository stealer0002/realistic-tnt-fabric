package dev.realistictnt

import dev.realistictnt.core.OrdnanceEntry
import dev.realistictnt.core.OrdnanceRegistry
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.server.level.ServerLevel
import net.minecraft.sounds.SoundEvent
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.world.InteractionHand
import net.minecraft.world.InteractionResult
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.player.Player
import net.minecraft.world.entity.projectile.Projectile
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.context.BlockPlaceContext
import net.minecraft.world.level.BlockGetter
import net.minecraft.world.level.Explosion
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.BaseFireBlock
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.Mirror
import net.minecraft.world.level.block.Rotation
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.block.state.StateDefinition
import net.minecraft.world.level.block.state.properties.BlockStateProperties
import net.minecraft.world.level.block.state.properties.BooleanProperty
import net.minecraft.world.level.block.state.properties.EnumProperty
import net.minecraft.world.level.gamerules.GameRules
import net.minecraft.world.level.redstone.Orientation
import net.minecraft.world.level.storage.loot.LootParams
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.shapes.CollisionContext
import net.minecraft.world.phys.shapes.Shapes
import net.minecraft.world.phys.shapes.VoxelShape
import java.util.function.BiConsumer

/**
 * Shared placement, ignition, and shape utilities for placed heavy ordnance blocks.
 */
object OrdnanceBlockUtil {
	fun rotatedBox(
		dir: Direction,
		minX: Double,
		minY: Double,
		minZ: Double,
		maxX: Double,
		maxY: Double,
		maxZ: Double,
	): VoxelShape = when (dir) {
		Direction.NORTH -> Block.box(minX, minY, minZ, maxX, maxY, maxZ)
		Direction.EAST -> Block.box(16.0 - maxZ, minY, minX, 16.0 - minZ, maxY, maxX)
		Direction.SOUTH -> Block.box(16.0 - maxX, minY, 16.0 - maxZ, 16.0 - minX, maxY, 16.0 - minZ)
		Direction.WEST -> Block.box(minZ, minY, 16.0 - maxX, maxZ, maxY, 16.0 - minX)
		else -> Block.box(minX, minY, minZ, maxX, maxY, maxZ)
	}

	fun hasAdjacentFire(level: Level, pos: BlockPos): Boolean =
		Direction.entries.any { dir ->
			val neighbor = pos.relative(dir)
			level.isInWorldBounds(neighbor) && level.getBlockState(neighbor).block is BaseFireBlock
		}

	fun tryIgniteWithItem(
		stack: ItemStack,
		level: Level,
		pos: BlockPos,
		player: Player,
		hand: InteractionHand,
		igniteFn: (ServerLevel, BlockPos) -> Entity?,
	): InteractionResult {
		val isFlint = stack.`is`(Items.FLINT_AND_STEEL)
		val isFireCharge = stack.`is`(Items.FIRE_CHARGE)
		if (!isFlint && !isFireCharge) {
			return InteractionResult.PASS
		}
		if (level !is ServerLevel) {
			return InteractionResult.SUCCESS
		}
		val ignited = igniteFn(level, pos) ?: return InteractionResult.PASS
		if (isFlint) {
			stack.hurtAndBreak(1, player, hand.asEquipmentSlot())
			level.playSound(
				null,
				ignited.x,
				ignited.y,
				ignited.z,
				SoundEvents.FLINTANDSTEEL_USE,
				SoundSource.BLOCKS,
				1.0f,
				level.random.nextFloat() * 0.4f + 0.8f,
			)
		} else {
			if (!player.isCreative) {
				stack.shrink(1)
			}
			level.playSound(
				null,
				ignited.x,
				ignited.y,
				ignited.z,
				SoundEvents.FIRECHARGE_USE,
				SoundSource.BLOCKS,
				1.0f,
				(level.random.nextFloat() - level.random.nextFloat()) * 0.2f + 1.0f,
			)
		}
		return InteractionResult.SUCCESS
	}

	fun playPrimedSounds(level: ServerLevel, entity: Entity, sirenSound: SoundEvent?) {
		level.playSound(
			null,
			entity.x,
			entity.y,
			entity.z,
			SoundEvents.TNT_PRIMED,
			SoundSource.BLOCKS,
			1.0f,
			0.85f,
		)
		if (sirenSound != null) {
			level.playSound(null, entity.x, entity.y, entity.z, sirenSound, SoundSource.HOSTILE, 1.0f, 1.0f)
		}
	}
}

/**
 * Shared 3-block horizontal heavy ordnance block (nose / core / tail) used by MOAB, RDS-37, and Trocano.
 */
abstract class ThreeBlockOrdnanceBlock(properties: Properties) : Block(properties) {
	init {
		registerDefaultState(
			stateDefinition.any()
				.setValue(FACING, Direction.NORTH)
				.setValue(PART, MoabPart.CORE)
		)
	}

	protected abstract fun createPrimedEntity(
		level: ServerLevel,
		core: BlockPos,
		yaw: Float,
		fuseTicks: Int,
		powerMult: Float,
	): Entity

	protected open val ignitionSiren: SoundEvent?
		get() = ModSoundEvents.MOAB_SIREN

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
			igniteBlock(level, pos)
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
			igniteBlock(level, core)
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
			igniteBlock(level, pos)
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
	): InteractionResult =
		OrdnanceBlockUtil.tryIgniteWithItem(stack, level, pos, player, hand) { serverLevel, blockPos ->
			igniteBlock(serverLevel, blockPos)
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
				popResource(level, core, ItemStack(this))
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
			igniteBlock(level, pos, fuseTicks = shortFuse)
		}
	}

	override fun wasExploded(level: ServerLevel, pos: BlockPos, explosion: Explosion) {
		if (!level.gameRules.get(GameRules.TNT_EXPLODES)) {
			return
		}
		if (level.getBlockState(pos).`is`(this)) {
			val shortFuse = 15 + level.random.nextInt(15)
			igniteBlock(level, pos, fuseTicks = shortFuse)
		}
	}

	fun igniteBlock(
		level: ServerLevel,
		anyPos: BlockPos,
		fuseTicks: Int = 80,
		powerMult: Float = 1.0f,
	): Entity? {
		if (!level.isInWorldBounds(anyPos)) return null
		val state = level.getBlockState(anyPos)
		if (!state.`is`(this)) return null

		val facing = state.getValue(FACING)
		val core = corePos(anyPos, state)
		val nose = core.relative(facing)
		val tail = core.relative(facing.opposite)
		val air = Blocks.AIR.defaultBlockState()

		for (p in listOf(nose, tail, core)) {
			if (level.isInWorldBounds(p) && level.getBlockState(p).`is`(this)) {
				level.setBlock(p, air, UPDATE_ALL)
			}
		}

		val yaw = facing.toYRot()
		val entity = createPrimedEntity(level, core, yaw, fuseTicks.coerceAtLeast(1), powerMult)
		if (!level.addFreshEntity(entity)) {
			return null
		}
		OrdnanceBlockUtil.playPrimedSounds(level, entity, ignitionSiren)
		return entity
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

		private fun hasAnyRedstoneSignal(level: Level, vararg positions: BlockPos): Boolean =
			positions.any { level.isInWorldBounds(it) && level.hasNeighborSignal(it) }

		private fun buildShapes(): Map<Pair<Direction, MoabPart>, VoxelShape> {
			val map = HashMap<Pair<Direction, MoabPart>, VoxelShape>()
			for (dir in Direction.Plane.HORIZONTAL) {
				val coreShape = Shapes.or(
					OrdnanceBlockUtil.rotatedBox(dir, 1.0, 0.0, 0.0, 15.0, 3.0, 16.0),
					OrdnanceBlockUtil.rotatedBox(dir, 2.0, 2.0, 0.0, 14.0, 14.0, 16.0),
				)
				val noseShape = Shapes.or(
					OrdnanceBlockUtil.rotatedBox(dir, 1.0, 0.0, 6.0, 15.0, 3.0, 16.0),
					OrdnanceBlockUtil.rotatedBox(dir, 2.0, 2.0, 6.0, 14.0, 14.0, 16.0),
					OrdnanceBlockUtil.rotatedBox(dir, 4.0, 4.0, 1.0, 12.0, 12.0, 6.0),
				)
				val tailShape = Shapes.or(
					OrdnanceBlockUtil.rotatedBox(dir, 1.0, 0.0, 0.0, 15.0, 3.0, 14.0),
					OrdnanceBlockUtil.rotatedBox(dir, 2.0, 2.0, 0.0, 14.0, 14.0, 10.0),
					OrdnanceBlockUtil.rotatedBox(dir, 1.0, 1.0, 8.0, 15.0, 15.0, 15.0),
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
	}
}

class Rds37Block(properties: Properties) : ThreeBlockOrdnanceBlock(properties) {
	override fun createPrimedEntity(
		level: ServerLevel,
		core: BlockPos,
		yaw: Float,
		fuseTicks: Int,
		powerMult: Float,
	): Entity = Rds37Entity(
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
	}
}

class CastleBravoBlock(properties: Properties) : ThreeBlockOrdnanceBlock(properties) {
	override fun createPrimedEntity(
		level: ServerLevel,
		core: BlockPos,
		yaw: Float,
		fuseTicks: Int,
		powerMult: Float,
	): Entity = CastleBravoEntity(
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
	}
}

class Gbu43Block(properties: Properties) : ThreeBlockOrdnanceBlock(properties) {
	override fun createPrimedEntity(
		level: ServerLevel,
		core: BlockPos,
		yaw: Float,
		fuseTicks: Int,
		powerMult: Float,
	): Entity = Gbu43Entity(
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
	}
}

class Mk16Block(properties: Properties) : ThreeBlockOrdnanceBlock(properties) {
	override fun createPrimedEntity(
		level: ServerLevel,
		core: BlockPos,
		yaw: Float,
		fuseTicks: Int,
		powerMult: Float,
	): Entity = Mk16Entity(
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
	}
}

class TrocanoBlock(properties: Properties) : ThreeBlockOrdnanceBlock(properties) {
	override fun createPrimedEntity(
		level: ServerLevel,
		core: BlockPos,
		yaw: Float,
		fuseTicks: Int,
		powerMult: Float,
	): Entity = TrocanoEntity(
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
	}
}

/**
 * 1-block directional SC 500 general-purpose contact bomb.
 */
class Sc500Block(properties: Properties) : Block(properties) {
	init {
		registerDefaultState(
			stateDefinition.any()
				.setValue(FACING, Direction.NORTH)
				.setValue(AIR, false)
		)
	}

	override fun createBlockStateDefinition(builder: StateDefinition.Builder<Block, BlockState>) {
		builder.add(FACING, AIR)
	}

	override fun getShape(
		state: BlockState,
		level: BlockGetter,
		pos: BlockPos,
		context: CollisionContext,
	): VoxelShape = SHAPES[state.getValue(FACING)] ?: Shapes.block()

	override fun rotate(state: BlockState, rotation: Rotation): BlockState =
		state.setValue(FACING, rotation.rotate(state.getValue(FACING)))

	override fun mirror(state: BlockState, mirror: Mirror): BlockState =
		state.rotate(mirror.getRotation(state.getValue(FACING)))

	override fun getStateForPlacement(context: BlockPlaceContext): BlockState =
		defaultBlockState()
			.setValue(FACING, context.horizontalDirection)
			.setValue(AIR, false)

	override fun onPlace(
		state: BlockState,
		level: Level,
		pos: BlockPos,
		oldState: BlockState,
		movedByPiston: Boolean,
	) {
		if (oldState.`is`(state.block)) return
		if (level !is ServerLevel) return
		if (level.hasNeighborSignal(pos) || OrdnanceBlockUtil.hasAdjacentFire(level, pos)) {
			ignite(level, pos)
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
		if (level.hasNeighborSignal(pos) || OrdnanceBlockUtil.hasAdjacentFire(level, pos)) {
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
	): InteractionResult =
		OrdnanceBlockUtil.tryIgniteWithItem(stack, level, pos, player, hand) { serverLevel, blockPos ->
			ignite(serverLevel, blockPos)
		}

	override fun onProjectileHit(
		level: Level,
		state: BlockState,
		hit: BlockHitResult,
		projectile: Projectile,
	) {
		if (level !is ServerLevel) return
		val pos = hit.blockPos
		if (projectile.isOnFire && projectile.mayInteract(level, pos)) {
			ignite(level, pos)
		}
	}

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

	fun ignite(
		level: ServerLevel,
		pos: BlockPos,
		fuseTicks: Int = 80,
		powerMult: Float = 1.0f,
	): Sc500Entity? {
		if (!level.isInWorldBounds(pos)) return null
		val state = level.getBlockState(pos)
		if (!state.`is`(this)) return null

		level.setBlock(pos, Blocks.AIR.defaultBlockState(), UPDATE_ALL)
		val yaw = state.getValue(FACING).toYRot()
		val entity = Sc500Entity(
			level = level,
			x = pos.x + 0.5,
			y = pos.y.toDouble(),
			z = pos.z + 0.5,
		).apply {
			setAerial(false)
			setFuse(fuseTicks.coerceAtLeast(1))
			setPowerMult(powerMult)
			setBombYaw(yaw)
			setBombPitchDeg(0.0f)
		}
		if (!level.addFreshEntity(entity)) {
			return null
		}
		OrdnanceBlockUtil.playPrimedSounds(level, entity, sirenSound = null)
		return entity
	}

	companion object {
		val FACING: EnumProperty<Direction> = BlockStateProperties.HORIZONTAL_FACING
		val AIR: BooleanProperty = BooleanProperty.create("air")

		private val SHAPES: Map<Direction, VoxelShape> = Direction.Plane.HORIZONTAL.associateWith { dir ->
			Shapes.or(
				OrdnanceBlockUtil.rotatedBox(dir, 3.0, 0.0, 1.0, 13.0, 10.0, 14.0),
				OrdnanceBlockUtil.rotatedBox(dir, 4.0, 2.0, 13.0, 12.0, 8.0, 16.0),
			)
		}
	}
}

/**
 * Uniform dispatch for placed ordnance blocks (used by [DetonatorItem]).
 */
object OrdnanceBlocks {
	data class PlacedBlockSpec(
		val entry: OrdnanceEntry,
		val corePos: (BlockPos, BlockState) -> BlockPos,
		val ignite: (ServerLevel, BlockPos, Int, Float) -> Entity?,
	)

	fun specForBlock(state: BlockState): PlacedBlockSpec? = when (val block = state.block) {
		is ThreeBlockOrdnanceBlock -> {
			val entry = when (block) {
				ModContent.MOAB -> OrdnanceRegistry.MOAB
				ModContent.RDS37 -> OrdnanceRegistry.RDS37
				ModContent.TROCANO -> OrdnanceRegistry.TROCANO
				ModContent.CASTLE_BRAVO -> OrdnanceRegistry.CASTLE_BRAVO
				ModContent.GBU43 -> OrdnanceRegistry.GBU43
				ModContent.MK16 -> OrdnanceRegistry.MK16
				else -> return null
			}
			PlacedBlockSpec(
				entry = entry,
				corePos = { p, s -> ThreeBlockOrdnanceBlock.corePos(p, s) },
				ignite = { lvl, p, fuse, mult -> block.igniteBlock(lvl, p, fuse, mult) },
			)
		}
		is Sc500Block -> PlacedBlockSpec(
			entry = OrdnanceRegistry.SC500,
			corePos = { p, _ -> p },
			ignite = { lvl, p, fuse, mult -> block.ignite(lvl, p, fuse, mult) },
		)
		else -> null
	}

	fun isOrdnanceBlock(state: BlockState): Boolean = specForBlock(state) != null

	fun ignite(
		level: ServerLevel,
		pos: BlockPos,
		fuseTicks: Int = 80,
		powerMult: Float = 1.0f,
	): Entity? {
		val state = level.getBlockState(pos)
		val spec = specForBlock(state) ?: return null
		return spec.ignite(level, pos, fuseTicks, powerMult)
	}
}
