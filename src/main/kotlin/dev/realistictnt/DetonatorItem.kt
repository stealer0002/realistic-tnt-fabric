package dev.realistictnt

import dev.realistictnt.core.BlastConfig
import dev.realistictnt.core.BlastConstants
import dev.realistictnt.core.BlastMath
import dev.realistictnt.core.DetonatorGpsMath
import dev.realistictnt.core.DetonatorLinks
import dev.realistictnt.core.Int3
import dev.realistictnt.core.ToggleResult
import net.minecraft.core.BlockPos
import net.minecraft.core.component.DataComponents
import net.minecraft.nbt.CompoundTag
import net.minecraft.network.chat.Component
import net.minecraft.resources.ResourceLocation
import net.minecraft.resources.ResourceKey
import net.minecraft.core.registries.Registries
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.world.InteractionHand
import net.minecraft.world.InteractionResult
import net.minecraft.world.InteractionResultHolder
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.TooltipFlag
import net.minecraft.world.item.component.CustomData
import net.minecraft.world.item.context.UseOnContext
import net.minecraft.world.level.Level
import kotlin.math.min

class DetonatorItem(properties: Properties) : Item(properties) {

	@Suppress("OVERRIDE_DEPRECATION")
	override fun appendHoverText(
		stack: ItemStack,
		context: TooltipContext,
		tooltipAdder: MutableList<Component>,
		flag: TooltipFlag,
	) {
		val links = readLinks(stack)
		val count = links.total()
		if (count == 0) {
			tooltipAdder.add(Component.literal("No TNT linked").withStyle { it.withColor(0xAAAAAA) })
			tooltipAdder.add(Component.literal("Right-click TNT to link (loaded chunks)").withStyle { it.withColor(0x666666) })
		} else {
			tooltipAdder.add(
				Component.literal("Linked: $count / ${BlastConstants.MAX_LINKS} TNT (GPS active)")
					.withStyle { it.withColor(0xFFAA00) }
			)
			val entries = links.entries()
			for ((dim, pos) in entries.take(3)) {
				val worth = links.worthOf(dim, pos)
				val suffix = if (worth > 1L) " (${BlastMath.formatYield(worth)})" else ""
				tooltipAdder.add(
					Component.literal("GPS Target: ${pos.x}, ${pos.y}, ${pos.z}$suffix")
						.withStyle { it.withColor(0x55FF55) }
				)
			}
			if (entries.size > 3) {
				tooltipAdder.add(
					Component.literal("+${entries.size - 3} more linked")
						.withStyle { it.withColor(0x888888) }
				)
			}
		}
	}

	override fun useOn(context: UseOnContext): InteractionResult {
		val level = context.level
		val pos = context.clickedPos
		val player = context.player ?: return InteractionResult.FAIL
		val clickedState = level.getBlockState(pos)
		if (level !is ServerLevel) {
			val blockName = clickedState.block
			val key = net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(blockName).toString()
			return if (BlastMath.tntWorth(key) != null) InteractionResult.SUCCESS else InteractionResult.FAIL
		}

		val stack = context.itemInHand
		val links = readLinks(stack)
		val dimension = WorldOps.dimensionId(level)
		val sp = player as? ServerPlayer

		val name = WorldOps.blockName(level, pos.x, pos.y, pos.z)
		val blockWorth = BlastMath.tntWorth(name) ?: return InteractionResult.FAIL
		val cell = Int3(pos.x, pos.y, pos.z)
		val (cluster, clusterWorth) = BlastMath.tntCluster(cell, BlastConfig.get().maxFold) { p ->
			WorldOps.blockName(level, p.x, p.y, p.z)
		}
		val effectiveYield = BlastMath.massOf(cluster, clusterWorth, cell, blockWorth)
			.coerceAtMost(BlastConstants.MAX_YIELD_LONG)

		return when (val result = links.toggle(dimension, cell, effectiveYield)) {
			is ToggleResult.Linked -> {
				writeLinks(stack, links)
				sp?.sendOverlayMessage(Component.literal("Linked TNT at ${pos.x}, ${pos.y}, ${pos.z} (${result.total}/${BlastConstants.MAX_LINKS})"))
				level.playSound(null, player.x, player.y, player.z, SoundEvents.NOTE_BLOCK_PLING.value(), SoundSource.PLAYERS, 0.7f, 1.4f)
				InteractionResult.SUCCESS
			}
			is ToggleResult.Unlinked -> {
				writeLinks(stack, links)
				sp?.sendOverlayMessage(Component.literal("Unlinked TNT (${result.total}/${BlastConstants.MAX_LINKS})"))
				level.playSound(null, player.x, player.y, player.z, SoundEvents.NOTE_BLOCK_PLING.value(), SoundSource.PLAYERS, 0.7f, 0.8f)
				InteractionResult.SUCCESS
			}
			is ToggleResult.Full -> {
				sp?.sendOverlayMessage(Component.literal("Detonator full (${result.max}/${result.max})"))
				level.playSound(null, player.x, player.y, player.z, SoundEvents.NOTE_BLOCK_PLING.value(), SoundSource.PLAYERS, 0.6f, 0.5f)
				InteractionResult.FAIL
			}
		}
	}

