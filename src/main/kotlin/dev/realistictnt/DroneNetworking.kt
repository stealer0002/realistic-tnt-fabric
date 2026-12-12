package dev.realistictnt

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking
import net.minecraft.network.RegistryFriendlyByteBuf
import net.minecraft.network.codec.StreamCodec
import net.minecraft.network.protocol.common.custom.CustomPacketPayload
import net.minecraft.resources.Identifier
import net.minecraft.server.level.ServerPlayer

/** A zero range ends the link. Only the pilot needs the server's radio setting. */
class DroneLink(val id: Int, val range: Int) : CustomPacketPayload {
	override fun type() = TYPE

	companion object {
		val TYPE = CustomPacketPayload.Type<DroneLink>(Identifier.fromNamespaceAndPath(RealisticTnt.MOD_ID, "drone_link"))
		val CODEC: StreamCodec<RegistryFriendlyByteBuf, DroneLink> = StreamCodec.of(
			{ b, p -> b.writeVarInt(p.id); b.writeVarInt(p.range) },
			{ b -> DroneLink(b.readVarInt(), b.readVarInt()) },
		)
	}
}

/** No coordinates or speed on the wire. The pilot can change only the controls of their current drone. */
class DroneInput(val id: Int, val keys: Int, val yaw: Float) : CustomPacketPayload {
	override fun type() = TYPE

	companion object {
		val TYPE = CustomPacketPayload.Type<DroneInput>(Identifier.fromNamespaceAndPath(RealisticTnt.MOD_ID, "drone_input"))
		val CODEC: StreamCodec<RegistryFriendlyByteBuf, DroneInput> = StreamCodec.of(
			{ b, p -> b.writeVarInt(p.id); b.writeByte(p.keys); b.writeFloat(p.yaw) },
			{ b -> DroneInput(b.readVarInt(), b.readByte().toInt(), b.readFloat()) },
		)
	}
}

object DroneNetworking {
	// Server thread only. One drone per player, no world scans or chunk tickets.
	internal val flights = HashMap<ServerPlayer, DroneEntity>()

	fun init() {
		PayloadTypeRegistry.clientboundPlay().register(DroneLink.TYPE, DroneLink.CODEC)
		PayloadTypeRegistry.serverboundPlay().register(DroneInput.TYPE, DroneInput.CODEC)
		ServerPlayNetworking.registerGlobalReceiver(DroneInput.TYPE) { input, ctx ->
			ctx.server().execute { flights[ctx.player()]?.control(input) }
		}
		ServerPlayConnectionEvents.DISCONNECT.register { handler, _ ->
			flights[handler.player]?.land(false)
		}
		ServerEntityEvents.ENTITY_UNLOAD.register { entity, _ ->
			if (entity is DroneEntity) entity.land()
		}
	}
}
