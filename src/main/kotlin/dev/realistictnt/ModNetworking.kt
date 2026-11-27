package dev.realistictnt

import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking
import net.minecraft.network.RegistryFriendlyByteBuf
import net.minecraft.network.codec.StreamCodec
import net.minecraft.network.protocol.common.custom.CustomPacketPayload
import net.minecraft.resources.Identifier
import net.minecraft.server.level.ServerLevel

data class TrailPoint(
	val x: Double,
	val y: Double,
	val z: Double,
	val vx: Double,
	val vy: Double,
	val vz: Double,
)

data class BlastSpawnPayload(
	val blastId: Long,
	val dimension: String,
	val cx: Double,
	val cy: Double,
	val cz: Double,
	val hasGround: Boolean,
	val groundY: Double,
	val power: Float,
	val yieldTnt: Float,
	val size: Float,
	val seed: Float,
	val isUpdate: Boolean,
	val crumbBlockIds: List<String>,
) : CustomPacketPayload {
	override fun type(): CustomPacketPayload.Type<BlastSpawnPayload> = TYPE

	companion object {
		val TYPE: CustomPacketPayload.Type<BlastSpawnPayload> =
			CustomPacketPayload.Type(Identifier.fromNamespaceAndPath(RealisticTnt.MOD_ID, "blast_spawn"))

		val CODEC: StreamCodec<RegistryFriendlyByteBuf, BlastSpawnPayload> = StreamCodec.of(
			{ buf, payload ->
				buf.writeVarLong(payload.blastId)
				buf.writeUtf(payload.dimension)
				buf.writeDouble(payload.cx)
				buf.writeDouble(payload.cy)
				buf.writeDouble(payload.cz)
				buf.writeBoolean(payload.hasGround)
				buf.writeDouble(payload.groundY)
				buf.writeFloat(payload.power)
				buf.writeFloat(payload.yieldTnt)
				buf.writeFloat(payload.size)
				buf.writeFloat(payload.seed)
				buf.writeBoolean(payload.isUpdate)
				val count = payload.crumbBlockIds.size.coerceAtMost(8)
				buf.writeVarInt(count)
				for (i in 0 until count) {
					buf.writeUtf(payload.crumbBlockIds[i])
				}
			},
			{ buf ->
				val blastId = buf.readVarLong()
				val dimension = buf.readUtf()
				val cx = buf.readDouble()
				val cy = buf.readDouble()
				val cz = buf.readDouble()
				val hasGround = buf.readBoolean()
				val groundY = buf.readDouble()
				val power = buf.readFloat()
				val yieldTnt = buf.readFloat()
				val size = buf.readFloat()
				val seed = buf.readFloat()
				val isUpdate = buf.readBoolean()
				val count = buf.readVarInt().coerceIn(0, 8)
				val crumbs = List(count) { buf.readUtf() }
				BlastSpawnPayload(blastId, dimension, cx, cy, cz, hasGround, groundY, power, yieldTnt, size, seed, isUpdate, crumbs)
			},
		)
	}
}