	override fun use(level: Level, player: Player, hand: InteractionHand): InteractionResultHolder<ItemStack> {
        val stack = player.getItemInHand(hand)
        if (level !is ServerLevel) return InteractionResultHolder.success(stack)
        val links = readLinks(stack)
        var lit = 0
        var missing = 0
        var unloaded = 0
        for ((dimension, cell) in links.entries()) {
            val id = ResourceLocation.tryParse(dimension)
            val target = id?.let { level.server.getLevel(ResourceKey.create(Registries.DIMENSION, it)) }
            val pos = BlockPos(cell.x, cell.y, cell.z)
            if (target == null || target.chunkSource.getChunkNow(cell.x shr 4, cell.z shr 4) == null) {
                unloaded++
                continue
            }
            val state = target.getBlockState(pos)
            if (!target.worldBorder.isWithinBounds(pos) || !target.mayInteract(player, pos) ||
                BlastMath.tntWorth(WorldOps.blockName(target, cell.x, cell.y, cell.z)) == null) {
                missing++
                links.toggle(dimension, cell)
                continue
            }
            val entity = ValuedTntBlock.make(target, pos, state, player)
            entity.fuse = BlastConstants.DETONATOR_FUSE_TICKS
            if (!target.addFreshEntity(entity)) continue
            if (!target.removeBlock(pos, false)) {
                entity.discard()
                continue
            }
            links.toggle(dimension, cell)
            lit++
        }
        writeLinks(stack, links)
        player.displayClientMessage(Component.literal(DetonatorLinks.fireSummary(lit, missing, unloaded)), true)
        level.playSound(null, player.blockPosition(), SoundEvents.LEVER_CLICK, SoundSource.PLAYERS, 0.8f,
            if (lit > 0) 1.2f else 0.6f)
        return InteractionResultHolder.consume(stack)
    }

    override fun inventoryTick(stack: ItemStack, level: Level, entity: Entity, slot: Int, selected: Boolean) {
		if (entity !is ServerPlayer || level !is ServerLevel) return
		if (!selected && entity.offhandItem !== stack) return
		if (((level.gameTime + entity.id.toLong()) % 20L) != 0L) return

		val links = readLinks(stack)
		if (links.isEmpty()) return
		val dim = WorldOps.dimensionId(level)
		val positions = links.positionsIn(dim)
		if (positions.isEmpty()) return

		val passiveCap = min(BlastConfig.get().maxFold, 4096)
		var anyChanged = false
		for (pos in positions) {
			if (level.chunkSource.getChunkNow(pos.x shr 4, pos.z shr 4) == null) continue
			val name = WorldOps.blockName(level, pos.x, pos.y, pos.z)
			val blockWorth = BlastMath.tntWorth(name)
			if (blockWorth == null) {
				// Heavy ordnance links store the device's yield, not a valued-TNT worth. Refresh them so links pick up current yields.
				val ordnanceWorth = DetonatorGpsMath.refreshedOrdnanceWorth(name) ?: continue
				if (links.setWorth(dim, pos, ordnanceWorth)) {
					anyChanged = true
				}
				continue
			}
			val (cluster, clusterWorth) = BlastMath.tntCluster(pos, passiveCap) { p ->
				WorldOps.blockName(level, p.x, p.y, p.z)
			}
			val newWorth = BlastMath.massOf(cluster, clusterWorth, pos, blockWorth)
				.coerceAtMost(BlastConstants.MAX_YIELD_LONG)
			val oldWorth = links.worthOf(dim, pos)
			if (newWorth != oldWorth && (cluster.size < passiveCap || newWorth > oldWorth)) {
				if (links.setWorth(dim, pos, newWorth)) {
					anyChanged = true
				}
			}
		}
		if (anyChanged) {
			writeLinks(stack, links)
		}
	}

	companion object {
		fun readLinks(stack: ItemStack): DetonatorLinks {
			val customData = stack.get(DataComponents.CUSTOM_DATA) ?: return DetonatorLinks()
			val root = customData.copyTag()
			val dimsTag = root.getCompound(BlastConstants.LINKS_KEY)
			val raw = LinkedHashMap<String, IntArray>()
			for (dimKey in dimsTag.allKeys) {
				val arr = dimsTag.getIntArray(dimKey)
				raw[dimKey] = arr
			}
			val worthsTag = root.getCompound(BlastConstants.LINKS_WORTH_KEY)
			val rawWorths = if (!worthsTag.isEmpty) {
				LinkedHashMap<String, LongArray>().apply {
					for (dimKey in worthsTag.allKeys) {
						val arr = worthsTag.getLongArray(dimKey)
						put(dimKey, arr)
					}
				}
			} else {
				null
			}
			return DetonatorLinks.fromRawMap(raw, rawWorths)
		}

		fun writeLinks(stack: ItemStack, links: DetonatorLinks) {
			val existing = stack.get(DataComponents.CUSTOM_DATA)?.copyTag() ?: CompoundTag()
			if (links.isEmpty()) {
				existing.remove(BlastConstants.LINKS_KEY)
				existing.remove(BlastConstants.LINKS_WORTH_KEY)
				if (existing.isEmpty) {
					stack.remove(DataComponents.CUSTOM_DATA)
				} else {
					stack.set(DataComponents.CUSTOM_DATA, CustomData.of(existing))
				}
				return
			}
			val dimsTag = CompoundTag()
			for ((dim, flat) in links.byDimension()) {
				dimsTag.putIntArray(dim, flat)
			}
			val worthsTag = CompoundTag()
			for ((dim, arr) in links.worthsByDimension()) {
				worthsTag.putLongArray(dim, arr)
			}
			existing.put(BlastConstants.LINKS_KEY, dimsTag)
			existing.put(BlastConstants.LINKS_WORTH_KEY, worthsTag)
			stack.set(DataComponents.CUSTOM_DATA, CustomData.of(existing))
		}
	}
}
