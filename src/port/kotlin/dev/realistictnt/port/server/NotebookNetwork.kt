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

object NotebookNetwork {
    fun init() {
        LodMap.init()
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
