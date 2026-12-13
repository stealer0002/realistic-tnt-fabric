package dev.realistictnt

import dev.realistictnt.core.TacticalRemoteState
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking
import net.minecraft.network.RegistryFriendlyByteBuf
import net.minecraft.network.codec.StreamCodec
import net.minecraft.network.protocol.common.custom.CustomPacketPayload
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.InteractionHand
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Item
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.network.chat.Component
import net.minecraft.core.BlockPos
import net.minecraft.core.registries.BuiltInRegistries
import dev.realistictnt.core.OrdnanceRegistry

object NotebookNetwork {
    fun init() {
        LodMap.init()
        PayloadTypeRegistry.playS2C().register(OpenAssemblyScreenPayload.TYPE, OpenAssemblyScreenPayload.CODEC)
        PayloadTypeRegistry.playC2S().register(AssembleOrdnancePayload.TYPE, AssembleOrdnancePayload.CODEC)
        ServerPlayNetworking.registerGlobalReceiver(AssembleOrdnancePayload.TYPE) { payload, context ->
            handleAssembleOrdnance(context.player(), payload)
        }
        ServerLifecycleEvents.SERVER_STOPPING.register { LodMap.onServerStopping() }
        PayloadTypeRegistry.playS2C().register(OpenTacticalRemotePayload.TYPE, OpenTacticalRemotePayload.CODEC)
        PayloadTypeRegistry.playC2S().register(SaveTacticalRemotePayload.TYPE, SaveTacticalRemotePayload.CODEC)
        ServerPlayNetworking.registerGlobalReceiver(SaveTacticalRemotePayload.TYPE) { payload, context ->
            val player = context.player()
            val stack = resolveRemoteStack(player, payload.offHand) ?: return@registerGlobalReceiver
            TacticalRemoteItem.writeState(stack, payload.state.sanitized())
            player.inventory.setChanged()
            player.inventoryMenu.broadcastChanges()
        }
    }

    fun handleAssembleOrdnance(player: net.minecraft.world.entity.player.Player, payload: AssembleOrdnancePayload) {
        val level = player.level() as? net.minecraft.server.level.ServerLevel ?: return
        val pos = payload.tablePos
        if (!player.isAlive || player.isSpectator || !level.isInWorldBounds(pos)) return
        if (!level.worldBorder.isWithinBounds(pos) || !player.canInteractWithBlock(pos, 1.0)) return
        val chunk = level.chunkSource.getChunkNow(pos.x shr 4, pos.z shr 4) ?: return
        if (!chunk.getBlockState(pos).`is`(ModContent.BOMB_ASSEMBLY_TABLE)) return

        val recipe = OrdnanceRegistry.recipeById(payload.recipeId) ?: return
        val outputItem = resolveRegisteredItem(recipe.outputItemId) ?: run {
            player.notice(Component.literal("This recipe is not available in the 1.21.1 port yet."))
            return
        }

        val resolvedIngredients = ArrayList<Pair<Item, Int>>(recipe.ingredients.size)
        for (ing in recipe.ingredients) {
            if (ing.count <= 0) return
            val item = resolveRegisteredItem(ing.itemId) ?: return
            resolvedIngredients.add(item to ing.count)
        }

        val inv = player.inventory
        if (!player.isCreative) {
            for ((item, needed) in resolvedIngredients) {
                var available = 0
                for (slot in 0 until inv.containerSize) {
                    val stack = inv.getItem(slot)
                    if (!stack.isEmpty && stack.`is`(item)) {
                        available += stack.count
                        if (available >= needed) break
                    }
                }
                if (available < needed) {
                    player.notice(
                        Component.literal("Missing ingredients for assembly")
                            .withStyle { it.withColor(0xFF5555) }
                    )
                    return
                }
            }

            for ((item, needed) in resolvedIngredients) {
                var remaining = needed
                for (slot in 0 until inv.containerSize) {
                    if (remaining <= 0) break
                    val stack = inv.getItem(slot)
                    if (!stack.isEmpty && stack.`is`(item)) {
                        val take = minOf(remaining, stack.count)
                        inv.removeItem(slot, take)
                        remaining -= take
                    }
                }
            }
        }

        val crafted = ItemStack(outputItem, 1)
        // Inventory handles overflow as a player drop independently of the doTileDrops rule.
        val craftedName = crafted.hoverName.string
        inv.placeItemBackInInventory(crafted, false)
        inv.setChanged()
        player.inventoryMenu.broadcastChanges()
        level.playSound(null, pos, SoundEvents.ANVIL_USE, SoundSource.BLOCKS, 0.8f, 1.1f)
        player.notice(
            Component.literal("Assembled $craftedName")
                .withStyle { it.withColor(0x55FF55) }
        )
    }

    private fun net.minecraft.world.entity.player.Player.notice(text: Component) = displayClientMessage(text, true)

    private fun resolveRegisteredItem(itemId: String): Item? {
        val id = ResourceLocation.tryParse(itemId) ?: return null
        if (!BuiltInRegistries.ITEM.containsKey(id)) return null
        return BuiltInRegistries.ITEM.get(id)
    }

