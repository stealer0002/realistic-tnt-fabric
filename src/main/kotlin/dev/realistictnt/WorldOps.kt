package dev.realistictnt

import dev.realistictnt.core.BlastConfig
import dev.realistictnt.core.BlastConstants
import dev.realistictnt.core.BlastMath
import dev.realistictnt.core.BlastPerfProfiler
import dev.realistictnt.core.BlastState
import dev.realistictnt.core.Cover
import dev.realistictnt.core.DebrisImpactTicket
import dev.realistictnt.core.Impact
import dev.realistictnt.core.Int3
import dev.realistictnt.mixin.FallingBlockEntityInvoker
import net.fabricmc.fabric.api.tag.convention.v2.ConventionalBlockTags
import net.minecraft.core.BlockPos
import net.minecraft.core.SectionPos
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.level.ServerLevel
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.tags.BlockTags
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.EntityType
import net.minecraft.world.entity.ai.village.poi.PoiTypes
import net.minecraft.world.entity.item.FallingBlockEntity
import net.minecraft.world.entity.item.PrimedTnt
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.LiquidBlock
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.block.state.properties.BlockStateProperties
import net.minecraft.world.level.chunk.LevelChunk
import net.minecraft.world.level.levelgen.Heightmap
import java.lang.ref.WeakReference
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap

object WorldOps {

	/** Nearby solid terrain between the listener and the blast, sampled at eye height. */
	fun hasBlastCover(entity: Entity, center: DoubleArray, optical: Boolean = false): Boolean {
		val level = entity.level()
		val eye = entity.eyePosition
		val delta = net.minecraft.world.phys.Vec3(center[0], center[1], center[2]).subtract(eye)
		val length = delta.length()
		if (length <= 0.75) return false
		val end = eye.add(delta.scale(minOf(24.0, length - 0.75) / length))
		val startPos = BlockPos.containing(eye)
		val endPos = BlockPos.containing(end)
		for (cx in (minOf(startPos.x, endPos.x) shr 4)..(maxOf(startPos.x, endPos.x) shr 4))
			for (cz in (minOf(startPos.z, endPos.z) shr 4)..(maxOf(startPos.z, endPos.z) shr 4))
				if (!level.hasChunk(cx, cz)) return false
		val ray = object : net.minecraft.world.level.ClipContext(eye, end,
			net.minecraft.world.level.ClipContext.Block.COLLIDER, net.minecraft.world.level.ClipContext.Fluid.NONE, entity) {
			override fun getBlockShape(state: BlockState, world: net.minecraft.world.level.BlockGetter, pos: BlockPos): net.minecraft.world.phys.shapes.VoxelShape {
				if (optical && BlastMath.isWindowGlass(BuiltInRegistries.BLOCK.getKey(state.block).path))
					return net.minecraft.world.phys.shapes.Shapes.empty()
				return super.getBlockShape(state, world, pos)
			}
		}
		return level.clip(ray).type == net.minecraft.world.phys.HitResult.Type.BLOCK
	}

	private val debugEnabled: Boolean = System.getenv("REALISTIC_TNT_DEBUG") != null

	val debugOn: Boolean get() = debugEnabled

	internal const val NO_NOTIFY_FLAGS: Int =
		Block.UPDATE_CLIENTS or Block.UPDATE_KNOWN_SHAPE or Block.UPDATE_SUPPRESS_DROPS

	internal const val SILENT_WAVE_FLAGS: Int =
		NO_NOTIFY_FLAGS

	private data class TrackedFallingBlock(
		val dimension: String,
		val ref: WeakReference<FallingBlockEntity>,
		val block: Block,
		val maxSingleRim: Int,
	)
	private val trackedFalling: MutableList<TrackedFallingBlock> = ArrayList()
	private data class TrackedDebrisImpact(
		val dimension: String,
		val blastId: Long,
		val ticket: DebrisImpactTicket,
		val expiresAt: Long,
	)
	private val trackedDebrisImpacts = WeakHashMap<FallingBlockEntity, TrackedDebrisImpact>()

	fun debug(message: () -> String) {
		if (debugEnabled) {
			RealisticTnt.LOGGER.info("[realistic_tnt] {}", message())
		}
	}

	fun dimensionId(level: net.minecraft.world.level.Level): String =
		level.dimension().location().toString()

	private val entityKinds = ConcurrentHashMap<EntityType<*>, String>()

