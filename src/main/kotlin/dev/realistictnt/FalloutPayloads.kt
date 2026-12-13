package dev.realistictnt

import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking
import net.minecraft.network.RegistryFriendlyByteBuf
import net.minecraft.network.codec.StreamCodec
import net.minecraft.network.protocol.common.custom.CustomPacketPayload
import net.minecraft.resources.ResourceLocation

/**
 * What the client needs about radiation where its player stands, sent every half second.
 * [rate] is the shielded dose rate (R/h) at the player, [outdoorRate] the same without shelter,
 * [dose] the accumulated whole-body dose (Sv), [rain]/[ash] black rain and dry fallout overhead (0..1).
 */
data class FalloutStatusPayload(
	val rate: Float,
	val outdoorRate: Float,
	val dose: Float,
	val rain: Float,
	val ash: Float,
	val windHeading: Float,
	val windSpeed: Float,
	/** Compass index (0 = N .. 7 = NW) toward cleaner ground, -1 when flat or no Geiger held. */
	val cleanDir: Int = -1,
	/** Compass index toward hotter ground, -1 when flat. */
	val hotDir: Int = -1,
	/** Ticks left on potassium iodide, 0 when none. */
	val iodineTicks: Int = 0,
	/** Ticks left on Prussian blue, 0 when none. */
	val prussianTicks: Int = 0,
) : CustomPacketPayload {
	override fun type(): CustomPacketPayload.Type<FalloutStatusPayload> = TYPE

	companion object {
		val TYPE: CustomPacketPayload.Type<FalloutStatusPayload> =
			CustomPacketPayload.Type(ResourceLocation.fromNamespaceAndPath("realistic_tnt", "fallout_status"))

		val CODEC: StreamCodec<RegistryFriendlyByteBuf, FalloutStatusPayload> = StreamCodec.of(
			{ buf, p ->
				buf.writeFloat(p.rate)
				buf.writeFloat(p.outdoorRate)
				buf.writeFloat(p.dose)
				buf.writeFloat(p.rain)
				buf.writeFloat(p.ash)
				buf.writeFloat(p.windHeading)
				buf.writeFloat(p.windSpeed)
				buf.writeByte(p.cleanDir)
				buf.writeByte(p.hotDir)
				buf.writeVarInt(p.iodineTicks.coerceAtLeast(0))
				buf.writeVarInt(p.prussianTicks.coerceAtLeast(0))
			},
			{ buf ->
				FalloutStatusPayload(
					buf.readFloat(), buf.readFloat(), buf.readFloat(), buf.readFloat(),
					buf.readFloat(), buf.readFloat(), buf.readFloat(),
					buf.readByte().toInt().coerceIn(-1, 7), buf.readByte().toInt().coerceIn(-1, 7),
					buf.readVarInt(), buf.readVarInt(),
				)
			},
		)
	}
}

/** Notebook asks for the fallout map around ([x], [z]). */
data class FalloutMapRequestPayload(
	val dimension: String,
	val x: Double,
	val z: Double,
	val radius: Double,
) : CustomPacketPayload {
	override fun type(): CustomPacketPayload.Type<FalloutMapRequestPayload> = TYPE

	companion object {
		val TYPE: CustomPacketPayload.Type<FalloutMapRequestPayload> =
			CustomPacketPayload.Type(ResourceLocation.fromNamespaceAndPath("realistic_tnt", "fallout_map_request"))

		val CODEC: StreamCodec<RegistryFriendlyByteBuf, FalloutMapRequestPayload> = StreamCodec.of(
			{ buf, p ->
				buf.writeUtf(p.dimension)
				buf.writeDouble(p.x)
				buf.writeDouble(p.z)
				buf.writeDouble(p.radius)
			},
			{ buf -> FalloutMapRequestPayload(buf.readUtf(), buf.readDouble(), buf.readDouble(), buf.readDouble()) },
		)
	}
}

/**
 * Fallout map for the notebook: hot chunks ([keys], packed like [dev.realistictnt.core.FalloutMath.chunkKey])
 * with their current dose rate in R/h, the puffs in the air as (x, z, sigma) triples, and the wind.
 */
