package dev.realistictnt.port

import dev.realistictnt.*
import dev.realistictnt.core.BlastConfig
import net.fabricmc.loader.api.FabricLoader
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents
import net.fabricmc.fabric.api.entity.event.v1.ServerEntityWorldChangeEvents
import net.fabricmc.api.ModInitializer
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry
import net.fabricmc.fabric.api.networking.v1.PlayerLookup
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking
import net.minecraft.network.FriendlyByteBuf
import net.minecraft.network.codec.StreamCodec
import net.minecraft.network.protocol.common.custom.CustomPacketPayload
import net.minecraft.resources.ResourceLocation
import net.minecraft.world.phys.Vec3
import org.slf4j.LoggerFactory
import java.util.UUID

data class Wave(val id: UUID, val center: Vec3, val power: Float) : CustomPacketPayload {
    override fun type() = TYPE

    companion object {
        val TYPE = CustomPacketPayload.Type<Wave>(ResourceLocation.fromNamespaceAndPath("realistic_tnt", "wave"))
        val CODEC = StreamCodec.of<FriendlyByteBuf, Wave>(
            { buf, wave ->
                buf.writeUUID(wave.id)
                buf.writeVec3(wave.center)
                buf.writeFloat(wave.power)
            },
            { Wave(it.readUUID(), it.readVec3(), it.readFloat()) }
        )
    }
}

data class Receipt(val id: UUID) : CustomPacketPayload {
    override fun type() = TYPE

    companion object {
        val TYPE = CustomPacketPayload.Type<Receipt>(ResourceLocation.fromNamespaceAndPath("realistic_tnt", "receipt"))
        val CODEC = StreamCodec.of<FriendlyByteBuf, Receipt>(
            { buf, receipt -> buf.writeUUID(receipt.id) }, { Receipt(it.readUUID()) }
        )
    }
}

// No client coordinates or gameplay actions. Only acknowledge outstanding IDs for this connection.
class Receipts {
    private val pending = mutableMapOf<UUID, LinkedHashSet<UUID>>()

    fun sent(player: UUID, id: UUID) {
        val ids = pending.getOrPut(player) { linkedSetOf() }
        ids.add(id)
        if (ids.size > 64) ids.remove(ids.first())
    }

    fun accept(player: UUID, id: UUID) = pending[player]?.remove(id) == true
    fun clear(player: UUID) { pending.remove(player) }
}

class WaveServer : ModInitializer {
    private val receipts = Receipts()
    private val log = LoggerFactory.getLogger("realistic_tnt")

    override fun onInitialize() {
        BlastConfig.load(FabricLoader.getInstance().configDir) { log.warn(it) }
        Blasts.init()
        net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback.EVENT.register { dispatcher, _, _ ->
            TntCommand.register(dispatcher)
        }
        ModAttachments.init()
        ModContent.init()
        RadiationEffects.init()
        ModSoundEvents.init()
        FalloutNetworking.init()
        TsunamiNetwork.init()
        NotebookNetwork.init()
        ServerTickEvents.END_WORLD_TICK.register { level ->
            FireEngine.onLevelTick(level)
            NuclearWinter.onLevelTick(level)
            FalloutEngine.onLevelTick(level)
        }
        ServerLifecycleEvents.SERVER_STOPPING.register {
            FireEngine.onServerStopping()
            NuclearWinter.onServerStopping()
        }
        ServerPlayConnectionEvents.JOIN.register { handler, _, _ -> NuclearWinter.sendTo(handler.player) }
        ServerEntityWorldChangeEvents.AFTER_PLAYER_CHANGE_WORLD.register { player, _, _ -> NuclearWinter.sendTo(player) }
        PayloadTypeRegistry.playS2C().register(Wave.TYPE, Wave.CODEC)
        PayloadTypeRegistry.playC2S().register(Receipt.TYPE, Receipt.CODEC)
        ServerPlayNetworking.registerGlobalReceiver(Receipt.TYPE) { receipt, context ->
            val player = context.player().uuid
            if (receipts.accept(player, receipt.id)) log.debug("Wave {} acknowledged by {}", receipt.id, player)
        }
        ServerPlayConnectionEvents.DISCONNECT.register { handler, _ -> receipts.clear(handler.player.uuid) }
        WaveEvent.EVENT.register { level, x, y, z, radius ->
            val wave = Wave(UUID.randomUUID(), Vec3(x, y, z), radius)
            for (player in PlayerLookup.around(level, wave.center, 128.0)) {
                if (!ServerPlayNetworking.canSend(player, Wave.TYPE)) continue
                receipts.sent(player.uuid, wave.id)
                ServerPlayNetworking.send(player, wave)
            }
        }
    }
}
