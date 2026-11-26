package dev.realistictnt

import dev.realistictnt.core.BlastConstants
import dev.realistictnt.core.BlastMath
import dev.realistictnt.core.DetonatorLinks
import dev.realistictnt.core.Int3
import dev.realistictnt.core.ToggleResult
import net.minecraft.core.BlockPos
import net.minecraft.core.component.DataComponents
import net.minecraft.nbt.CompoundTag
import net.minecraft.network.chat.Component
import net.minecraft.resources.Identifier
import net.minecraft.resources.ResourceKey
import net.minecraft.core.registries.Registries
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.world.InteractionHand
import net.minecraft.world.InteractionResult
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.TooltipFlag
import net.minecraft.world.item.component.CustomData
import net.minecraft.world.item.component.TooltipDisplay
import net.minecraft.world.item.context.UseOnContext
import net.minecraft.world.level.Level
import java.util.function.Consumer

class DetonatorItem(properties: Properties) : Item(properties) {

	override fun appendHoverText(
		stack: ItemStack,
		context: TooltipContext,
		tooltipDisplay: TooltipDisplay,
		tooltipAdder: Consumer<Component>,
		flag: TooltipFlag,
	) {
		val count = readLinks(stack).total()
		if (count == 0) {
			tooltipAdder.accept(Component.literal("No TNT linked").withStyle { it.withColor(0xAAAAAA) })
		} else {
			tooltipAdder.accept(
				Component.literal("Linked: $count / ${BlastConstants.MAX_LINKS} TNT")
					.withStyle { it.withColor(0xFFAA00) }
			)
		}
	}

	override fun useOn(context: UseOnContext): InteractionResult {
		val level = context.level
		val pos = context.clickedPos
		val player = context.player ?: return InteractionResult.FAIL
		if (level !is ServerLevel) {
			val blockName = level.getBlockState(pos).block
			val key = net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(blockName).toString()
			return if (BlastMath.tntWorth(key) != null) InteractionResult.SUCCESS else InteractionResult.FAIL
		}

		val name = WorldOps.blockName(level, pos.x, pos.y, pos.z)
		if (BlastMath.tntWorth(name) == null) {
			return InteractionResult.FAIL
		}
		val dimension = WorldOps.dimensionId(level)
		val stack = context.itemInHand
		val links = readLinks(stack)
		val sp = player as? ServerPlayer

		return when (val result = links.toggle(dimension, Int3(pos.x, pos.y, pos.z))) {
			is ToggleResult.Linked -> {
				writeLinks(stack, links)
				sp?.sendOverlayMessage(Component.literal("Linked TNT (${result.total}/${BlastConstants.MAX_LINKS})"))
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

	override fun use(level: Level, player: Player, hand: InteractionHand): InteractionResult {
		val stack = player.getItemInHand(hand)
		val links = readLinks(stack)
		if (level !is ServerLevel) {
			return if (links.isEmpty()) InteractionResult.CONSUME else InteractionResult.SUCCESS
		}
		val sp = player as? ServerPlayer ?: return InteractionResult.FAIL
		if (links.isEmpty()) {
			sp.sendOverlayMessage(Component.literal("Detonator: no TNT linked"))
			level.playSound(null, player.x, player.y, player.z, SoundEvents.UI_BUTTON_CLICK.value(), SoundSource.PLAYERS, 0.5f, 0.8f)
			return InteractionResult.CONSUME
		}

		val targets = links.entries()
		links.clear()
		writeLinks(stack, links)

		var lit = 0
		var missing = 0
		var unloaded = 0
		val server = level.server

		for ((dim, pos) in targets) {
			val dimId = Identifier.tryParse(dim)
			val targetLevel = if (dimId != null) server.getLevel(ResourceKey.create(Registries.DIMENSION, dimId)) else null
			if (targetLevel == null || targetLevel.chunkSource.getChunkNow(pos.x shr 4, pos.z shr 4) == null) {
				unloaded++
				continue
			}
			val state = WorldOps.blockState(targetLevel, pos.x, pos.y, pos.z)
			val name = state?.let { WorldOps.blockName(it) } ?: ""
			val worth = BlastMath.tntWorth(name)
			if (worth == null || state == null) {
				missing++
				continue
			}
			val primed = FuseController.withFixedFuseSuppress {
				WorldOps.lightValuedBlock(targetLevel, pos, state, worth, BlastConstants.DETONATOR_FUSE_TICKS, true)
			}
			if (primed != null) {
				FuseController.followLitFixed(targetLevel, pos, worth, BlastConstants.DETONATOR_FUSE_TICKS, primed.id)
				lit++
			} else {
				unloaded++
			}
		}

		val summary = DetonatorLinks.fireSummary(lit, missing, unloaded)
		sp.sendSystemMessage(Component.literal(summary))
		if (lit == 0) {
			sp.sendOverlayMessage(Component.literal(summary))
		}
		level.playSound(
			null,
			player.x,
			player.y,
			player.z,
			SoundEvents.LEVER_CLICK,
			SoundSource.PLAYERS,
			0.8f,
			if (lit > 0) 1.2f else 0.6f
		)
		WorldOps.debug { "detonator fired: lit=$lit, missing=$missing, unloaded=$unloaded" }
		return if (lit > 0) InteractionResult.SUCCESS else InteractionResult.CONSUME
	}

	companion object {
		fun readLinks(stack: ItemStack): DetonatorLinks {
			val customData = stack.get(DataComponents.CUSTOM_DATA) ?: return DetonatorLinks()
			val root = customData.copyTag()
			val dimsTag = root.getCompound(BlastConstants.LINKS_KEY).orElse(null) ?: return DetonatorLinks()
			val raw = LinkedHashMap<String, IntArray>()
			for (dimKey in dimsTag.keySet()) {
				val arr = dimsTag.getIntArray(dimKey).orElse(null) ?: continue
				raw[dimKey] = arr
			}
			return DetonatorLinks.fromRawMap(raw)
		}

		fun writeLinks(stack: ItemStack, links: DetonatorLinks) {
			val existing = stack.get(DataComponents.CUSTOM_DATA)?.copyTag() ?: CompoundTag()
			if (links.isEmpty()) {
				existing.remove(BlastConstants.LINKS_KEY)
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
			existing.put(BlastConstants.LINKS_KEY, dimsTag)
			stack.set(DataComponents.CUSTOM_DATA, CustomData.of(existing))
		}
	}
}