class FalloutMapPayload(
	val dimension: String,
	val keys: LongArray,
	val rates: FloatArray,
	val puffs: FloatArray,
	val windHeading: Float,
	val windSpeed: Float,
) : CustomPacketPayload {
	override fun type(): CustomPacketPayload.Type<FalloutMapPayload> = TYPE

	companion object {
		const val MAX_CHUNKS = 8192
		const val MAX_PUFF_FLOATS = 3 * 128

		val TYPE: CustomPacketPayload.Type<FalloutMapPayload> =
			CustomPacketPayload.Type(ResourceLocation.fromNamespaceAndPath("realistic_tnt", "fallout_map"))

		val CODEC: StreamCodec<RegistryFriendlyByteBuf, FalloutMapPayload> = StreamCodec.of(
			{ buf, p ->
				buf.writeUtf(p.dimension)
				val n = minOf(p.keys.size, p.rates.size, MAX_CHUNKS)
				buf.writeVarInt(n)
				for (i in 0 until n) {
					buf.writeLong(p.keys[i])
					buf.writeFloat(p.rates[i])
				}
				val m = minOf(p.puffs.size, MAX_PUFF_FLOATS) / 3 * 3
				buf.writeVarInt(m)
				for (i in 0 until m) buf.writeFloat(p.puffs[i])
				buf.writeFloat(p.windHeading)
				buf.writeFloat(p.windSpeed)
			},
			{ buf ->
				val dim = buf.readUtf()
				val n = buf.readVarInt().coerceIn(0, MAX_CHUNKS)
				val keys = LongArray(n)
				val rates = FloatArray(n)
				for (i in 0 until n) {
					keys[i] = buf.readLong()
					rates[i] = buf.readFloat()
				}
				val m = buf.readVarInt().coerceIn(0, MAX_PUFF_FLOATS)
				val puffs = FloatArray(m) { buf.readFloat() }
				FalloutMapPayload(dim, keys, rates, puffs, buf.readFloat(), buf.readFloat())
			},
		)
	}
}

object FalloutNetworking {
	private val mapGate = dev.realistictnt.core.RateGate<java.util.UUID>(5)

	fun init() {
		PayloadTypeRegistry.playS2C().register(NuclearWinterPayload.TYPE, NuclearWinterPayload.CODEC)
		PayloadTypeRegistry.playS2C().register(FalloutStatusPayload.TYPE, FalloutStatusPayload.CODEC)
		PayloadTypeRegistry.playS2C().register(FalloutMapPayload.TYPE, FalloutMapPayload.CODEC)
		PayloadTypeRegistry.playC2S().register(FalloutMapRequestPayload.TYPE, FalloutMapRequestPayload.CODEC)

		ServerPlayNetworking.registerGlobalReceiver(FalloutMapRequestPayload.TYPE) { payload, context ->
			context.server().execute {
				val player = context.player()
				if (payload.dimension != WorldOps.dimensionId(player.level())) return@execute
				if (!payload.x.isFinite() || !payload.z.isFinite() || !payload.radius.isFinite()) return@execute
				// Each answer scans thousands of chunks of fallout: at most 4 per second per player.
				if (!mapGate.tryPass(player.uuid, context.server().tickCount.toLong())) return@execute
				FalloutEngine.sendMap(player, payload.x, payload.z, payload.radius)
			}
		}
	}
}

data class NuclearWinterPayload(val dimension: String, val intensity: Float) : CustomPacketPayload {
	override fun type() = TYPE
	companion object {
		val TYPE = CustomPacketPayload.Type<NuclearWinterPayload>(ResourceLocation.fromNamespaceAndPath("realistic_tnt", "nuclear_winter"))
		val CODEC: StreamCodec<RegistryFriendlyByteBuf, NuclearWinterPayload> = StreamCodec.of(
			{ buf, p ->
				buf.writeUtf(p.dimension)
				buf.writeFloat(p.intensity)
			},
			{ buf -> NuclearWinterPayload(buf.readUtf(), buf.readFloat()) },
		)
	}
}
