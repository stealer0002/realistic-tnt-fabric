package dev.realistictnt

import com.mojang.serialization.Codec
import com.mojang.serialization.codecs.RecordCodecBuilder
import dev.realistictnt.core.BlastConfig
import dev.realistictnt.core.BlastConstants
import dev.realistictnt.core.BlastMath
import dev.realistictnt.core.BlastState
import dev.realistictnt.core.NuclearWinterMath
import dev.realistictnt.core.OrdnanceEntry
import dev.realistictnt.core.OrdnanceRegistry
import dev.realistictnt.core.OrdnanceSpec
import dev.realistictnt.core.ShockProfile
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking
import net.minecraft.core.BlockPos
import net.minecraft.core.HolderLookup
import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.NbtOps
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.tags.BlockTags
import net.minecraft.tags.FluidTags
import net.minecraft.tags.ItemTags
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.level.Level
import net.minecraft.util.datafix.DataFixTypes
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.CampfireBlock
import net.minecraft.world.level.block.SnowLayerBlock
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.levelgen.Heightmap
import net.minecraft.world.level.saveddata.SavedData
import kotlin.math.abs

/** Claude M32: the nuclear winter of one level, saved with the world. */
class NuclearWinterData(
	var intensity: Float = 0.0f,
	var pending: Float = 0.0f,
) : SavedData() {
	override fun save(tag: CompoundTag, registries: HolderLookup.Provider): CompoundTag {
		CODEC.encodeStart(NbtOps.INSTANCE, this)
			.resultOrPartial { RealisticTnt.LOGGER.warn("Failed to encode NuclearWinterData: {}", it) }
			.ifPresent { if (it is CompoundTag) tag.merge(it) }
		return tag
	}
	companion object {
		val CODEC: Codec<NuclearWinterData> = RecordCodecBuilder.create { instance ->
			instance.group(
				Codec.FLOAT.optionalFieldOf("intensity", 0.0f).forGetter { it.intensity },
				Codec.FLOAT.optionalFieldOf("pending", 0.0f).forGetter { it.pending },
			).apply(instance) { intensity, pending -> NuclearWinterData(intensity, pending) }
		}

		val TYPE: SavedData.Factory<NuclearWinterData> = SavedData.Factory(
			{ NuclearWinterData() },
			{ tag, _ ->
				CODEC.parse(NbtOps.INSTANCE, tag)
					.resultOrPartial { RealisticTnt.LOGGER.warn("Failed to decode NuclearWinterData: {}", it) }
					.orElseGet { NuclearWinterData() }
			},
			DataFixTypes.LEVEL,
		)

		fun get(level: ServerLevel): NuclearWinterData =
			level.dataStorage.computeIfAbsent(TYPE, "${RealisticTnt.MOD_ID}_nuclear_winter")
	}
}

/**
 * Claude M32: soot from what burns after a big blast (a firestorm) darkens the overworld sky for days. While the winter lasts, ash
 * falls, snow piles up and still water freezes around players, and players out under the open sky slowly
 * freeze (leather armour keeps them warm, as with powder snow).
 */
object NuclearWinter {
	private const val STEP_TICKS: Int = 10
	private const val SYNC_TICKS: Int = 100

	/** Only these four nuclear devices (Ivy Mike, Castle Bravo, RDS-37, Mk 16) can trigger nuclear winter. */
	val NUCLEAR_ORDNANCE_IDS: Set<String> = setOf(
		OrdnanceRegistry.MOAB.id,
		OrdnanceRegistry.CASTLE_BRAVO.id,
		OrdnanceRegistry.RDS37.id,
		OrdnanceRegistry.MK16.id,
	)

	fun isNuclearShock(shock: ShockProfile): Boolean = shock.id == OrdnanceSpec.MOAB_SHOCK.id

	fun isNuclearBlast(blast: BlastState): Boolean = isNuclearShock(blast.shock)

	fun isNuclearOrdnance(entry: OrdnanceEntry): Boolean =
		entry.id in NUCLEAR_ORDNANCE_IDS && isNuclearShock(entry.shockProfile)

	fun isNuclearOrdnanceId(id: String?): Boolean =
		id != null && id in NUCLEAR_ORDNANCE_IDS && isNuclearShock(OrdnanceRegistry.shockFor(id))