	fun entityKind(entity: Entity): String =
		entityKinds.getOrPut(entity.type) { BuiltInRegistries.ENTITY_TYPE.getKey(entity.type).toString() }

	private val HEIGHTMAP_TYPES = arrayOf(
		Heightmap.Types.WORLD_SURFACE,
		Heightmap.Types.OCEAN_FLOOR,
		Heightmap.Types.MOTION_BLOCKING,
		Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
	)

	fun updateChunkHeightmaps(chunk: LevelChunk, lx: Int, y: Int, lz: Int, state: BlockState) {
		for (type in HEIGHTMAP_TYPES) {
			chunk.getOrCreateHeightmapUnprimed(type).update(lx, y, lz, state)
		}
	}

	fun refreshColumnHeightmapsCleared(chunk: LevelChunk, lx: Int, lz: Int, lowY: Int, highY: Int) {
		val air = Blocks.AIR.defaultBlockState()
		for (type in HEIGHTMAP_TYPES) {
			val hm = chunk.getOrCreateHeightmapUnprimed(type)
			val topTaken = hm.getHighestTaken(lx, lz)
			if (topTaken in lowY..highY) {
				hm.update(lx, topTaken, lz, air)
			}
		}
	}

	/** Removes the block entity at [pos], spilling a chest's (or any container's) items like a vanilla explosion. */
	fun removeBlockEntity(level: ServerLevel, chunk: LevelChunk, pos: BlockPos) {
		val immutable = pos.immutable()
		// LevelChunk.getBlockEntity(pos) uses CHECK, which does not pop pendingBlockEntities (including worldgen DUMMY tags).
		// IMMEDIATE promotes/pops pendingBlockEntities while the block is still present so removeBlockEntity cleans both maps.
		val be = chunk.getBlockEntity(immutable, LevelChunk.EntityCreationType.IMMEDIATE)
		(be as? net.minecraft.world.Container)?.let { net.minecraft.world.Containers.dropContents(level, immutable, it) }
		chunk.removeBlockEntity(immutable)
	}

	/**
	 * Direct chunk-section writes bypass [ServerLevel.setBlock], which normally updates the POI manager.
	 * [PoiTypes.forState] is an O(1) static map lookup, so non-POI blocks incur zero allocation or overhead.
	 */
	fun notifyPoiIfChanged(level: ServerLevel, x: Int, y: Int, z: Int, old: BlockState, state: BlockState) {
		if (old == state) return
		if (PoiTypes.forState(old).isPresent || PoiTypes.forState(state).isPresent) {
			level.onBlockStateChange(BlockPos(x, y, z), old, state)
		}
	}

	fun writeSectionBlockBulk(
		level: ServerLevel,
		chunk: LevelChunk,
		x: Int,
		y: Int,
		z: Int,
		state: BlockState,
		old: BlockState,
		mutablePos: BlockPos.MutableBlockPos,
	) {
		val lx = x and 15
		val ly = y and 15
		val lz = z and 15
		if (old.hasBlockEntity() && !state.`is`(old.block)) {
			mutablePos.set(x, y, z)
			removeBlockEntity(level, chunk, mutablePos)
		}
		val secIdx = chunk.getSectionIndex(y)
		chunk.sections[secIdx].setBlockState(lx, ly, lz, state, false)
		notifyPoiIfChanged(level, x, y, z, old, state)
		// The batch relight only adds light: a destroyed torch or glowstone needs its own check or its glow stays.
		if (old.lightEmission > state.lightEmission) level.chunkSource.lightEngine.checkBlock(BlockPos(x, y, z))
	}

	fun syncChunkToTrackingPlayers(level: ServerLevel, chunk: LevelChunk) {
		val trackingPlayers = level.chunkSource.chunkMap.getPlayers(chunk.pos, false)
		if (trackingPlayers.isEmpty()) return
		val pkt = ClientboundLevelChunkWithLightPacket(chunk, level.chunkSource.lightEngine, null, null)
		for (p in trackingPlayers) {
			p.connection.send(pkt)
		}
	}

	fun writeSectionBlockRaw(
		level: ServerLevel,
		chunk: LevelChunk,
		x: Int,
		y: Int,
		z: Int,
		state: BlockState,
		old: BlockState,
		mutablePos: BlockPos.MutableBlockPos,
	) {
		val lx = x and 15
		val ly = y and 15
		val lz = z and 15
		mutablePos.set(x, y, z)
		if (old.hasBlockEntity() && !state.`is`(old.block)) {
			removeBlockEntity(level, chunk, mutablePos)
		}
		val secIdx = chunk.getSectionIndex(y)
		chunk.sections[secIdx].setBlockState(lx, ly, lz, state, false)
		notifyPoiIfChanged(level, x, y, z, old, state)
		level.chunkSource.blockChanged(mutablePos)
		// The batch relight only adds light: a destroyed torch or glowstone needs its own check or its glow stays.
		if (old.lightEmission > state.lightEmission) level.chunkSource.lightEngine.checkBlock(mutablePos.immutable())
	}