    internal fun resolveRemoteStack(player: ServerPlayer, offHand: Boolean): ItemStack? {
        val primaryHand = if (offHand) InteractionHand.OFF_HAND else InteractionHand.MAIN_HAND
        val primary = player.getItemInHand(primaryHand)
        if (primary.`is`(ModContent.TACTICAL_REMOTE)) return primary
        val secondaryHand = if (offHand) InteractionHand.MAIN_HAND else InteractionHand.OFF_HAND
        val secondary = player.getItemInHand(secondaryHand)
        if (secondary.`is`(ModContent.TACTICAL_REMOTE)) return secondary
        val inv = player.inventory
        for (slot in 0 until inv.containerSize) {
            val stack = inv.getItem(slot)
            if (!stack.isEmpty && stack.`is`(ModContent.TACTICAL_REMOTE)) {
                return stack
            }
        }
        return null
    }
}

data class OpenTacticalRemotePayload(val offHand: Boolean) : CustomPacketPayload {
	override fun type(): CustomPacketPayload.Type<OpenTacticalRemotePayload> = TYPE

	companion object {
		val TYPE: CustomPacketPayload.Type<OpenTacticalRemotePayload> =
			CustomPacketPayload.Type(ResourceLocation.fromNamespaceAndPath("realistic_tnt", "open_tactical_remote"))

		val CODEC: StreamCodec<RegistryFriendlyByteBuf, OpenTacticalRemotePayload> = StreamCodec.of(
			{ buf, payload -> buf.writeBoolean(payload.offHand) },
			{ buf -> OpenTacticalRemotePayload(buf.readBoolean()) },
		)
	}
}

data class SaveTacticalRemotePayload(
	val offHand: Boolean,
	val state: TacticalRemoteState,
) : CustomPacketPayload {
	override fun type(): CustomPacketPayload.Type<SaveTacticalRemotePayload> = TYPE

	companion object {
		val TYPE: CustomPacketPayload.Type<SaveTacticalRemotePayload> =
			CustomPacketPayload.Type(ResourceLocation.fromNamespaceAndPath("realistic_tnt", "save_tactical_remote"))

		val CODEC: StreamCodec<RegistryFriendlyByteBuf, SaveTacticalRemotePayload> = StreamCodec.of(
			{ buf, payload ->
				val clean = payload.state.sanitized()
				buf.writeBoolean(payload.offHand)
				buf.writeUtf(clean.selectedId, 64)
				buf.writeBoolean(clean.airburst)
				buf.writeBoolean(clean.parachute)
				buf.writeBoolean(clean.siren)
				buf.writeFloat(clean.powerMult)
				buf.writeVarInt(clean.burstHeight)
				buf.writeFloat(clean.dropSpeed)
				buf.writeVarInt(clean.dropAltitude)
				buf.writeVarInt(clean.strikeRange)
				buf.writeVarInt(clean.cooldownTicks)
				buf.writeVarInt(clean.formation)
				buf.writeBoolean(clean.cinematic)
			},
			{ buf ->
				val offHand = buf.readBoolean()
				val state = TacticalRemoteState(
					selectedId = buf.readUtf(64),
					airburst = buf.readBoolean(),
					parachute = buf.readBoolean(),
					siren = buf.readBoolean(),
					powerMult = buf.readFloat(),
					burstHeight = buf.readVarInt(),
					dropSpeed = buf.readFloat(),
					dropAltitude = buf.readVarInt(),
					strikeRange = buf.readVarInt(),
					cooldownTicks = buf.readVarInt(),
					formation = buf.readVarInt(),
					cinematic = buf.readBoolean(),
				).sanitized()
				SaveTacticalRemotePayload(offHand, state)
			},
		)
	}
}

data class OpenAssemblyScreenPayload(val pos: BlockPos) : CustomPacketPayload {
	override fun type(): CustomPacketPayload.Type<OpenAssemblyScreenPayload> = TYPE

	companion object {
		val TYPE: CustomPacketPayload.Type<OpenAssemblyScreenPayload> =
			CustomPacketPayload.Type(ResourceLocation.fromNamespaceAndPath("realistic_tnt", "open_assembly_screen"))

		val CODEC: StreamCodec<RegistryFriendlyByteBuf, OpenAssemblyScreenPayload> = StreamCodec.of(
			{ buf, payload -> buf.writeBlockPos(payload.pos) },
			{ buf -> OpenAssemblyScreenPayload(buf.readBlockPos()) },
		)
	}
}

data class AssembleOrdnancePayload(
	val tablePos: BlockPos,
	val recipeId: String,
) : CustomPacketPayload {
	override fun type(): CustomPacketPayload.Type<AssembleOrdnancePayload> = TYPE

	companion object {
		val TYPE: CustomPacketPayload.Type<AssembleOrdnancePayload> =
			CustomPacketPayload.Type(ResourceLocation.fromNamespaceAndPath("realistic_tnt", "assemble_ordnance"))

		val CODEC: StreamCodec<RegistryFriendlyByteBuf, AssembleOrdnancePayload> = StreamCodec.of(
			{ buf, payload ->
				buf.writeBlockPos(payload.tablePos)
				buf.writeUtf(payload.recipeId, 64)
			},
			{ buf -> AssembleOrdnancePayload(buf.readBlockPos(), buf.readUtf(64)) },
		)
	}
}
