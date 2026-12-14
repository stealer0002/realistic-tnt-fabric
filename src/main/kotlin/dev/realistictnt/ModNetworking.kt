package dev.realistictnt

import dev.realistictnt.core.CineEndReason
import dev.realistictnt.core.CinePlan
import dev.realistictnt.core.OrdnanceRegistry
import dev.realistictnt.core.SceneSample
import dev.realistictnt.core.V3
import dev.realistictnt.core.TacticalRemoteState
import dev.realistictnt.core.StrikeTargeting
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking
import net.minecraft.core.BlockPos
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.network.RegistryFriendlyByteBuf
import net.minecraft.network.chat.Component
import net.minecraft.network.codec.StreamCodec
import net.minecraft.network.protocol.common.custom.CustomPacketPayload
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.world.InteractionHand
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack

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
	/** Server age of the blast in ticks when this packet was sent (an update can be the first packet). */
	val ageTicks: Int = 0,
	val thermobaric: Boolean = false,
) : CustomPacketPayload {
	override fun type(): CustomPacketPayload.Type<BlastSpawnPayload> = TYPE

	companion object {
		val TYPE: CustomPacketPayload.Type<BlastSpawnPayload> =
			CustomPacketPayload.Type(ResourceLocation.fromNamespaceAndPath(RealisticTnt.MOD_ID, "blast_spawn"))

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
				buf.writeVarInt(payload.ageTicks.coerceAtLeast(0))
				val count = payload.crumbBlockIds.size.coerceAtMost(8)
				buf.writeVarInt(count)
				for (i in 0 until count) {
					buf.writeUtf(payload.crumbBlockIds[i])
				}
				buf.writeBoolean(payload.thermobaric)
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
				val ageTicks = buf.readVarInt().coerceIn(0, 20 * 60 * 10)
				val count = buf.readVarInt().coerceIn(0, 8)
				val crumbs = List(count) { buf.readUtf() }
				val thermobaric = buf.readBoolean()
				BlastSpawnPayload(
					blastId, dimension, cx, cy, cz, hasGround, groundY, power, yieldTnt, size, seed,
					isUpdate, crumbs, ageTicks, thermobaric,
				)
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
			CustomPacketPayload.Type(ResourceLocation.fromNamespaceAndPath(RealisticTnt.MOD_ID, "blast_trails"))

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
			CustomPacketPayload.Type(ResourceLocation.fromNamespaceAndPath(RealisticTnt.MOD_ID, "blast_puff"))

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
			CustomPacketPayload.Type(ResourceLocation.fromNamespaceAndPath(RealisticTnt.MOD_ID, "tsunami_spawn"))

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

/** One live blast in a [BlastSyncPayload]: server age and how far the destruction really got. */
data class BlastSyncEntry(
	val blastId: Long,
	val ticks: Int,
	val destructionFront: Float,
)

/**
 * Claude M17: sent every tick while blasts are live, so the client clocks its shock ring, fireball and
 * camera shake on server ticks (never on its own wall clock) and holds the ring at the real
 * destruction front when the per-tick ring budgets fall behind.
 */
data class BlastSyncPayload(
	val dimension: String,
	val entries: List<BlastSyncEntry>,
) : CustomPacketPayload {
	override fun type(): CustomPacketPayload.Type<BlastSyncPayload> = TYPE

	companion object {
		const val MAX_ENTRIES: Int = 32

		val TYPE: CustomPacketPayload.Type<BlastSyncPayload> =
			CustomPacketPayload.Type(ResourceLocation.fromNamespaceAndPath(RealisticTnt.MOD_ID, "blast_sync"))

		val CODEC: StreamCodec<RegistryFriendlyByteBuf, BlastSyncPayload> = StreamCodec.of(
			{ buf, payload ->
				buf.writeUtf(payload.dimension)
				val count = payload.entries.size.coerceAtMost(MAX_ENTRIES)
				buf.writeVarInt(count)
				for (i in 0 until count) {
					val e = payload.entries[i]
					buf.writeVarLong(e.blastId)
					buf.writeVarInt(e.ticks.coerceAtLeast(0))
					buf.writeFloat(e.destructionFront)
				}
			},
			{ buf ->
				val dimension = buf.readUtf()
				val count = buf.readVarInt().coerceIn(0, MAX_ENTRIES)
				val entries = List(count) {
					BlastSyncEntry(buf.readVarLong(), buf.readVarInt(), buf.readFloat())
				}
				BlastSyncPayload(dimension, entries)
			},
		)
	}
}

/**
 * Claude M17: live state of a tsunami, sent every tick. The shader wave is drawn at the crest radius the
 * server's water has actually reached and with the sector energies the water still has, so the
 * pretty wall and the real blocks are the same wave. [finished] retires the client wave.
 */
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
			CustomPacketPayload.Type(ResourceLocation.fromNamespaceAndPath(RealisticTnt.MOD_ID, "tsunami_sync"))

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

/** Server to client: the notebook strike on block (x, z) is in the air, so the map may mark it. */
data class StrikeLaunchedPayload(val x: Int, val z: Int) : CustomPacketPayload {
	override fun type() = TYPE
	companion object {
		val TYPE = CustomPacketPayload.Type<StrikeLaunchedPayload>(ResourceLocation.fromNamespaceAndPath(RealisticTnt.MOD_ID, "strike_launched"))
		val CODEC: StreamCodec<RegistryFriendlyByteBuf, StrikeLaunchedPayload> = StreamCodec.of(
			{ buf, p -> buf.writeVarInt(p.x); buf.writeVarInt(p.z) }, { buf -> StrikeLaunchedPayload(buf.readVarInt(), buf.readVarInt()) })
	}
}

/** One message to the player actually pushed, after cover attenuation. */
data class ShockImpactPayload(val strength: Float) : CustomPacketPayload {
	override fun type() = TYPE
	companion object {
		val TYPE = CustomPacketPayload.Type<ShockImpactPayload>(ResourceLocation.fromNamespaceAndPath(RealisticTnt.MOD_ID, "shock_impact"))
		val CODEC: StreamCodec<RegistryFriendlyByteBuf, ShockImpactPayload> = StreamCodec.of(
			{ buf, hit -> buf.writeFloat(hit.strength) }, { buf -> ShockImpactPayload(buf.readFloat()) })
	}
}

/** Claude M32: how dark the nuclear winter of [dimension] is, 0 (clear) to 1. */
data class NuclearWinterPayload(val dimension: String, val intensity: Float) : CustomPacketPayload {
	override fun type() = TYPE
	companion object {
		val TYPE = CustomPacketPayload.Type<NuclearWinterPayload>(ResourceLocation.fromNamespaceAndPath(RealisticTnt.MOD_ID, "nuclear_winter"))
		val CODEC: StreamCodec<RegistryFriendlyByteBuf, NuclearWinterPayload> = StreamCodec.of(
			{ buf, p ->
				buf.writeUtf(p.dimension)
				buf.writeFloat(p.intensity)
			},
			{ buf -> NuclearWinterPayload(buf.readUtf(), buf.readFloat()) },
		)
	}
}

data class OpenAssemblyScreenPayload(val pos: BlockPos) : CustomPacketPayload {
	override fun type(): CustomPacketPayload.Type<OpenAssemblyScreenPayload> = TYPE

	companion object {
		val TYPE: CustomPacketPayload.Type<OpenAssemblyScreenPayload> =
			CustomPacketPayload.Type(ResourceLocation.fromNamespaceAndPath(RealisticTnt.MOD_ID, "open_assembly_screen"))

		val CODEC: StreamCodec<RegistryFriendlyByteBuf, OpenAssemblyScreenPayload> = StreamCodec.of(
			{ buf, payload -> buf.writeBlockPos(payload.pos) },
			{ buf -> OpenAssemblyScreenPayload(buf.readBlockPos()) },
		)
	}
}

data class OpenTacticalRemotePayload(val offHand: Boolean) : CustomPacketPayload {
	override fun type(): CustomPacketPayload.Type<OpenTacticalRemotePayload> = TYPE

	companion object {
		val TYPE: CustomPacketPayload.Type<OpenTacticalRemotePayload> =
			CustomPacketPayload.Type(ResourceLocation.fromNamespaceAndPath(RealisticTnt.MOD_ID, "open_tactical_remote"))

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
			CustomPacketPayload.Type(ResourceLocation.fromNamespaceAndPath(RealisticTnt.MOD_ID, "save_tactical_remote"))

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

/** LAUNCH from the notebook map: strike the block column (x, z) of [dimension]. Validated on the server. */
data class FireTacticalStrikePayload(
	val offHand: Boolean,
	val dimension: String,
	val x: Double,
	val z: Double,
) : CustomPacketPayload {
	override fun type(): CustomPacketPayload.Type<FireTacticalStrikePayload> = TYPE

	companion object {
		val TYPE: CustomPacketPayload.Type<FireTacticalStrikePayload> =
			CustomPacketPayload.Type(ResourceLocation.fromNamespaceAndPath(RealisticTnt.MOD_ID, "fire_tactical_strike"))

		val CODEC: StreamCodec<RegistryFriendlyByteBuf, FireTacticalStrikePayload> = StreamCodec.of(
			{ buf, payload ->
				buf.writeBoolean(payload.offHand)
				buf.writeUtf(payload.dimension, 128)
				buf.writeDouble(payload.x)
				buf.writeDouble(payload.z)
			},
			{ buf -> FireTacticalStrikePayload(buf.readBoolean(), buf.readUtf(128), buf.readDouble(), buf.readDouble()) },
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
			CustomPacketPayload.Type(ResourceLocation.fromNamespaceAndPath(RealisticTnt.MOD_ID, "assemble_ordnance"))

		val CODEC: StreamCodec<RegistryFriendlyByteBuf, AssembleOrdnancePayload> = StreamCodec.of(
			{ buf, payload ->
				buf.writeBlockPos(payload.tablePos)
				buf.writeUtf(payload.recipeId, 64)
			},
			{ buf -> AssembleOrdnancePayload(buf.readBlockPos(), buf.readUtf(64)) },
		)
	}
}

private fun writeV3(buf: RegistryFriendlyByteBuf, v: V3) {
	buf.writeDouble(v.x)
	buf.writeDouble(v.y)
	buf.writeDouble(v.z)
}

private fun readV3(buf: RegistryFriendlyByteBuf): V3 {
	val v = V3(buf.readDouble(), buf.readDouble(), buf.readDouble())
	// A NaN or huge value from the wire must not reach the camera.
	return if (v.x.isFinite() && v.y.isFinite() && v.z.isFinite()) v else V3(0.0, 0.0, 0.0)
}

private fun writeOptV3(buf: RegistryFriendlyByteBuf, v: V3?) {
	buf.writeBoolean(v != null)
	if (v != null) writeV3(buf, v)
}

private fun readOptV3(buf: RegistryFriendlyByteBuf): V3? = if (buf.readBoolean()) readV3(buf) else null

private fun readFiniteIn(buf: RegistryFriendlyByteBuf, min: Double, max: Double, fallback: Double): Double {
	val v = buf.readDouble()
	return if (v.isFinite()) v.coerceIn(min, max) else fallback
}

/** Server to client: a cinematic camera starts for this strike. The plan is the server's own. */
data class CinematicStartPayload(val plan: CinePlan) : CustomPacketPayload {
	override fun type(): CustomPacketPayload.Type<CinematicStartPayload> = TYPE

	companion object {
		val TYPE: CustomPacketPayload.Type<CinematicStartPayload> =
			CustomPacketPayload.Type(ResourceLocation.fromNamespaceAndPath(RealisticTnt.MOD_ID, "cinematic_start"))

		val CODEC: StreamCodec<RegistryFriendlyByteBuf, CinematicStartPayload> = StreamCodec.of(
			{ buf, p ->
				val plan = p.plan
				buf.writeUtf(plan.id, 32)
				writeV3(buf, plan.target)
				writeV3(buf, plan.base)
				buf.writeDouble(plan.fwdX)
				buf.writeDouble(plan.fwdZ)
				buf.writeDouble(plan.size)
				buf.writeDouble(plan.effectHeight)
				buf.writeVarInt(plan.formation)
				buf.writeDouble(plan.viewSpan)
			},
			{ buf ->
				CinematicStartPayload(
					CinePlan(
						id = buf.readUtf(32),
						target = readV3(buf),
						base = readV3(buf),
						fwdX = readFiniteIn(buf, -1.0, 1.0, 1.0),
						fwdZ = readFiniteIn(buf, -1.0, 1.0, 0.0),
						size = readFiniteIn(buf, 1.0, 4000.0, 1.0),
						effectHeight = readFiniteIn(buf, 0.0, 2000.0, 0.0),
						formation = buf.readVarInt().coerceIn(1, 90),
						viewSpan = readFiniteIn(buf, 64.0, 2000.0, 64.0),
					)
				)
			},
		)
	}
}

/** Server to client, every tick of a cinematic: where the aircraft, the payload and the blast are. */
data class CinematicSyncPayload(val sample: SceneSample) : CustomPacketPayload {
	override fun type(): CustomPacketPayload.Type<CinematicSyncPayload> = TYPE

	companion object {
		val TYPE: CustomPacketPayload.Type<CinematicSyncPayload> =
			CustomPacketPayload.Type(ResourceLocation.fromNamespaceAndPath(RealisticTnt.MOD_ID, "cinematic_sync"))

		val CODEC: StreamCodec<RegistryFriendlyByteBuf, CinematicSyncPayload> = StreamCodec.of(
			{ buf, p ->
				val s = p.sample
				writeOptV3(buf, s.lead)
				writeOptV3(buf, s.payload)
				writeOptV3(buf, s.effect)
				buf.writeBoolean(s.released)
				buf.writeBoolean(s.detonated)
				buf.writeVarInt(s.effectAge.coerceAtLeast(0))
				buf.writeVarInt(s.pending.coerceAtLeast(0))
				buf.writeInt(s.leadId)
				buf.writeInt(s.payloadId)
				buf.writeLong(s.blastId)
				writeOptV3(buf, s.formationCenter)
			},
			{ buf ->
				CinematicSyncPayload(
					SceneSample(
						lead = readOptV3(buf),
						payload = readOptV3(buf),
						effect = readOptV3(buf),
						released = buf.readBoolean(),
						detonated = buf.readBoolean(),
						effectAge = buf.readVarInt().coerceIn(0, 20 * 60 * 10),
						pending = buf.readVarInt().coerceIn(0, 128),
						leadId = buf.readInt(),
						payloadId = buf.readInt(),
						blastId = buf.readLong(),
						formationCenter = readOptV3(buf),
					)
				)
			},
		)
	}
}

/** Server to client: the cinematic is over (finished, hurt, died, changed dimension); give the camera back. */
class CinematicStopPayload : CustomPacketPayload {
	override fun type(): CustomPacketPayload.Type<CinematicStopPayload> = TYPE

	companion object {
		val TYPE: CustomPacketPayload.Type<CinematicStopPayload> =
			CustomPacketPayload.Type(ResourceLocation.fromNamespaceAndPath(RealisticTnt.MOD_ID, "cinematic_stop"))

		val CODEC: StreamCodec<RegistryFriendlyByteBuf, CinematicStopPayload> = StreamCodec.of(
			{ _, _ -> },
			{ _ -> CinematicStopPayload() },
		)
	}
}

/** The notebook target was picked or reopened: start loading its chunks now. Validated like a launch. */
data class PreloadTacticalTargetPayload(val dimension: String, val x: Double, val z: Double) : CustomPacketPayload {
	override fun type(): CustomPacketPayload.Type<PreloadTacticalTargetPayload> = TYPE

	companion object {
		val TYPE: CustomPacketPayload.Type<PreloadTacticalTargetPayload> =
			CustomPacketPayload.Type(ResourceLocation.fromNamespaceAndPath(RealisticTnt.MOD_ID, "preload_tactical_target"))

		val CODEC: StreamCodec<RegistryFriendlyByteBuf, PreloadTacticalTargetPayload> = StreamCodec.of(
			{ buf, p ->
				buf.writeUtf(p.dimension, 128)
				buf.writeDouble(p.x)
				buf.writeDouble(p.z)
			},
			{ buf -> PreloadTacticalTargetPayload(buf.readUtf(128), buf.readDouble(), buf.readDouble()) },
		)
	}
}

/** Client to server: the player pressed a key to leave the cinematic. Carries nothing the server trusts. */
class CinematicEndPayload : CustomPacketPayload {
	override fun type(): CustomPacketPayload.Type<CinematicEndPayload> = TYPE

	companion object {
		val TYPE: CustomPacketPayload.Type<CinematicEndPayload> =
			CustomPacketPayload.Type(ResourceLocation.fromNamespaceAndPath(RealisticTnt.MOD_ID, "cinematic_end"))

		val CODEC: StreamCodec<RegistryFriendlyByteBuf, CinematicEndPayload> = StreamCodec.of(
			{ _, _ -> },
			{ _ -> CinematicEndPayload() },
		)
	}
}

object ModNetworking {
	fun init() {
		PayloadTypeRegistry.playS2C().register(ShockImpactPayload.TYPE, ShockImpactPayload.CODEC)
		PayloadTypeRegistry.playS2C().register(StrikeLaunchedPayload.TYPE, StrikeLaunchedPayload.CODEC)
		PayloadTypeRegistry.playS2C().register(BlastSpawnPayload.TYPE, BlastSpawnPayload.CODEC)
		PayloadTypeRegistry.playS2C().register(BlastTrailsPayload.TYPE, BlastTrailsPayload.CODEC)
		PayloadTypeRegistry.playS2C().register(BlastPuffPayload.TYPE, BlastPuffPayload.CODEC)
		PayloadTypeRegistry.playS2C().register(TsunamiSpawnPayload.TYPE, TsunamiSpawnPayload.CODEC)
		PayloadTypeRegistry.playS2C().register(BlastSyncPayload.TYPE, BlastSyncPayload.CODEC)
		PayloadTypeRegistry.playS2C().register(TsunamiSyncPayload.TYPE, TsunamiSyncPayload.CODEC)
		PayloadTypeRegistry.playS2C().register(OpenAssemblyScreenPayload.TYPE, OpenAssemblyScreenPayload.CODEC)
		PayloadTypeRegistry.playS2C().register(OpenTacticalRemotePayload.TYPE, OpenTacticalRemotePayload.CODEC)
		PayloadTypeRegistry.playS2C().register(CinematicStartPayload.TYPE, CinematicStartPayload.CODEC)
		PayloadTypeRegistry.playS2C().register(CinematicSyncPayload.TYPE, CinematicSyncPayload.CODEC)
		PayloadTypeRegistry.playS2C().register(CinematicStopPayload.TYPE, CinematicStopPayload.CODEC)
		PayloadTypeRegistry.playS2C().register(NuclearWinterPayload.TYPE, NuclearWinterPayload.CODEC)
		PayloadTypeRegistry.playC2S().register(CinematicEndPayload.TYPE, CinematicEndPayload.CODEC)

		PayloadTypeRegistry.playC2S().register(SaveTacticalRemotePayload.TYPE, SaveTacticalRemotePayload.CODEC)
		PayloadTypeRegistry.playC2S().register(FireTacticalStrikePayload.TYPE, FireTacticalStrikePayload.CODEC)
		PayloadTypeRegistry.playC2S().register(PreloadTacticalTargetPayload.TYPE, PreloadTacticalTargetPayload.CODEC)
		PayloadTypeRegistry.playC2S().register(AssembleOrdnancePayload.TYPE, AssembleOrdnancePayload.CODEC)

		ServerPlayNetworking.registerGlobalReceiver(SaveTacticalRemotePayload.TYPE) { payload, context ->
			context.server().execute {
				val player = context.player()
				val stack = resolveRemoteStack(player, payload.offHand) ?: return@execute
				TacticalRemoteItem.writeState(stack, payload.state.sanitized())
				player.inventory.setChanged()
				player.inventoryMenu.broadcastChanges()
			}
		}

		ServerPlayNetworking.registerGlobalReceiver(FireTacticalStrikePayload.TYPE) { payload, context ->
			context.server().execute {
				val player = context.player()
				if (!player.isAlive || player.isSpectator) return@execute
				// Per player: the target travels with the request and is checked against this player's level.
				if (payload.dimension != WorldOps.dimensionId(player.serverLevel())) return@execute
				if (!StrikeTargeting.coordsValid(payload.x, payload.z)) return@execute
				val stack = resolveRemoteStack(player, payload.offHand) ?: return@execute
				TacticalRemoteItem.fireStrike(player, stack, payload.x, payload.z)
			}
		}

		ServerPlayNetworking.registerGlobalReceiver(PreloadTacticalTargetPayload.TYPE) { payload, context ->
			context.server().execute {
				val player = context.player()
				if (!player.isAlive || player.isSpectator) return@execute
				val level = player.serverLevel()
				if (payload.dimension != WorldOps.dimensionId(level)) return@execute
				if (!StrikeTargeting.coordsValid(payload.x, payload.z) || !level.worldBorder.isWithinBounds(payload.x, payload.z)) return@execute
				resolveRemoteStack(player, false) ?: return@execute
				if (!StrikeRules.mayTarget(player)) return@execute
				TargetPreload.request(player, level, payload.x, payload.z)
			}
		}

		ServerPlayNetworking.registerGlobalReceiver(CinematicEndPayload.TYPE) { _, context ->
			context.server().execute { CinematicSessions.end(context.player(), CineEndReason.PLAYER_KEY) }
		}

		ServerPlayNetworking.registerGlobalReceiver(AssembleOrdnancePayload.TYPE) { payload, context ->
			context.server().execute {
				handleAssembleOrdnance(context.player(), payload)
			}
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

	private fun handleAssembleOrdnance(player: ServerPlayer, payload: AssembleOrdnancePayload) {
		val level = player.serverLevel()
		val pos = payload.tablePos
		if (!player.isAlive || player.isSpectator) return
		if (!level.isInWorldBounds(pos) || !level.worldBorder.isWithinBounds(pos)) return
		if (player.distanceToSqr(pos.x + 0.5, pos.y + 0.5, pos.z + 0.5) > 64.0) return
		val chunk = level.chunkSource.getChunkNow(pos.x shr 4, pos.z shr 4) ?: return
		if (!chunk.getBlockState(pos).`is`(ModContent.BOMB_ASSEMBLY_TABLE)) return

		val recipe = OrdnanceRegistry.recipeById(payload.recipeId) ?: return
		val outputItem = resolveRegisteredItem(recipe.outputItemId) ?: return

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
					player.displayClientMessage(
						Component.literal("Missing ingredients for assembly")
							.withStyle { it.withColor(0xFF5555) },
						true,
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
		// placeItemBackInInventory empties/moves the stack, so read the name first (it used to say "Assembled Air").
		val craftedName = crafted.hoverName.string
		// Inventory handles overflow as a player drop independently of the doTileDrops game rule.
		inv.placeItemBackInInventory(crafted, false)
		inv.setChanged()
		player.inventoryMenu.broadcastChanges()
		level.playSound(null, pos, SoundEvents.ANVIL_USE, SoundSource.BLOCKS, 0.8f, 1.1f)
		player.displayClientMessage(
			Component.literal("Assembled $craftedName")
				.withStyle { it.withColor(0x55FF55) },
			true,
		)
	}

	private fun resolveRegisteredItem(itemId: String): Item? {
		val id = ResourceLocation.tryParse(itemId) ?: return null
		if (!BuiltInRegistries.ITEM.containsKey(id)) return null
		return BuiltInRegistries.ITEM.get(id)
	}

	fun sendToNearby(level: ServerLevel, x: Double, y: Double, z: Double, maxDist: Double, payload: CustomPacketPayload) {
		val maxDistSq = maxDist * maxDist
		for (player in level.players()) {
			// A player in a cinematic watches from the anchor, not from the body.
			val view = CinematicSessions.viewPos(player)
			val dx = view.x - x
			val dy = view.y - y
			val dz = view.z - z
			if (dx * dx + dy * dy + dz * dz <= maxDistSq && ServerPlayNetworking.canSend(player, payload.type())) {
				ServerPlayNetworking.send(player, payload)
			}
		}
	}
}