	fun writeSectionBlock(
		level: ServerLevel,
		chunk: LevelChunk,
		x: Int,
		y: Int,
		z: Int,
		state: BlockState,
		old: BlockState,
		mutablePos: BlockPos.MutableBlockPos,
	) {
		writeSectionBlockRaw(level, chunk, x, y, z, state, old, mutablePos)
		updateChunkHeightmaps(chunk, x and 15, y, z and 15, state)
	}

	fun finishChunkSectionBatch(level: ServerLevel, chunk: LevelChunk, wasEmpty: BooleanArray) {
		val sections = chunk.sections
		val lightEngine = level.chunkSource.lightEngine
		for (i in sections.indices) {
			val nowEmpty = sections[i].hasOnlyAir()
			if (wasEmpty[i] != nowEmpty) {
				lightEngine.updateSectionStatus(SectionPos.of(chunk.pos, chunk.getSectionYFromSectionIndex(i)), nowEmpty)
			}
		}
		// Raw section writes skip LevelChunk.setBlockState's sky-source update; without this the relight still
		// starts sky light at the old surface and a fresh crater stays pitch black.
		chunk.initializeLightSources()
		// If the chunk unloads before the queued relight runs, this makes the next load relight it from scratch.
		chunk.setLightCorrect(false)
		chunk.setUnsaved(true)
		ChunkRelightQueue.markDirty(level, chunk.pos.toLong())
	}

	fun blockName(level: ServerLevel, x: Int, y: Int, z: Int): String {
		val chunk = level.chunkSource.getChunkNow(x shr 4, z shr 4) ?: return ""
		val pos = BlockPos(x, y, z)
		if (!level.isInWorldBounds(pos)) return ""
		return blockName(chunk.getBlockState(pos))
	}

	/** Claude M18: registry id strings cached per Block (was a fresh toString() on every block read). */
	private val blockNames = ConcurrentHashMap<Block, String>()

	fun blockName(state: BlockState): String =
		blockNames.getOrPut(state.block) { BuiltInRegistries.BLOCK.getKey(state.block).toString() }

	/** Direct Block -> Cover cache avoiding String->Cover lookups on every scanned block. */
	private val blockCovers = ConcurrentHashMap<Block, Cover>()

	/** Cached per-Block indestructibility check (`defaultDestroyTime() < 0f`, e.g. bedrock, portal frames). */
	private val indestructibleBlocks = ConcurrentHashMap<Block, Boolean>()

	fun coverOf(state: BlockState): Cover =
		blockCovers.getOrPut(state.block) {
			val name = blockName(state)
			val cover = BlastMath.coverOf(name)
			if (cover != Cover.HARD || name.startsWith("minecraft:")) cover else moddedCover(state)
		}

	/**
	 * A block from another mod: the name tables only know vanilla, so read its tags (common `c:` and the
	 * mining tags every mod sets) and fall back to its blast resistance. Strong blocks stay HARD.
	 */
	private fun moddedCover(state: BlockState): Cover {
		if (state.isAir) return Cover.AIR
		if (state.block is LiquidBlock) return Cover.FLUID
		// Like the vanilla chests and signs: anything holding data or items is left standing.
		if (state.block.defaultDestroyTime() < 0.0f || state.hasBlockEntity()) return Cover.HARD
		val resistance = state.block.explosionResistance
		if (resistance > 6.0f) return Cover.HARD
		return when {
			state.`is`(ConventionalBlockTags.GLASS_BLOCKS) || state.`is`(ConventionalBlockTags.GLASS_PANES) ||
				state.`is`(BlockTags.LEAVES) -> Cover.breaks(BlastConstants.FRAGILE)
			state.`is`(BlockTags.LOGS) || state.`is`(BlockTags.PLANKS) || state.`is`(BlockTags.MINEABLE_WITH_AXE) ->
				Cover.breaks(BlastConstants.WOOD)
			state.`is`(BlockTags.DIRT) || state.`is`(BlockTags.SAND) || state.`is`(BlockTags.MINEABLE_WITH_SHOVEL) ->
				Cover.breaks(BlastConstants.SOIL)
			state.`is`(BlockTags.MINEABLE_WITH_PICKAXE) -> Cover.breaks(BlastConstants.MASONRY)
			else -> BlastMath.coverByResistance(resistance)
		}
	}

