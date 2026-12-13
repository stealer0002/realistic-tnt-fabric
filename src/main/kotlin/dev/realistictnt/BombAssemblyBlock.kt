package dev.realistictnt

import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.InteractionResult
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.context.BlockPlaceContext
import net.minecraft.world.level.BlockGetter
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.HorizontalDirectionalBlock
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.block.state.StateDefinition
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.shapes.CollisionContext
import net.minecraft.world.phys.shapes.Shapes
import net.minecraft.world.phys.shapes.VoxelShape

class BombAssemblyBlock(properties: Properties) : HorizontalDirectionalBlock(properties) {
	init {
		registerDefaultState(stateDefinition.any().setValue(FACING, Direction.NORTH))
	}

	override fun createBlockStateDefinition(builder: StateDefinition.Builder<Block, BlockState>) {
		builder.add(FACING)
	}

	override fun getStateForPlacement(context: BlockPlaceContext): BlockState =
		defaultBlockState().setValue(FACING, context.horizontalDirection.opposite)

	override fun getShape(
		state: BlockState,
		level: BlockGetter,
		pos: BlockPos,
		context: CollisionContext,
	): VoxelShape = SHAPE

	override fun useWithoutItem(
		state: BlockState,
		level: Level,
		pos: BlockPos,
		player: Player,
		hitResult: BlockHitResult,
	): InteractionResult {
		if (level !is ServerLevel) {
			return InteractionResult.SUCCESS
		}
		if (player is ServerPlayer) {
			ServerPlayNetworking.send(player, OpenAssemblyScreenPayload(pos))
		}
		return InteractionResult.SUCCESS
	}

	override fun codec() = CODEC

	companion object {
		private val CODEC = simpleCodec(::BombAssemblyBlock)
		private val SHAPE: VoxelShape = Shapes.or(
			box(0.0, 0.0, 0.0, 16.0, 4.0, 16.0),
			box(1.0, 4.0, 1.0, 15.0, 14.0, 15.0),
		)
	}
}
