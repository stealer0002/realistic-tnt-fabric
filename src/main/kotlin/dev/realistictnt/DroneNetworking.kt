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
class DroneInput(val id: Int, val keys: Int, val yaw: Float, val pitch: Float = 0f) : CustomPacketPayload {
	override fun type() = TYPE

	companion object {
		val TYPE = CustomPacketPayload.Type<DroneInput>(Identifier.fromNamespaceAndPath(RealisticTnt.MOD_ID, "drone_input"))
		val CODEC: StreamCodec<RegistryFriendlyByteBuf, DroneInput> = StreamCodec.of(
			{ b, p -> b.writeVarInt(p.id); b.writeByte(p.keys); b.writeFloat(p.yaw); b.writeFloat(p.pitch) },
			{ b -> DroneInput(b.readVarInt(), b.readByte().toInt(), b.readFloat(), b.readFloat()) },
		)
	}
}

class DroneMark(val x: Int, val z: Int, val color: Int, val label: String) : CustomPacketPayload {
	override fun type() = TYPE
	companion object {
		val TYPE = CustomPacketPayload.Type<DroneMark>(Identifier.fromNamespaceAndPath(RealisticTnt.MOD_ID, "drone_mark"))
		val CODEC: StreamCodec<RegistryFriendlyByteBuf, DroneMark> = StreamCodec.of(
			{ b, p -> b.writeInt(p.x); b.writeInt(p.z); b.writeInt(p.color); b.writeUtf(p.label, 64) },
			{ b -> DroneMark(b.readInt(), b.readInt(), b.readInt(), b.readUtf(64)) },
		)
	}
}

object DroneNetworking {
	// Server thread only. One drone per player, no world scans or chunk tickets.
	internal val flights = HashMap<ServerPlayer, DroneEntity>()

	private val loaded = HashSet<DroneEntity>()

	internal fun canPlace(player: net.minecraft.world.entity.player.Player): Boolean {
		val cfg = dev.realistictnt.core.BlastConfig.get()
		var own = 0
		var total = 0
		for (d in loaded) {
			if (d.level() !== player.level()) continue
			if (++total >= cfg.droneTotal || (d.owner == player.uuid && ++own >= cfg.droneLimit)) return false
		}
		return true
	}

	fun init() {
		ServerEntityEvents.ENTITY_LOAD.register { entity, _ ->
			if (entity is DroneEntity) loaded.add(entity)
		}
		PayloadTypeRegistry.clientboundPlay().register(DroneMark.TYPE, DroneMark.CODEC)
		PayloadTypeRegistry.clientboundPlay().register(DroneLink.TYPE, DroneLink.CODEC)
		PayloadTypeRegistry.serverboundPlay().register(DroneInput.TYPE, DroneInput.CODEC)
		ServerPlayNetworking.registerGlobalReceiver(DroneInput.TYPE) { input, ctx ->
			ctx.server().execute { flights[ctx.player()]?.control(input) }
		}
		ServerPlayConnectionEvents.DISCONNECT.register { handler, _ ->
			flights[handler.player]?.land(false)
		}
		ServerEntityEvents.ENTITY_UNLOAD.register { entity, _ ->
			if (entity is DroneEntity) {
				loaded.remove(entity)
				entity.land()
			}
		}
	}
}