	fun isIndestructible(state: BlockState): Boolean =
		indestructibleBlocks.getOrPut(state.block) { state.block.defaultDestroyTime() < 0.0f }

	fun blockState(level: ServerLevel, x: Int, y: Int, z: Int): BlockState? {
		val chunk = level.chunkSource.getChunkNow(x shr 4, z shr 4) ?: return null
		val pos = BlockPos(x, y, z)
		if (!level.isInWorldBounds(pos)) return null
		return chunk.getBlockState(pos)
	}

	fun stateOf(name: String): BlockState? {
		val id = ResourceLocation.tryParse(name) ?: return null
		if (!BuiltInRegistries.BLOCK.containsKey(id)) return null
		return BuiltInRegistries.BLOCK.get(id).defaultBlockState()
	}

	fun surfaceHeight(level: ServerLevel, type: Heightmap.Types, x: Int, z: Int): Int? {
		val chunk = level.chunkSource.getChunkNow(x shr 4, z shr 4) ?: return null
		return chunk.getHeight(type, x and 15, z and 15) + 1
	}

	fun setBlockNoNotify(level: ServerLevel, x: Int, y: Int, z: Int, state: BlockState): Boolean =
		setBlockWithFlags(level, x, y, z, state, NO_NOTIFY_FLAGS)

	fun setWaveBlock(level: ServerLevel, x: Int, y: Int, z: Int, state: BlockState): Boolean =
		setBlockWithFlags(level, x, y, z, state, SILENT_WAVE_FLAGS)

	private fun setBlockWithFlags(
		level: ServerLevel,
		x: Int,
		y: Int,
		z: Int,
		state: BlockState,
		flags: Int,
	): Boolean {
		val chunk = level.chunkSource.getChunkNow(x shr 4, z shr 4) ?: return false
		val pos = BlockPos(x, y, z)
		if (!level.isInWorldBounds(pos)) return false
		val current = chunk.getBlockState(pos)
		if (current == state) return false
		if (current.hasBlockEntity() && !state.`is`(current.block)) {
			removeBlockEntity(level, chunk, pos)
		}
		return level.setBlock(pos, state, flags)
	}

	/**
	 * Claude M18: like [setBlockStandard], but only notifies neighbours when every neighbouring column is
	 * in a loaded chunk. A neighbour/shape update that reaches an unloaded chunk makes the server load
	 * (or generate) it synchronously inside the tick: the fire ring of a 100k blast froze one tick for
	 * 3.4 s that way. onPlace still runs, so fire and water still schedule their own ticks.
	 */
	fun setBlockLoadSafe(level: ServerLevel, x: Int, y: Int, z: Int, state: BlockState): Boolean {
		val cs = level.chunkSource
		val edgesLoaded = cs.getChunkNow((x - 1) shr 4, z shr 4) != null &&
			cs.getChunkNow((x + 1) shr 4, z shr 4) != null &&
			cs.getChunkNow(x shr 4, (z - 1) shr 4) != null &&
			cs.getChunkNow(x shr 4, (z + 1) shr 4) != null
		return if (edgesLoaded) setBlockStandard(level, x, y, z, state) else setBlockNoNotify(level, x, y, z, state)
	}

	fun setBlockStandard(level: ServerLevel, x: Int, y: Int, z: Int, state: BlockState): Boolean {
		val chunk = level.chunkSource.getChunkNow(x shr 4, z shr 4) ?: return false
		val pos = BlockPos(x, y, z)
		if (!level.isInWorldBounds(pos)) return false
		val current = chunk.getBlockState(pos)
		if (current.hasBlockEntity() && !state.`is`(current.block)) {
			removeBlockEntity(level, chunk, pos)
		}
		return level.setBlock(pos, state, Block.UPDATE_ALL)
	}

	fun removeBlocksNoNotify(level: ServerLevel, blocks: List<Int3>) {
		val air = Blocks.AIR.defaultBlockState()
		for (p in blocks) {
			setBlockNoNotify(level, p.x, p.y, p.z, air)
		}
	}