	private val lastSent = HashMap<String, Float>()

	private fun applies(level: ServerLevel): Boolean = level === level.server.overworld()

	/** A nuclear bomb's fire zone: what burns inside it while it lasts feeds a firestorm whose soot reaches the upper sky. */
	private class FireZone(val x: Double, val z: Double, var reachSq: Double, var until: Long)

	private val zones = LinkedHashMap<Long, FireZone>()

	/** Blocks burnt inside a nuclear fire zone since the last step, turned into soot by [onLevelTick]. */
	private var burned = 0.0

	fun onBlast(level: ServerLevel, blast: BlastState) {
		if (!isNuclearBlast(blast)) return
		if (!applies(level)) return
		val tuning = BlastConfig.get()
		if (!tuning.nuclearWinter) return
		val reach = BlastMath.firesTo(blast.yieldTnt, BlastMath.shockSize(blast.size, blast.shock), tuning, blast.profile)
		if (reach <= 0.0) return
		val zone = zones.remove(blast.id) ?: FireZone(blast.center[0], blast.center[2], 0.0, 0L)
		zone.reachSq = maxOf(zone.reachSq, reach * reach)
		zone.until = level.gameTime + BlastConstants.FIRESTORM_TICKS
		zones[blast.id] = zone
		while (zones.size > 32) zones.remove(zones.keys.first())
	}

	// Runs on the first level tick (onLevelTick touches this object), before any block can burn.
	init {
		FireEvents.register { level, pos, _, _ -> onBurn(level, pos) }
	}

	/**
	 * Called by the ignite passes with the number of flammable surface columns (wood, leaves, roofs) a nuclear
	 * blast's thermal pulse set alight. Conventional bombs and TNT pass [nuclear] = false and never add soot.
	 */
	fun onFuel(level: ServerLevel, columns: Double, nuclear: Boolean) {
		if (!nuclear || columns <= 0.0 || !applies(level) || !BlastConfig.get().nuclearWinter) return
		burned += columns * NuclearWinterMath.FUEL_PER_COLUMN
	}

	/**
	 * Called through FireEvents each time fire consumes a block. Only fires inside a recent nuclear bomb's fire
	 * zone count: conventional bombs and ordinary forest fires never create a fire zone and never start winter.
	 */
	@JvmStatic
	fun onBurn(level: Level, pos: BlockPos) {
		if (zones.isEmpty() || level !is ServerLevel || !applies(level) || !BlastConfig.get().nuclearWinter) return
		val now = level.gameTime
		val x = pos.x + 0.5
		val z = pos.z + 0.5
		for (zone in zones.values) {
			if (now > zone.until) continue
			val dx = x - zone.x
			val dz = z - zone.z
			if (dx * dx + dz * dz <= zone.reachSq) {
				burned++
				return
			}
		}
	}

	fun intensity(level: ServerLevel): Float =
		if (applies(level)) NuclearWinterData.get(level).intensity else 0.0f

	fun overworldIntensity(anyLevel: ServerLevel): Float = intensity(anyLevel.server.overworld())

	fun set(anyLevel: ServerLevel, intensity: Float) {
		val level = anyLevel.server.overworld()
		val data = NuclearWinterData.get(level)
		val clamped = intensity.coerceIn(0.0f, 1.0f)
		data.intensity = clamped
		data.pending = 0.0f
		if (clamped <= 0.0f) {
			zones.clear()
			burned = 0.0
			sunless = false
		}
		data.setDirty()
		sync(level, force = true)
	}

