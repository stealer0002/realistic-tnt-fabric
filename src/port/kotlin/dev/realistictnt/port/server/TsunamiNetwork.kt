package dev.realistictnt

import net.fabricmc.fabric.api.event.lifecycle.v1.*
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking
import net.minecraft.network.RegistryFriendlyByteBuf
import net.minecraft.network.codec.StreamCodec
import net.minecraft.network.protocol.common.custom.CustomPacketPayload
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.level.ServerLevel

object TsunamiNetwork {
    fun init() {
        PayloadTypeRegistry.playS2C().register(TsunamiSpawnPayload.TYPE, TsunamiSpawnPayload.CODEC)
        PayloadTypeRegistry.playS2C().register(TsunamiSyncPayload.TYPE, TsunamiSyncPayload.CODEC)
        ServerChunkEvents.CHUNK_UNLOAD.register(TsunamiEngine::onChunkUnload)
        ServerWorldEvents.UNLOAD.register { _, world -> TsunamiEngine.onLevelUnload(world) }
        ServerLifecycleEvents.SERVER_STOPPING.register(TsunamiEngine::onServerStopping)
        ServerTickEvents.END_WORLD_TICK.register { TsunamiEngine.onLevelTick(it) }
    }

    fun sendToNearby(level: ServerLevel, x: Double, y: Double, z: Double, maxDist: Double, payload: CustomPacketPayload) {
        for (player in level.players()) {
            if (player.distanceToSqr(x, y, z) <= maxDist * maxDist && ServerPlayNetworking.canSend(player, payload.type())) {
                ServerPlayNetworking.send(player, payload)
            }
        }
    }
}

data class TsunamiSpawnPayload(
	val waveId: Int,
	val dimension: String,
	val cx: Double,
	val seaLevel: Double,
	val cz: Double,
	val peakHeight: Float,
	val speedBlocksPerSec: Float,
	val startRadius: Float,
	val travelDist: Float,
	val thickness: Float,
	val seed: Float,
	val sectorScales: FloatArray,
	val sectorStartR: FloatArray,
) : CustomPacketPayload {
	override fun type(): CustomPacketPayload.Type<TsunamiSpawnPayload> = TYPE

	companion object {
		val TYPE: CustomPacketPayload.Type<TsunamiSpawnPayload> =
			CustomPacketPayload.Type(ResourceLocation.fromNamespaceAndPath("realistic_tnt", "tsunami_spawn"))

		val CODEC: StreamCodec<RegistryFriendlyByteBuf, TsunamiSpawnPayload> = StreamCodec.of(
			{ buf, payload ->
				buf.writeVarInt(payload.waveId)
				buf.writeUtf(payload.dimension)
				buf.writeDouble(payload.cx)
				buf.writeDouble(payload.seaLevel)
				buf.writeDouble(payload.cz)
				buf.writeFloat(payload.peakHeight)
				buf.writeFloat(payload.speedBlocksPerSec)
				buf.writeFloat(payload.startRadius)
				buf.writeFloat(payload.travelDist)
				buf.writeFloat(payload.thickness)
				buf.writeFloat(payload.seed)
				for (i in 0 until 16) buf.writeFloat(payload.sectorScales.getOrElse(i) { 0.0f })
				for (i in 0 until 16) buf.writeFloat(payload.sectorStartR.getOrElse(i) { 0.0f })
			},
			{ buf ->
				val waveId = buf.readVarInt()
				val dimension = buf.readUtf()
				val cx = buf.readDouble()
				val seaLevel = buf.readDouble()
				val cz = buf.readDouble()
				val peakHeight = buf.readFloat()
				val speedBlocksPerSec = buf.readFloat()
				val startRadius = buf.readFloat()
				val travelDist = buf.readFloat()
				val thickness = buf.readFloat()
				val seed = buf.readFloat()
				val scales = FloatArray(16) { buf.readFloat() }
				val startR = FloatArray(16) { buf.readFloat() }
				TsunamiSpawnPayload(
					waveId, dimension, cx, seaLevel, cz,
					peakHeight, speedBlocksPerSec, startRadius, travelDist, thickness, seed,
					scales, startR,
				)
			},
		)
	}
}

data class TsunamiSyncPayload(
	val waveId: Int,
	val dimension: String,
	val ticks: Int,
	val crestRadius: Float,
	val sectorScales: FloatArray,
	val finished: Boolean,
) : CustomPacketPayload {
	override fun type(): CustomPacketPayload.Type<TsunamiSyncPayload> = TYPE

	companion object {
		val TYPE: CustomPacketPayload.Type<TsunamiSyncPayload> =
			CustomPacketPayload.Type(ResourceLocation.fromNamespaceAndPath("realistic_tnt", "tsunami_sync"))

		val CODEC: StreamCodec<RegistryFriendlyByteBuf, TsunamiSyncPayload> = StreamCodec.of(
			{ buf, payload ->
				buf.writeVarInt(payload.waveId)
				buf.writeUtf(payload.dimension)
				buf.writeVarInt(payload.ticks.coerceAtLeast(0))
				buf.writeFloat(payload.crestRadius)
				for (i in 0 until 16) {
					val v = (payload.sectorScales.getOrElse(i) { 0.0f }.coerceIn(0.0f, 1.0f) * 255.0f).toInt()
					buf.writeByte(v)
				}
				buf.writeBoolean(payload.finished)
			},
			{ buf ->
				val waveId = buf.readVarInt()
				val dimension = buf.readUtf()
				val ticks = buf.readVarInt()
				val crest = buf.readFloat()
				val scales = FloatArray(16) { (buf.readByte().toInt() and 0xFF) / 255.0f }
				val finished = buf.readBoolean()
				TsunamiSyncPayload(waveId, dimension, ticks, crest, scales, finished)
			},
		)
	}
}