	fun spawnFallingBlock(
		level: ServerLevel,
		state: BlockState,
		x: Double,
		y: Double,
		z: Double,
		vx: Double,
		vy: Double,
		vz: Double,
		dropItem: Boolean,
		hurts: Boolean,
		maxSingleRim: Int = Int.MAX_VALUE,
	): Boolean {
		return spawnFallingBlockInternal(level, state, x, y, z, vx, vy, vz, dropItem, hurts, null, maxSingleRim)
	}

	fun spawnTrackedFallingBlock(
		level: ServerLevel,
		state: BlockState,
		x: Double,
		y: Double,
		z: Double,
		vx: Double,
		vy: Double,
		vz: Double,
		dropItem: Boolean,
		hurts: Boolean,
		blast: BlastState,
		pendingImpact: Impact,
		maxSingleRim: Int = Int.MAX_VALUE,
	): Boolean {
		if (trackedDebrisImpacts.size >= BlastConstants.MAX_TRACKED_IMPACT_ENTITIES) return false
		val pending = pendingImpact.takeIf { it.due == Int.MAX_VALUE } ?: return false
		return spawnFallingBlockInternal(
			level, state, x, y, z, vx, vy, vz, dropItem, hurts,
			TrackedDebrisImpact(
				dimension = blast.dimension,
				blastId = blast.id,
				ticket = DebrisImpactTicket(pending),
				expiresAt = level.gameTime + BlastConstants.IMPACT_ENTITY_MAX_AGE_TICKS,
			),
			maxSingleRim,
		)
	}

	private fun pruneTrackedFalling(level: ServerLevel, dimension: String) {
		trackedFalling.removeIf { entry ->
			val entity = entry.ref.get()
			if (entity == null) {
				true
			} else if (entry.dimension == dimension && entity.isRemoved) {
				if (entry.maxSingleRim != Int.MAX_VALUE) {
					val bp = entity.blockPosition()
					BlastDestruction.enforceFallingBlockRimCap(level, bp.x, bp.y, bp.z, entry.block, entry.maxSingleRim)
				}
				true
			} else {
				entity.isRemoved
			}
		}
	}

	private fun spawnFallingBlockInternal(
		level: ServerLevel,
		state: BlockState,
		x: Double,
		y: Double,
		z: Double,
		vx: Double,
		vy: Double,
		vz: Double,
		dropItem: Boolean,
		hurts: Boolean,
		impact: TrackedDebrisImpact?,
		maxSingleRim: Int,
	): Boolean = BlastPerfProfiler.measureAuto(BlastPerfProfiler.Stage.FALLING) {
		val cx = kotlin.math.floor(x).toInt() shr 4
		val cz = kotlin.math.floor(z).toInt() shr 4
		if (level.chunkSource.getChunkNow(cx, cz) == null) return@measureAuto false

		val dim = dimensionId(level)
		val cap = BlastConfig.get().maxFalling
		if (trackedFalling.size >= cap) {
			pruneTrackedFalling(level, dim)
			if (trackedFalling.size >= cap) {
				return@measureAuto false
			}
		}

		val cleanState = if (state.hasProperty(BlockStateProperties.WATERLOGGED)) {
			state.setValue(BlockStateProperties.WATERLOGGED, false)
		} else {
			state
		}
		val entity = FallingBlockEntityInvoker.create(level, x, y, z, cleanState)
		entity.dropItem = dropItem
		if (hurts) {
			entity.setHurtsEntities(2.0f, 40)
		}
		entity.setDeltaMovement(vx, vy, vz)
		if (!level.addFreshEntity(entity)) return@measureAuto false
		trackedFalling.add(TrackedFallingBlock(dim, WeakReference(entity), cleanState.block, maxSingleRim))
		if (impact != null) trackedDebrisImpacts[entity] = impact
		true
	}

	fun onTrackedDebrisLanding(entity: FallingBlockEntity, pos: BlockPos) {
		val tracked = trackedDebrisImpacts.remove(entity) ?: return
		if (!tracked.ticket.claim()) return
		val level = entity.level() as? ServerLevel ?: run {
			BlastEngine.cancelPendingImpact(tracked.blastId, tracked.dimension, tracked.ticket.pendingImpact)
			return
		}
		if (dimensionId(level) != tracked.dimension) {
			BlastEngine.cancelPendingImpact(tracked.blastId, tracked.dimension, tracked.ticket.pendingImpact)
			return
		}
		if (level.chunkSource.getChunkNow(pos.x shr 4, pos.z shr 4) == null || !level.isInWorldBounds(pos)) {
			BlastEngine.cancelPendingImpact(tracked.blastId, tracked.dimension, tracked.ticket.pendingImpact)
			return
		}
		if (BlastEngine.confirmPendingImpact(
			tracked.blastId,
			tracked.dimension,
			tracked.ticket.pendingImpact,
			pos.x + 0.5,
			pos.y.toDouble(),
			pos.z + 0.5,
		)) {
			debug { "large debris landed blast=${tracked.blastId} at=${pos.x},${pos.y},${pos.z} radius=${tracked.ticket.pendingImpact.radius}" }
		}
	}

