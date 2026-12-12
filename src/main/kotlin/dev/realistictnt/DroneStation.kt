package dev.realistictnt

import dev.realistictnt.core.BlastConfig
import dev.realistictnt.core.DroneMath
import net.minecraft.core.BlockPos
import net.minecraft.core.component.DataComponents
import net.minecraft.nbt.CompoundTag
import net.minecraft.server.level.ServerLevel
import net.minecraft.util.RandomSource
import net.minecraft.world.InteractionHand
import net.minecraft.world.InteractionResult
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.component.CustomData
import net.minecraft.world.level.BlockGetter
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.EntityBlock
import net.minecraft.world.level.block.entity.BlockEntity
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.block.state.StateDefinition
import net.minecraft.world.level.block.state.properties.BlockStateProperties
import net.minecraft.world.level.storage.ValueInput
import net.minecraft.world.level.storage.ValueOutput
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.shapes.CollisionContext

open class ChargedItem(properties: Properties) : Item(properties) {
	override fun isBarVisible(stack: ItemStack) = stack.has(DataComponents.CUSTOM_DATA)
	override fun getBarWidth(stack: ItemStack): Int {
		val data = stack.get(DataComponents.CUSTOM_DATA)?.copyTag() ?: return MAX_BAR_WIDTH
		val capacity = data.getIntOr("capacity", 36000).coerceIn(1, 36000)
		val ticks = data.getIntOr("charge", capacity).coerceIn(0, capacity)
		return (ticks * MAX_BAR_WIDTH + capacity - 1) / capacity
	}
	override fun getBarColor(stack: ItemStack) = if (getBarWidth(stack) < 3) 0xFF6135 else 0x34EBDE
}

/** The aircraft parks on the pad. A separate battery can charge in the drawer. */
class DroneStation(properties: Properties) : Block(properties), EntityBlock {
	override fun newBlockEntity(pos: BlockPos, state: BlockState) = StationDrawer(pos, state)

	override fun createBlockStateDefinition(builder: StateDefinition.Builder<Block, BlockState>) {
		builder.add(METER)
	}

	override fun getShape(state: BlockState, level: BlockGetter, pos: BlockPos, context: CollisionContext) = PAD

	override fun useItemOn(stack: ItemStack, state: BlockState, level: Level, pos: BlockPos,
		player: Player, hand: InteractionHand, hit: BlockHitResult): InteractionResult {
		if (stack.item is DroneItem) return InteractionResult.PASS
		if (stack.`is`(ModContent.DRONE_CONTROLLER)) return InteractionResult.SUCCESS
		if (!stack.isEmpty && !stack.`is`(ModContent.DRONE_BATTERY)) return InteractionResult.PASS
		if (level is ServerLevel && !player.isSpectator && player.mayBuild()) {
			val drawer = level.getBlockEntity(pos) as? StationDrawer ?: return InteractionResult.FAIL
			val old = drawer.cell
			drawer.cell = if (stack.isEmpty) ItemStack.EMPTY else stack.split(1)
			if (!old.isEmpty) player.setItemInHand(hand, old)
			drawer.setChanged()
			level.scheduleTick(pos, this, 1)
		}
		return InteractionResult.SUCCESS
	}

	override fun tick(state: BlockState, level: ServerLevel, pos: BlockPos, random: RandomSource) {
		val drawer = level.getBlockEntity(pos) as? StationDrawer ?: return
		val stack = drawer.cell
		var meter = 0
		if (!stack.isEmpty) {
			val tag = stack.get(DataComponents.CUSTOM_DATA)?.copyTag() ?: CompoundTag()
			val cap = tag.getIntOr("capacity", BlastConfig.get().droneBattery * 20).coerceIn(1, 36000)
			val old = tag.getIntOr("charge", cap)
			val charge = if (old >= cap) cap else DroneMath.recharge(old, cap, rate(level, pos))
			setCell(stack, charge, cap)
			drawer.setChanged()
			meter = 1 + 4 * charge / cap
			if (charge < cap) level.scheduleTick(pos, this, 20)
		}
		if (meter != state.getValue(METER)) level.setBlockAndUpdate(pos, state.setValue(METER, meter))
	}

	companion object {
		val METER = BlockStateProperties.LEVEL_HONEY
		private val PAD = box(0.0, 0.0, 0.0, 16.0, 3.0, 16.0)
		private val energy = net.fabricmc.loader.api.FabricLoader.getInstance().isModLoaded("team_reborn_energy")
		fun rate(world: ServerLevel, pos: BlockPos): Int {
			val fast = world.hasNeighborSignal(pos) || (energy && DroneEnergy.boost(world, pos))
			return BlastConfig.get().droneRecharge * if (fast) 2 else 1
		}

		fun setCell(stack: ItemStack, charge: Int, capacity: Int) {
			stack.set(DataComponents.CUSTOM_DATA, CustomData.of(CompoundTag().apply {
				putInt("charge", charge)
				putInt("capacity", capacity)
			}))
		}
	}
}

class StationDrawer(pos: BlockPos, state: BlockState) : BlockEntity(ModContent.STATION_DRAWER, pos, state) {
	var cell: ItemStack = ItemStack.EMPTY

	override fun saveAdditional(output: ValueOutput) {
		super.saveAdditional(output)
		output.store("cell", ItemStack.OPTIONAL_CODEC, cell)
	}

	override fun loadAdditional(input: ValueInput) {
		super.loadAdditional(input)
		cell = input.read("cell", ItemStack.OPTIONAL_CODEC).orElse(ItemStack.EMPTY)
	}

	override fun preRemoveSideEffects(pos: BlockPos, state: BlockState) {
		level?.let { if (!cell.isEmpty) Block.popResource(it, blockPos, cell) }
		cell = ItemStack.EMPTY
		super.preRemoveSideEffects(pos, state)
	}
}