	fun onLevelTick(level: ServerLevel) {
		if (!applies(level)) return
		val now = level.gameTime
		if (now % STEP_TICKS != 0L) return
		val tuning = BlastConfig.get()
		val data = NuclearWinterData.get(level)
		if (burned >= 1.0) {
			val dose = NuclearWinterMath.sootDose(burned.toInt(), tuning)
			burned = 0.0
			if (dose > 0.0f) {
				data.pending = NuclearWinterMath.addDose(data.intensity, data.pending, dose)
				data.setDirty()
			}
		}
		zones.values.removeIf { now > it.until }
		if (data.intensity <= 0.0f && data.pending <= 0.0f) {
			sunless = false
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
		sunless = tuning.nuclearWinter && intensity >= NuclearWinterMath.SUNLESS_FROM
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
		val dieback = NuclearWinterMath.diebackChance(intensity)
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
			if (dieback > 0.0f && rand.nextFloat() < dieback && kill(level, pos, here, below, belowState)) continue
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

	/**
	 * Plants under the dead sky die: leaves drop, flowers, grass and crops wither, grass blocks go bare.
	 * [pos] is the air above the top block [below]. Returns true when something died.
	 */
	private fun kill(level: ServerLevel, pos: BlockPos, here: BlockState, below: BlockPos, belowState: BlockState): Boolean {
		if (here.`is`(BlockTags.REPLACEABLE) && !here.isAir && here.fluidState.isEmpty && !here.`is`(Blocks.SNOW) && !here.`is`(BlockTags.FIRE)) {
			level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL)
			return true
		}
		val dead = when {
			belowState.`is`(BlockTags.LEAVES) -> Blocks.AIR.defaultBlockState()
			belowState.`is`(BlockTags.FLOWERS) || belowState.`is`(BlockTags.CROPS) || belowState.`is`(BlockTags.SAPLINGS) ->
				Blocks.AIR.defaultBlockState()
			belowState.`is`(Blocks.GRASS_BLOCK) -> Blocks.COARSE_DIRT.defaultBlockState()
			else -> return false
		}
		level.setBlock(below, dead, Block.UPDATE_ALL)
		return true
	}

	/**
	 * Players out under the dead sky freeze, burn food to stay warm and, once frozen through, die of frostbite.
	 * A roof over their head or a fire close by keeps them alive; leather only slows it down.
	 */
	private fun chill(level: ServerLevel, player: ServerPlayer, intensity: Float) {
		if (player.isCreative) return
		val head = BlockPos.containing(player.x, player.eyeY, player.z)
		if (!level.canSeeSky(head)) return
		val warm = nearHeat(level, player.blockPosition())
		if (warm) return
		val perTick = NuclearWinterMath.chillPerTick(intensity)
		if (perTick <= 0.0f) return
		val secs = STEP_TICKS / 20.0f
		player.causeFoodExhaustion(NuclearWinterMath.hungerPerSecond(intensity) * secs)
		val leather = LEATHER.count { player.getItemBySlot(it).`is`(ItemTags.FREEZE_IMMUNE_WEARABLES) }
		// Vanilla thaws 2 frozen ticks per tick outside powder snow; add that back plus the chill (leather slows it).
		val gain = ((2.0f + perTick * (1.0f - 0.2f * leather)) * STEP_TICKS).toInt()
		val cap = player.ticksRequiredToFreeze + 40
		player.ticksFrozen = minOf(cap, player.ticksFrozen + gain)
		if (player.isFullyFrozen) {
			val bite = NuclearWinterMath.frostbitePerSecond(intensity, leather, warm = false) * secs
			if (bite > 0.0f) player.hurt(level.damageSources().freeze(), bite)
		}
	}

	private val LEATHER = listOf(EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET)

	/** A fire, campfire, lava or magma within 3 blocks keeps a player warm. */
	private fun nearHeat(level: ServerLevel, at: BlockPos): Boolean {
		for (p in BlockPos.betweenClosed(at.offset(-3, -1, -3), at.offset(3, 2, 3))) {
			val st = level.getBlockState(p)
			if (st.`is`(BlockTags.FIRE) || st.`is`(Blocks.LAVA) || st.`is`(Blocks.MAGMA_BLOCK)) return true
			if (st.`is`(BlockTags.CAMPFIRES) && st.hasProperty(CampfireBlock.LIT) && st.getValue(CampfireBlock.LIT)) return true
		}
		return false
	}

	/** Called by MobSunMixin: under a dark enough winter the sun is too weak to burn the undead. */
	@JvmStatic
	fun hidesSun(level: Level): Boolean = sunless && level is ServerLevel && applies(level)

	/** Cached each step by [onLevelTick], since [hidesSun] runs for every mob every tick. */
	private var sunless = false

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
		val level = player.serverLevel()
		ServerPlayNetworking.send(player, NuclearWinterPayload(WorldOps.dimensionId(level), intensity(level)))
	}

	fun onServerStopping() {
		lastSent.clear()
		zones.clear()
		burned = 0.0
		sunless = false
	}
}
