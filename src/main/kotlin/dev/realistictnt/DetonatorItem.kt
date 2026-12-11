package dev.realistictnt

import dev.realistictnt.core.BlastConfig
import dev.realistictnt.core.BlastConstants
import dev.realistictnt.core.BlastMath
import dev.realistictnt.core.DetonatorGpsMath
import dev.realistictnt.core.DetonatorLinks
import dev.realistictnt.core.Int2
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
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.TooltipFlag
import net.minecraft.world.item.component.CustomData
import net.minecraft.world.item.component.TooltipDisplay
import net.minecraft.world.item.context.UseOnContext
import net.minecraft.world.level.Level
import net.minecraft.world.level.gamerules.GameRules
import java.util.function.Consumer
import kotlin.math.min

class DetonatorItem(properties: Properties) : Item(properties) {

	@Suppress("OVERRIDE_DEPRECATION")
	override fun appendHoverText(
		stack: ItemStack,
		context: TooltipContext,
		tooltipDisplay: TooltipDisplay,
		tooltipAdder: Consumer<Component>,
		flag: TooltipFlag,
	) {
		val links = readLinks(stack)
		val count = links.total()
		if (count == 0) {
			tooltipAdder.accept(Component.literal("No TNT linked").withStyle { it.withColor(0xAAAAAA) })
			tooltipAdder.accept(Component.literal("Right-click TNT to link (unlimited range)").withStyle { it.withColor(0x666666) })
		} else {
			tooltipAdder.accept(
				Component.literal("Linked: $count / ${BlastConstants.MAX_LINKS} TNT (GPS active)")
					.withStyle { it.withColor(0xFFAA00) }
			)
			val entries = links.entries()
			for ((dim, pos) in entries.take(3)) {
				val worth = links.worthOf(dim, pos)
				val suffix = if (worth > 1L) " (${BlastMath.formatYield(worth)})" else ""
				tooltipAdder.accept(
					Component.literal("GPS Target: ${pos.x}, ${pos.y}, ${pos.z}$suffix")
						.withStyle { it.withColor(0x55FF55) }
				)
			}
			if (entries.size > 3) {
				tooltipAdder.accept(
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
			if (OrdnanceBlocks.isOrdnanceBlock(clickedState)) {
				return InteractionResult.SUCCESS
			}
			val blockName = clickedState.block
			val key = net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(blockName).toString()
			return if (BlastMath.tntWorth(key) != null) InteractionResult.SUCCESS else InteractionResult.FAIL
		}

		val stack = context.itemInHand
		val links = readLinks(stack)
		val dimension = WorldOps.dimensionId(level)
		val sp = player as? ServerPlayer

		OrdnanceBlocks.specForBlock(clickedState)?.let { spec ->
			val core = spec.corePos(pos, clickedState)
			val cell = Int3(core.x, core.y, core.z)
			val worth = spec.entry.baseYield.toLong().coerceIn(1L, BlastConstants.MAX_YIELD_LONG)
			return when (val result = links.toggle(dimension, cell, worth)) {
				is ToggleResult.Linked -> {
					writeLinks(stack, links)
					sp?.sendOverlayMessage(Component.literal("Linked ${spec.entry.displayName} at ${core.x}, ${core.y}, ${core.z} (${result.total}/${BlastConstants.MAX_LINKS})"))
					level.playSound(null, player.x, player.y, player.z, SoundEvents.NOTE_BLOCK_PLING.value(), SoundSource.PLAYERS, 0.7f, 1.4f)
					InteractionResult.SUCCESS
				}
				is ToggleResult.Unlinked -> {
					writeLinks(stack, links)
					sp?.sendOverlayMessage(Component.literal("Unlinked ${spec.entry.displayName} (${result.total}/${BlastConstants.MAX_LINKS})"))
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
		// Lighting here skips TntBlock.prime, where vanilla checks the rule, so the detonator checks it itself.
		if (!level.gameRules.get(GameRules.TNT_EXPLODES)) {
			sp.sendOverlayMessage(Component.literal("Detonator: TNT is disabled on this world (tntExplodes)"))
			level.playSound(null, player.x, player.y, player.z, SoundEvents.UI_BUTTON_CLICK.value(), SoundSource.PLAYERS, 0.5f, 0.6f)
			return InteractionResult.FAIL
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
			if (targetLevel == null) {
				unloaded++
				continue
			}
			if (!targetLevel.isInWorldBounds(BlockPos(pos.x, pos.y, pos.z)) || !targetLevel.worldBorder.isWithinBounds(BlockPos(pos.x, pos.y, pos.z))) {
				missing++
				continue
			}
			val chunk = Int2(pos.x shr 4, pos.z shr 4)
			val tempHeld = FuseController.ensureChunkLoadedForRemote(targetLevel, chunk)
			try {
				val state = WorldOps.blockState(targetLevel, pos.x, pos.y, pos.z)
				if (state != null && OrdnanceBlocks.isOrdnanceBlock(state)) {
					val ordnance = OrdnanceBlocks.ignite(
						targetLevel,
						BlockPos(pos.x, pos.y, pos.z),
						fuseTicks = BlastConstants.DETONATOR_FUSE_TICKS,
					)
					if (ordnance != null) {
						StrikeChunkHolds.holdRemoteFuse(targetLevel, ordnance)
						lit++
					} else {
						unloaded++
					}
					continue
				}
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
					FuseController.followLitFixed(
						targetLevel,
						pos,
						worth,
						BlastConstants.DETONATOR_FUSE_TICKS,
						primed.id,
						remoteUnloaded = tempHeld,
					)
					lit++
				} else {
					unloaded++
				}
			} finally {
				if (tempHeld) {
					FuseController.releaseRemoteChunkHold(targetLevel, chunk)
				}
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

	override fun inventoryTick(stack: ItemStack, level: ServerLevel, entity: Entity, slot: EquipmentSlot?) {
		if (entity !is ServerPlayer) return
		if (slot != EquipmentSlot.MAINHAND && slot != EquipmentSlot.OFFHAND) return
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
			val dimsTag = root.getCompound(BlastConstants.LINKS_KEY).orElse(null) ?: return DetonatorLinks()
			val raw = LinkedHashMap<String, IntArray>()
			for (dimKey in dimsTag.keySet()) {
				val arr = dimsTag.getIntArray(dimKey).orElse(null) ?: continue
				raw[dimKey] = arr
			}
			val worthsTag = root.getCompound(BlastConstants.LINKS_WORTH_KEY).orElse(null)
			val rawWorths = if (worthsTag != null) {
				LinkedHashMap<String, LongArray>().apply {
					for (dimKey in worthsTag.keySet()) {
						val arr = worthsTag.getLongArray(dimKey).orElse(null) ?: continue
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