data class BlastTrailsPayload(
	val blastId: Long,
	val dimension: String,
	val trails: List<TrailPoint>,
) : CustomPacketPayload {
	override fun type(): CustomPacketPayload.Type<BlastTrailsPayload> = TYPE

	companion object {
		val TYPE: CustomPacketPayload.Type<BlastTrailsPayload> =
			CustomPacketPayload.Type(Identifier.fromNamespaceAndPath(RealisticTnt.MOD_ID, "blast_trails"))

		val CODEC: StreamCodec<RegistryFriendlyByteBuf, BlastTrailsPayload> = StreamCodec.of(
			{ buf, payload ->
				buf.writeVarLong(payload.blastId)
				buf.writeUtf(payload.dimension)
				val count = payload.trails.size.coerceAtMost(64)
				buf.writeVarInt(count)
				for (i in 0 until count) {
					val t = payload.trails[i]
					buf.writeDouble(t.x)
					buf.writeDouble(t.y)
					buf.writeDouble(t.z)
					buf.writeFloat(t.vx.toFloat())
					buf.writeFloat(t.vy.toFloat())
					buf.writeFloat(t.vz.toFloat())
				}
			},
			{ buf ->
				val blastId = buf.readVarLong()
				val dimension = buf.readUtf()
				val count = buf.readVarInt().coerceIn(0, 64)
				val trails = List(count) {
					TrailPoint(
						buf.readDouble(),
						buf.readDouble(),
						buf.readDouble(),
						buf.readFloat().toDouble(),
						buf.readFloat().toDouble(),
						buf.readFloat().toDouble(),
					)
				}
				BlastTrailsPayload(blastId, dimension, trails)
			},
		)
	}
}

data class BlastPuffPayload(
	val dimension: String,
	val kindOrdinal: Byte,
	val x: Double,
	val y: Double,
	val z: Double,
	val sx: Float,
	val sy: Float,
	val sz: Float,
	val speed: Float,
	val count: Int,
	val blockId: String,
) : CustomPacketPayload {
	override fun type(): CustomPacketPayload.Type<BlastPuffPayload> = TYPE

	companion object {
		val TYPE: CustomPacketPayload.Type<BlastPuffPayload> =
			CustomPacketPayload.Type(Identifier.fromNamespaceAndPath(RealisticTnt.MOD_ID, "blast_puff"))

		val CODEC: StreamCodec<RegistryFriendlyByteBuf, BlastPuffPayload> = StreamCodec.of(
			{ buf, payload ->
				buf.writeUtf(payload.dimension)
				buf.writeByte(payload.kindOrdinal.toInt())
				buf.writeDouble(payload.x)
				buf.writeDouble(payload.y)
				buf.writeDouble(payload.z)
				buf.writeFloat(payload.sx)
				buf.writeFloat(payload.sy)
				buf.writeFloat(payload.sz)
				buf.writeFloat(payload.speed)
				buf.writeVarInt(payload.count)
				buf.writeUtf(payload.blockId)
			},
			{ buf ->
				BlastPuffPayload(
					dimension = buf.readUtf(),
					kindOrdinal = buf.readByte(),
					x = buf.readDouble(),
					y = buf.readDouble(),
					z = buf.readDouble(),
					sx = buf.readFloat(),
					sy = buf.readFloat(),
					sz = buf.readFloat(),
					speed = buf.readFloat(),
					count = buf.readVarInt().coerceIn(0, 256),
					blockId = buf.readUtf(),
				)
			},
		)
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
			CustomPacketPayload.Type(Identifier.fromNamespaceAndPath(RealisticTnt.MOD_ID, "tsunami_spawn"))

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

object ModNetworking {
	fun init() {
		PayloadTypeRegistry.clientboundPlay().register(BlastSpawnPayload.TYPE, BlastSpawnPayload.CODEC)
		PayloadTypeRegistry.clientboundPlay().register(BlastTrailsPayload.TYPE, BlastTrailsPayload.CODEC)
		PayloadTypeRegistry.clientboundPlay().register(BlastPuffPayload.TYPE, BlastPuffPayload.CODEC)
		PayloadTypeRegistry.clientboundPlay().register(TsunamiSpawnPayload.TYPE, TsunamiSpawnPayload.CODEC)
	}

	fun sendToNearby(level: ServerLevel, x: Double, y: Double, z: Double, maxDist: Double, payload: CustomPacketPayload) {
		val maxDistSq = maxDist * maxDist
		for (player in level.players()) {
			val dx = player.x - x
			val dy = player.y - y
			val dz = player.z - z
			if (dx * dx + dy * dy + dz * dz <= maxDistSq) {
				ServerPlayNetworking.send(player, payload)
			}
		}
	}
}
