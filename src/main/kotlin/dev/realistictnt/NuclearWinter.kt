package dev.realistictnt

import com.mojang.serialization.Codec
import com.mojang.serialization.codecs.RecordCodecBuilder
import dev.realistictnt.core.BlastConfig
import dev.realistictnt.core.NuclearWinterMath
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking
import net.minecraft.core.BlockPos
import net.minecraft.resources.Identifier
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.tags.FluidTags
import net.minecraft.util.datafix.DataFixTypes
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.SnowLayerBlock
import net.minecraft.world.level.levelgen.Heightmap
import net.minecraft.world.level.saveddata.SavedData
import net.minecraft.world.level.saveddata.SavedDataType
import kotlin.math.abs

/** Claude M32: the nuclear winter of one level, saved with the world. */
class NuclearWinterData(
	var intensity: Float = 0.0f,
	var pending: Float = 0.0f,
) : SavedData() {
	companion object {
		val CODEC: Codec<NuclearWinterData> = RecordCodecBuilder.create { instance ->
			instance.group(
				Codec.FLOAT.optionalFieldOf("intensity", 0.0f).forGetter { it.intensity },
				Codec.FLOAT.optionalFieldOf("pending", 0.0f).forGetter { it.pending },
			).apply(instance) { intensity, pending -> NuclearWinterData(intensity, pending) }
		}

		val TYPE: SavedDataType<NuclearWinterData> = SavedDataType(
			Identifier.fromNamespaceAndPath(RealisticTnt.MOD_ID, "nuclear_winter"),
			::NuclearWinterData,
			CODEC,
			DataFixTypes.LEVEL,
		)

		fun get(level: ServerLevel): NuclearWinterData =
			level.dataStorage.computeIfAbsent(TYPE)
	}
}

/**
 * Claude M32: huge blasts loft soot that darkens the overworld sky for days. While the winter lasts, ash
 * falls, snow piles up and still water freezes around players, and players out under the open sky slowly
 * freeze (leather armour keeps them warm, as with powder snow).
 */
object NuclearWinter {
	private const val STEP_TICKS: Int = 10
	private const val SYNC_TICKS: Int = 100

	private val lastSent = HashMap<String, Float>()

	private fun applies(level: ServerLevel): Boolean = level === level.server.overworld()

	/** Dose already counted per blast id, so TNT folding into a live blast only adds what it grew by. */
	private val counted = LinkedHashMap<Long, Float>()

	fun onBlast(level: ServerLevel, blastId: Long, yieldTnt: Float) {
		if (!applies(level)) return
		val dose = NuclearWinterMath.winterDose(yieldTnt)
		val before = counted[blastId] ?: 0.0f
		if (dose <= before) return
		counted.remove(blastId)
		counted[blastId] = dose
		while (counted.size > 64) counted.remove(counted.keys.first())
		val data = NuclearWinterData.get(level)
		data.pending = NuclearWinterMath.addDose(data.intensity, data.pending, dose - before)
		data.setDirty()
	}

	fun intensity(level: ServerLevel): Float =
		if (applies(level)) NuclearWinterData.get(level).intensity else 0.0f

	fun overworldIntensity(anyLevel: ServerLevel): Float = intensity(anyLevel.server.overworld())

	fun set(anyLevel: ServerLevel, intensity: Float) {
		val level = anyLevel.server.overworld()
		val data = NuclearWinterData.get(level)
		data.intensity = intensity.coerceIn(0.0f, 1.0f)
		data.pending = 0.0f
		data.setDirty()
		sync(level, force = true)
	}

	fun onLevelTick(level: ServerLevel) {
		if (!applies(level)) return
		val now = level.gameTime
		if (now % STEP_TICKS != 0L) return
		val tuning = BlastConfig.get()
		val data = NuclearWinterData.get(level)
		if (data.intensity <= 0.0f && data.pending <= 0.0f) {
			if (now % SYNC_TICKS == 0L) sync(level, force = false)
			return
		}
		val next = NuclearWinterMath.step(data.intensity, data.pending, STEP_TICKS, tuning.winterHalfLifeDays)
		if (next[0] != data.intensity || next[1] != data.pending) {
			data.intensity = next[0]
			data.pending = next[1]
			data.setDirty()
		}
		val intensity = data.intensity
		if (tuning.nuclearWinter && intensity >= NuclearWinterMath.FROST_FROM) {
			for (player in level.players()) {
				if (player.isSpectator) continue
				frost(level, player, intensity)
				if (tuning.winterFreeze) chill(level, player, intensity)
			}
		}
		if (now % SYNC_TICKS == 0L) sync(level, force = false)
	}