	fun tickTrackedDebrisImpacts(level: ServerLevel) = BlastPerfProfiler.measureAuto(BlastPerfProfiler.Stage.FALLING) {
		val dimension = dimensionId(level)
		if (trackedFalling.isNotEmpty()) {
			pruneTrackedFalling(level, dimension)
		}
		val now = level.gameTime
		val iterator = trackedDebrisImpacts.entries.iterator()
		while (iterator.hasNext()) {
			val (entity, tracked) = iterator.next()
			if (tracked.dimension != dimension || (!entity.isRemoved && now < tracked.expiresAt)) continue
			iterator.remove()
			if (tracked.ticket.claim()) {
				BlastEngine.cancelPendingImpact(tracked.blastId, tracked.dimension, tracked.ticket.pendingImpact)
			}
		}
	}

	fun lightValuedBlock(
		level: ServerLevel,
		pos: Int3,
		blockState: BlockState,
		worth: Long,
		fuseTicks: Int,
		take: Boolean,
	): PrimedTnt? {
		if (take && !setBlockStandard(level, pos.x, pos.y, pos.z, Blocks.AIR.defaultBlockState())) {
			return null
		}
		val primed = PrimedTnt(
			level,
			pos.x.toDouble() + 0.5,
			pos.y.toDouble(),
			pos.z.toDouble() + 0.5,
			null
		)
		val clampedFuse = fuseTicks.coerceIn(1, Short.MAX_VALUE.toInt())
		primed.fuse = clampedFuse
		primed.blockState = blockState
		primed.setAttached(ModAttachments.WORTH, worth)
		if (!level.addFreshEntity(primed)) {
			if (take) {
				setBlockStandard(level, pos.x, pos.y, pos.z, blockState)
			}
			return null
		}
		level.playSound(
			null,
			primed.x,
			primed.y,
			primed.z,
			SoundEvents.TNT_PRIMED,
			SoundSource.BLOCKS,
			1.0f,
			1.0f
		)
		return primed
	}

	fun heatResult(state: BlockState): BlockState? {
		val air = Blocks.AIR.defaultBlockState()
		return when {
			state.`is`(BlockTags.SAND) || state.`is`(Blocks.SANDSTONE) || state.`is`(Blocks.RED_SANDSTONE) ->
				Blocks.GLASS.defaultBlockState()
			state.`is`(BlockTags.BASE_STONE_OVERWORLD) ||
				state.`is`(Blocks.COBBLESTONE) ||
				state.`is`(Blocks.MOSSY_COBBLESTONE) ||
				state.`is`(Blocks.COBBLED_DEEPSLATE) ->
				Blocks.BLACKSTONE.defaultBlockState()
			state.`is`(Blocks.STONE_BRICKS) ->
				Blocks.CRACKED_STONE_BRICKS.defaultBlockState()
			state.`is`(BlockTags.DIRT) ->
				Blocks.COARSE_DIRT.defaultBlockState()
			state.`is`(Blocks.CLAY) ->
				Blocks.TERRACOTTA.defaultBlockState()
			state.`is`(Blocks.MUD) ->
				Blocks.PACKED_MUD.defaultBlockState()
			state.`is`(Blocks.GRAVEL) ->
				Blocks.TUFF.defaultBlockState()
			state.`is`(BlockTags.SNOW) || state.`is`(BlockTags.ICE) || state.`is`(BlockTags.LEAVES) ->
				air
			state.`is`(Blocks.NETHERRACK) ->
				Blocks.MAGMA_BLOCK.defaultBlockState()
			else -> null
		}
	}

	fun clearDimension(dimension: String) {
		trackedFalling.removeIf { it.dimension == dimension }
		trackedDebrisImpacts.entries.removeIf { it.value.dimension == dimension }
	}

	fun clearAll() {
		trackedFalling.clear()
		trackedDebrisImpacts.clear()
	}
}