	/** Snow and ice on a few random surface columns around [player] (scaled to one step of [STEP_TICKS]). */
	private fun frost(level: ServerLevel, player: ServerPlayer, intensity: Float) {
		val perSecond = NuclearWinterMath.frostColumns(intensity)
		val count = (perSecond * STEP_TICKS + 19) / 20
		if (count <= 0) return
		val maxLayers = NuclearWinterMath.maxSnowLayers(intensity)
		val rand = level.random
		val px = player.blockX
		val pz = player.blockZ
		for (i in 0 until count) {
			val x = px + rand.nextInt(97) - 48
			val z = pz + rand.nextInt(97) - 48
			val airY = WorldOps.surfaceHeight(level, Heightmap.Types.MOTION_BLOCKING, x, z) ?: continue
			val pos = BlockPos(x, airY, z)
			if (!level.isInWorldBounds(pos)) continue
			val below = pos.below()
			val belowState = level.getBlockState(below)
			val fluid = belowState.fluidState
			if (belowState.`is`(Blocks.WATER) && fluid.`is`(FluidTags.WATER) && fluid.isSource) {
				level.setBlock(below, Blocks.ICE.defaultBlockState(), Block.UPDATE_ALL)
				continue
			}
			val here = level.getBlockState(pos)
			if (here.`is`(Blocks.SNOW)) {
				val layers = here.getValue(SnowLayerBlock.LAYERS)
				if (layers < maxLayers) {
					level.setBlock(pos, here.setValue(SnowLayerBlock.LAYERS, layers + 1), Block.UPDATE_ALL)
				}
				continue
			}
			if (belowState.`is`(Blocks.SNOW)) {
				val layers = belowState.getValue(SnowLayerBlock.LAYERS)
				if (layers < maxLayers && layers < 8) {
					level.setBlock(below, belowState.setValue(SnowLayerBlock.LAYERS, layers + 1), Block.UPDATE_ALL)
				}
				continue
			}
			if (!here.isAir) continue
			val snow = Blocks.SNOW.defaultBlockState()
			if (snow.canSurvive(level, pos)) {
				level.setBlock(pos, snow, Block.UPDATE_ALL)
			}
		}
	}

	/** Players out under the dark sky slowly freeze, like standing in powder snow. */
	private fun chill(level: ServerLevel, player: ServerPlayer, intensity: Float) {
		if (player.isCreative || !player.canFreeze()) return
		val perTick = NuclearWinterMath.chillPerTick(intensity)
		if (perTick <= 0.0f) return
		val head = BlockPos.containing(player.x, player.eyeY, player.z)
		if (!level.canSeeSky(head)) return
		// Vanilla thaws 2 frozen ticks per tick outside powder snow; add that back plus the chill.
		val gain = ((2.0f + perTick) * STEP_TICKS).toInt()
		val cap = player.ticksRequiredToFreeze + 40
		player.ticksFrozen = minOf(cap, player.ticksFrozen + gain)
	}

	fun sync(level: ServerLevel, force: Boolean) {
		val dimension = WorldOps.dimensionId(level)
		val value = intensity(level)
		val last = lastSent[dimension]
		if (!force && last != null && abs(last - value) < 0.002f && value <= 0.0f) return
		lastSent[dimension] = value
		val payload = NuclearWinterPayload(dimension, value)
		for (player in level.players()) {
			ServerPlayNetworking.send(player, payload)
		}
	}

	fun sendTo(player: ServerPlayer) {
		val level = player.level()
		ServerPlayNetworking.send(player, NuclearWinterPayload(WorldOps.dimensionId(level), intensity(level)))
	}

	fun onServerStopping() {
		lastSent.clear()
		counted.clear()
	}
}
