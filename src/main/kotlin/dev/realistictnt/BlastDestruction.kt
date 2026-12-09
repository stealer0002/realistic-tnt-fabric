package dev.realistictnt

import net.minecraft.world.level.block.AbstractCandleBlock
import net.minecraft.world.level.block.CampfireBlock
import net.minecraft.world.level.block.state.properties.BlockStateProperties
import dev.realistictnt.core.BlastConfig
import dev.realistictnt.core.BlastConstants
import dev.realistictnt.core.BlastMath
import dev.realistictnt.core.ScorchMath
import dev.realistictnt.core.BlastProfile
import dev.realistictnt.core.FacadeMath
import dev.realistictnt.core.GlobalBlastBudget
import dev.realistictnt.core.BlastState
import dev.realistictnt.core.Cover
import dev.realistictnt.core.CoverKind
import dev.realistictnt.core.DeferredBlastMath
import dev.realistictnt.core.Impact
import dev.realistictnt.core.Int2
import dev.realistictnt.core.Int3
import dev.realistictnt.core.RimBaselineTracker
import dev.realistictnt.core.SuctionTarget
import dev.realistictnt.core.ThermobaricProfile
import dev.realistictnt.core.Tuning
import net.minecraft.core.BlockPos
import net.minecraft.core.SectionPos
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.DoorBlock
import net.minecraft.world.level.block.LevelEvent
import net.minecraft.network.protocol.game.ClientboundLightUpdatePacket
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.tags.BlockTags
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.item.FallingBlockEntity
import net.minecraft.world.level.ChunkPos
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf
import net.minecraft.world.level.chunk.LevelChunk
import net.minecraft.world.level.levelgen.Heightmap
import net.minecraft.world.phys.AABB
import java.util.EnumSet
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

object BlastDestruction {
	private val rimBaselines = java.util.WeakHashMap<ServerLevel, RimBaselineTracker>()

	private fun rimTracker(level: ServerLevel): RimBaselineTracker =
		synchronized(rimBaselines) {
			rimBaselines.getOrPut(level) { RimBaselineTracker() }
		}

	fun clearLevel(level: ServerLevel) {
		synchronized(rimBaselines) { rimBaselines.remove(level) }
		landings.remove(level)
	}

	fun clearAll() {
		synchronized(rimBaselines) { rimBaselines.clear() }
		landings.clear()
	}

	private fun chunkGroundSurface(chunk: LevelChunk, x: Int, z: Int): Pair<Int, String>? {
		val lx = x and 15
		val lz = z and 15
		val minY = chunk.minY
		val maxY = chunk.maxY
		val base = chunk.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, lx, lz) + 1
		val scanLow = max(minY, base - BlastConstants.RIM_DEPTH)
		val sections = chunk.sections
		for (y in (base - 1) downTo scanLow) {
			if (y > maxY) continue
			val st = sections[chunk.getSectionIndex(y)].getBlockState(lx, y and 15, lz)
			val name = WorldOps.blockName(st)
			if (!BlastMath.standsOnGround(name)) {
				return y to name
			}
		}
		return null
	}

	private fun recordColumnBaseline(level: ServerLevel, chunk: LevelChunk, x: Int, z: Int) {
		val tracker = rimTracker(level)
		if (tracker.get(x, z) != null) return
		val (groundY, surfaceName) = chunkGroundSurface(chunk, x, z) ?: return
		val baseline = if (BlastMath.isRimDepositMaterial(surfaceName)) {
			val lx = x and 15
			val lz = z and 15
			val sections = chunk.sections
			val minY = chunk.minY
			val maxY = chunk.maxY
			BlastMath.fallbackRimBaseline(groundY, minY) { sy ->
				if (sy !in minY..maxY) "" else WorldOps.blockName(sections[chunk.getSectionIndex(sy)].getBlockState(lx, sy and 15, lz))
			}
		} else {
			groundY
		}
		tracker.recordIfAbsent(x, z, baseline)
	}

	fun recordBaselineIfAbsent(level: ServerLevel, x: Int, z: Int) {
		val chunk = level.chunkSource.getChunkNow(x shr 4, z shr 4) ?: return
		recordColumnBaseline(level, chunk, x, z)
	}

	private fun resolveRimBaseline(
		level: ServerLevel,
		chunk: LevelChunk,
		x: Int,
		z: Int,
		groundY: Int,
		surfaceName: String,
	): Int {
		val tracker = rimTracker(level)
		tracker.get(x, z)?.let { return it }
		val baseline = if (BlastMath.isRimDepositMaterial(surfaceName)) {
			val lx = x and 15
			val lz = z and 15
			val sections = chunk.sections
			val minY = chunk.minY
			val maxY = chunk.maxY
			BlastMath.fallbackRimBaseline(groundY, minY) { sy ->
				if (sy !in minY..maxY) "" else WorldOps.blockName(sections[chunk.getSectionIndex(sy)].getBlockState(lx, sy and 15, lz))
			}
		} else {
			groundY
		}
		return tracker.recordIfAbsent(x, z, baseline)
	}

	private fun resolveRimBaseline(
		level: ServerLevel,
		x: Int,
		z: Int,
		groundY: Int,
		surfaceName: String,
	): Int {
		val tracker = rimTracker(level)
		tracker.get(x, z)?.let { return it }
		val baseline = if (BlastMath.isRimDepositMaterial(surfaceName)) {
			BlastMath.fallbackRimBaseline(groundY, level.minY) { sy ->
				WorldOps.blockName(level, x, sy, z)
			}
		} else {
			groundY
		}
		return tracker.recordIfAbsent(x, z, baseline)
	}

	fun enforceFallingBlockRimCap(
		level: ServerLevel,
		x: Int,
		y: Int,
		z: Int,
		placedBlock: Block,
		maxSingleRim: Int,
	) {
		if (maxSingleRim == Int.MAX_VALUE) return
		val chunk = level.chunkSource.getChunkNow(x shr 4, z shr 4) ?: return
		val pos = BlockPos(x, y, z)
		if (!level.isInWorldBounds(pos)) return
		val current = chunk.getBlockState(pos)
		if (current.block != placedBlock || WorldOps.isIndestructible(current)) return
		val tracker = rimTracker(level)
		// If the column was never touched by any blast pass, the surface just under the placed block was y - 1.
		val baselineY = tracker.get(x, z) ?: tracker.recordIfAbsent(x, z, y - 1)
		if (y > baselineY + maxSingleRim) {
			WorldOps.setBlockNoNotify(level, x, y, z, Blocks.AIR.defaultBlockState())
		}
	}

	private class ColBuf(initialCap: Int = 32) {
		var coords = IntArray(initialCap * 2)
		var count = 0
		fun add(x: Int, z: Int) {
			val idx = count shl 1
			if (idx >= coords.size) coords = coords.copyOf(coords.size shl 1)
			coords[idx] = x
			coords[idx + 1] = z
			count++
		}
		fun x(i: Int) = coords[i shl 1]
		fun z(i: Int) = coords[(i shl 1) + 1]
	}

	/**
	 * Missed-chunk bookkeeping only makes sense when a deferred record will finish the chunk later.
	 * Without one (DEFERRED_CHUNKS=false) a chunk that was unloaded for one ring step must keep
	 * receiving the later ring steps once it is loaded again, as in the Rust original.
	 */
	private fun defers(blast: BlastState): Boolean =
		BlastConfig.get().deferredChunks && blast.deferredUid > 0L

	private fun noteMissed(level: ServerLevel, blast: BlastState, chunkKey: Long, passBit: Int, from: Double) {
		if (!defers(blast)) return
		if (blast.markChunkMissed(chunkKey, passBit)) {
			// Columns up to `from` were already done live; the deferred pass must not redo them.
			DeferredBlastData.get(level).recordMissed(blast.deferredUid, chunkKey, passBit, from)
		}
	}

	private fun skipsMissed(blast: BlastState, chunkKey: Long, passBit: Int): Boolean =
		defers(blast) && blast.isChunkMissed(chunkKey, passBit)

	fun scorchColumns(level: ServerLevel, blast: BlastState, columns: List<Int2>, deadlineNs: Long = Long.MAX_VALUE) {
		if (columns.isEmpty() || System.nanoTime() >= deadlineNs) return
		val air = Blocks.AIR.defaultBlockState()
		val radius = BlastMath.scorchRadius(blast.power)
		val ground = floor(blast.center[1]).toInt()
		val depth = ceil(blast.power).toInt() + 3
		val mutablePos = BlockPos.MutableBlockPos()
		val chunkSource = level.chunkSource
		for (col in columns) {
			if (System.nanoTime() >= deadlineNs) break
			val dx = col.x.toDouble() + 0.5 - blast.center[0]
			val dz = col.z.toDouble() + 0.5 - blast.center[2]
			val chance = (1.15 - sqrt(dx * dx + dz * dz) / radius).coerceIn(0.0, 1.0)
			if (BlastMath.unit(BlastMath.mix(Int3(col.x, 0, col.z), 911uL), 0uL) >= chance) continue
			val chunk = chunkSource.getChunkNow(col.x shr 4, col.z shr 4) ?: continue
			recordColumnBaseline(level, chunk, col.x, col.z)
			val lx = col.x and 15
			val lz = col.z and 15
			val minY = chunk.minY
			val maxY = chunk.maxY
			val sections = chunk.sections
			val look: (Int3) -> String = { p ->
				if (p.y !in minY..maxY) "" else WorldOps.blockName(sections[chunk.getSectionIndex(p.y)].getBlockState(lx, p.y and 15, lz))
			}
			val found = BlastMath.scorchTarget(col.x, col.z, ground + 4, ground - depth, look)
			var changed = 0
			val wasEmpty = if (found.plants.isNotEmpty() || found.soil != null) BooleanArray(sections.size) { sections[it].hasOnlyAir() } else null
			for (plant in found.plants) {
				if (plant.y !in minY..maxY) continue
				val st = sections[chunk.getSectionIndex(plant.y)].getBlockState(lx, plant.y and 15, lz)
				WorldOps.writeSectionBlock(level, chunk, plant.x, plant.y, plant.z, air, st, mutablePos)
				changed++
			}
			found.soil?.let { (soilPos, charredName) ->
				if (soilPos.y in minY..maxY) {
					WorldOps.stateOf(charredName)?.let { state ->
						val st = sections[chunk.getSectionIndex(soilPos.y)].getBlockState(lx, soilPos.y and 15, lz)
						WorldOps.writeSectionBlock(level, chunk, soilPos.x, soilPos.y, soilPos.z, state, st, mutablePos)
						changed++
					}
				}
			}
			if (changed > 0 && wasEmpty != null) WorldOps.finishChunkSectionBatch(level, chunk, wasEmpty)
		}
	}

	fun ejecta(
		level: ServerLevel,
		blast: BlastState,
		from: Double,
		to: Double,
		maxCount: Int = BlastConstants.EJECTA_PER_TICK,
	): List<Impact> {
		val impacts = mutableListOf<Impact>()
		if (maxCount <= 0) return impacts
		val tuning = BlastConfig.get()
		if (tuning.debrisPercent <= 0) return impacts
		val columns = BlastMath.ringColumns(blast.center, from, to)
		if (columns.isEmpty()) return impacts
		val step = max(columns.size / maxCount, 1)
		val base = blast.origin()
		val ground = floor(base[1]).toInt() - 1
		val strength = Math.pow(max(blast.yieldTnt, 1.0f).toDouble(), 1.0 / 6.0)
		val maxSpeed = tuning.maxThrowSpeed
		val maxRim = BlastMath.maxSingleRimHeight(BlastMath.craterRadius(blast.yieldTnt, tuning, blast.profile))
		var count = 0
		var idx = 0
		while (idx < columns.size && count < maxCount) {
			val col = columns[idx]
			val st = WorldOps.blockState(level, col.x, ground, col.z)
			if (st != null && !st.isAir) {
				val name = WorldOps.blockName(st)
				val allowEjecta = !BlastMath.isFoliage(name) &&
					(if (blast.buried) BlastMath.isDebris(name) else BlastMath.isLightBlock(name))
				if (allowEjecta) {
					val bakedState = BlastMath.baked(name)?.let { WorldOps.stateOf(it) }
					if (bakedState != null) {
						recordBaselineIfAbsent(level, col.x, col.z)
						val seed = BlastMath.mix(Int3(col.x, ground, col.z), blast.id.toULong())
						val fx = col.x.toDouble() + 0.5
						val fy = ground.toDouble() + 1.2
						val fz = col.z.toDouble() + 0.5
						val out = BlastMath.throwVec(
							blast.center,
							doubleArrayOf(fx, fy, fz),
							0.7 * strength * (0.7 + 0.6 * BlastMath.unit(seed, 1uL))
						)
						val vx = out[0].coerceIn(-maxSpeed, maxSpeed)
						val vy = (out[1] + 0.4 + 0.5 * BlastMath.unit(seed, 2uL)).coerceIn(-maxSpeed, maxSpeed)
						val vz = out[2].coerceIn(-maxSpeed, maxSpeed)
						val predicted = BlastMath.predict(
							doubleArrayOf(fx, fy, fz),
							doubleArrayOf(vx, vy, vz),
							base[1],
							blast.ticks,
							blast.center,
							blast.yieldTnt,
							blast.profile
						)?.let(BlastMath::impactForLargeFallingBlock)
						var pending = predicted?.let { BlastEngine.reservePendingImpact(blast, it) }
						val spawned = if (pending != null) {
							if (WorldOps.spawnTrackedFallingBlock(
									level, bakedState, fx, fy, fz, vx, vy, vz,
								dropItem = false, hurts = true, blast = blast, pendingImpact = pending, maxSingleRim = maxRim
								)
							) {
								true
							} else {
								BlastEngine.cancelPendingImpact(blast.id, blast.dimension, pending)
								pending = null
								WorldOps.spawnFallingBlock(level, bakedState, fx, fy, fz, vx, vy, vz, dropItem = false, hurts = true, maxSingleRim = maxRim)
							}
						} else {
							WorldOps.spawnFallingBlock(level, bakedState, fx, fy, fz, vx, vy, vz, dropItem = false, hurts = true, maxSingleRim = maxRim)
						}
						if (spawned) {
							pending?.let { impacts.add(it) }
						}
						if (count % 3 == 0) {
							BlastEffects.onEjectaPuff(level, fx, fy, fz)
						}
					}
				} else if (st.fluidState.isEmpty && count % 2 == 0) {
					BlastEffects.onGroundDust(level, st, col.x + 0.5, ground.toDouble() + 1.0, col.z + 0.5, 1.3)
				}
			}
			count++
			idx += step
		}
		return impacts
	}

	private val RIM_PALETTE = arrayOf(
		Blocks.COARSE_DIRT.defaultBlockState(),
		Blocks.DIRT.defaultBlockState(),
		Blocks.GRAVEL.defaultBlockState(),
		Blocks.COBBLESTONE.defaultBlockState(),
	)

	private fun scorchRingColumn(
		level: ServerLevel,
		center: DoubleArray,
		blastId: ULong,
		radius: Double,
		x: Int,
		z: Int,
	): Int {
		val r = BlastMath.columnDistance(center, x, z)
		val chance = (1.0 - (r - radius) / (radius * 0.8)).coerceIn(0.0, 1.0)
		if (BlastMath.unit(BlastMath.mix(Int3(x, 9, z), blastId), 0uL) >= chance) return 0
		recordBaselineIfAbsent(level, x, z)
		val top = WorldOps.surfaceHeight(level, Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z) ?: return 0
		val air = Blocks.AIR.defaultBlockState()
		val coarseDirt = Blocks.COARSE_DIRT.defaultBlockState()
		var changed = 0
		for (y in top..top + 1) {
			val st = WorldOps.blockState(level, x, y, z) ?: continue
			if (!WorldOps.isIndestructible(st) && (st.`is`(BlockTags.REPLACEABLE) || st.`is`(BlockTags.FLOWERS))) {
				if (WorldOps.setBlockNoNotify(level, x, y, z, air)) changed++
			}
		}
		val groundState = WorldOps.blockState(level, x, top - 1, z) ?: return changed
		if (!WorldOps.isIndestructible(groundState) && groundState.`is`(BlockTags.DIRT)) {
			if (WorldOps.setBlockNoNotify(level, x, top - 1, z, coarseDirt)) changed++
		}
		return changed
	}

	private fun rimColumn(
		level: ServerLevel,
		center: DoubleArray,
		blastId: ULong,
		radius: Double,
		x: Int,
		z: Int,
	): Int {
		val maxRim = BlastMath.maxSingleRimHeight(radius)
		if (maxRim <= 0) return 0
		val dx = x.toDouble() + 0.5 - center[0]
		val dz = z.toDouble() + 0.5 - center[2]
		val seed = BlastMath.mix(Int3(x, 21, z), blastId)
		val raw = BlastMath.rimColumnRaw(dx, dz, radius, blastId)
		if (raw < 0.10) return 0
		val frac = raw - floor(raw)
		val height = floor(raw).toInt() + if (BlastMath.unit(seed, 3uL) < frac) 1 else 0
		if (height <= 0) return 0

		val base = WorldOps.surfaceHeight(level, Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z) ?: return 0
		var ground: Int? = null
		var surfaceName = ""
		for (y in (base - 1) downTo (base - BlastConstants.RIM_DEPTH)) {
			val st = WorldOps.blockState(level, x, y, z) ?: break
			val name = WorldOps.blockName(st)
			if (!BlastMath.standsOnGround(name)) {
				ground = y
				surfaceName = name
				break
			}
		}
		if (ground == null || BlastMath.isFluidOrIce(surfaceName)) return 0

		val baselineY = resolveRimBaseline(level, x, z, ground, surfaceName)
		val deposit = BlastMath.cappedRimDeposit(ground, baselineY, height, maxRim)
		if (deposit <= 0) return 0

		val rCap = BlastMath.unit(seed, 2uL)
		val cap = RIM_PALETTE[if (rCap < 0.60) 0 else if (rCap < 0.85) 1 else 2]
		val rFill = BlastMath.unit(seed, 1uL)
		val fill = RIM_PALETTE[if (rFill < 0.40) 1 else if (rFill < 0.70) 0 else if (rFill < 0.90) 2 else 3]

		var piled = 0
		for (dy in 1..deposit) {
			val y = ground + dy
			val existing = WorldOps.blockState(level, x, y, z) ?: continue
			val canOverwrite = !WorldOps.isIndestructible(existing) && (
				existing.`is`(BlockTags.AIR) ||
					existing.`is`(BlockTags.LOGS) ||
					existing.`is`(BlockTags.LEAVES) ||
					existing.`is`(BlockTags.REPLACEABLE)
				)
			if (canOverwrite) {
				val target = if (dy == deposit) cap else fill
				if (WorldOps.setBlockNoNotify(level, x, y, z, target)) piled++
			}
		}
		return piled
	}

	private data class TornColumn(
		val top: Int,
		val low: Int,
		val high: Int,
		val push: Double,
		val seed: ULong,
		val covers: List<Cover>,
		val states: List<BlockState?>,
		val names: List<String>,
	)

	private fun liftClearColumn(
		level: ServerLevel,
		center: DoubleArray,
		blastId: ULong,
		yieldTnt: Float,
		size: Float,
		tuning: Tuning,
		x: Int,
		z: Int,
		buried: Boolean = false,
		depth: Int = BlastConstants.LIFT_DEPTH,
		profile: BlastProfile = BlastProfile.STANDARD,
	): Int {
		val r = BlastMath.columnDistance(center, x, z)
		val (_, basePush) = BlastMath.shockEffect(r, yieldTnt, size, tuning, profile) ?: return 0
		val seed = BlastMath.mix(Int3(x, 13, z), blastId)
		val push = basePush * (0.75 + 0.5 * BlastMath.unit(seed, 0uL))
		if (push < BlastConstants.LIFT_PUSH) return 0

		val chunk = level.chunkSource.getChunkNow(x shr 4, z shr 4) ?: return 0
		val lx = x and 15
		val lz = z and 15
		val top = chunk.getHeight(Heightmap.Types.WORLD_SURFACE, lx, lz) + 1
		val bottom = top - depth
		val minY = chunk.minY
		val maxY = chunk.maxY
		val highestSec = chunk.highestFilledSectionIndex
		val highestFilledY = if (highestSec < 0) minY - 1 else (chunk.getSectionYFromSectionIndex(highestSec) shl 4) + 15
		val sections = chunk.sections

		var tornLow = 0
		var tornHigh = Int.MIN_VALUE
		for (y in (top - 1) downTo bottom) {
			if (y !in minY..maxY) break
			if (y > highestFilledY) continue
			val st = sections[chunk.getSectionIndex(y)].getBlockState(lx, y and 15, lz)
			if (WorldOps.isIndestructible(st)) break
			val cover = WorldOps.coverOf(st)
			when (cover.kind) {
				CoverKind.AIR -> {}
				CoverKind.FLUID, CoverKind.HARD -> break
				CoverKind.BREAKS -> {
					if (cover.breakTier == BlastConstants.SOIL && !buried) break
					if (push >= tuning.breaksAt[cover.breakTier]) {
						if (tornHigh == Int.MIN_VALUE) tornHigh = y
						tornLow = y
						if (cover.breakTier == BlastConstants.SOIL) break
					} else {
						break
					}
				}
			}
		}
		if (tornHigh == Int.MIN_VALUE) return 0
		recordColumnBaseline(level, chunk, x, z)
		val air = Blocks.AIR.defaultBlockState()
		for (y in tornLow..tornHigh) {
			WorldOps.setBlockNoNotify(level, x, y, z, air)
		}
		return tornHigh - tornLow + 1
	}

	private fun igniteColumn(
		level: ServerLevel,
		center: DoubleArray,
		blastId: ULong,
		reach: Double,
		x: Int,
		z: Int,
	): Pair<Int, Int> {
		if (BlastMath.columnDistance(center, x, z) > reach) return 0 to 0
		if (BlastMath.unit(BlastMath.mix(Int3(x, 41, z), blastId), 0uL) >= ScorchMath.fireChance(BlastMath.columnDistance(center, x, z), reach)) {
			return 0 to 0
		}
		val top = WorldOps.surfaceHeight(level, Heightmap.Types.WORLD_SURFACE, x, z) ?: return 1 to 0
		val st = WorldOps.blockState(level, x, top, z) ?: return 1 to 0
		val lit = if (st.isAir && WorldOps.setBlockLoadSafe(level, x, top, z, Blocks.FIRE.defaultBlockState())) 1 else 0
		return 1 to lit
	}

	/**
	 * Live crater ring. Claude M18: columns are grouped per chunk and written straight into the chunk
	 * sections (as the deferred carveChunk does), with one heightmap/light refresh per chunk and a
	 * per-block client notification. level.setBlock per block (light check, heightmaps, block-entity and
	 * POI bookkeeping for every one of ~160k blocks a tick) cost 100-370 ms a tick on a 100k blast.
	 */
	fun carve(level: ServerLevel, dimension: String, blast: BlastState, from: Double, to: Double) {
		val radius = BlastMath.craterRadius(blast.yieldTnt, BlastConfig.get(), blast.profile)
		val floorY = BlastMath.craterFloor(dimension)
		val blastId = blast.id.toULong()
		val fused = blast.yieldTnt >= BlastConstants.GLASS_YIELD
		val center = blast.center
		val byChunk = LinkedHashMap<Long, ColBuf>()
		val chunkSource = level.chunkSource
		BlastMath.forEachRingColumn(center, from, to) { x, z ->
			val cx = x shr 4
			val cz = z shr 4
			val chunkKey = ChunkPos.pack(cx, cz)
			if (chunkSource.getChunkNow(cx, cz) == null) {
				noteMissed(level, blast, chunkKey, DeferredBlastMath.PASS_CARVE, from)
			} else if (!skipsMissed(blast, chunkKey, DeferredBlastMath.PASS_CARVE)) {
				byChunk.getOrPut(chunkKey) { ColBuf() }.add(x, z)
			}
		}
		var dugBlocks = 0
		var bakedBlocks = 0
		val air = Blocks.AIR.defaultBlockState()
		val magma = Blocks.MAGMA_BLOCK.defaultBlockState()
		val obsidian = Blocks.OBSIDIAN.defaultBlockState()
		val mutablePos = BlockPos.MutableBlockPos()
		for ((chunkKey, cols) in byChunk) {
			val chunk = chunkSource.getChunkNow(ChunkPos.getX(chunkKey), ChunkPos.getZ(chunkKey)) ?: continue
			val sections = chunk.sections
			val wasEmpty = BooleanArray(sections.size) { sections[it].hasOnlyAir() }
			val minY = chunk.minY
			val maxY = chunk.maxY
			val highestSec = chunk.highestFilledSectionIndex
			val highestFilledY = if (highestSec < 0) minY - 1 else (chunk.getSectionYFromSectionIndex(highestSec) shl 4) + 15
			var changedHere = 0

			for (ci in 0 until cols.count) {
				val x = cols.x(ci)
				val z = cols.z(ci)
				val lx = x and 15
				val lz = z and 15
				val r = BlastMath.columnDistance(center, x, z)
				val rough = BlastMath.unit(BlastMath.mix(Int3(x, 7, z), blastId), 0uL)
				val (low, high) = BlastMath.craterSpan(r, radius, center[1], rough, floorY) ?: continue
				recordColumnBaseline(level, chunk, x, z)

				var colClearedLo = Int.MAX_VALUE
				var colClearedHi = Int.MIN_VALUE
				val airburstFloor = if (blast.airburst) {
					BlastMath.airburstSurfaceFloor(minY, chunk.getHeight(Heightmap.Types.WORLD_SURFACE, lx, lz))
				} else {
					minY
				}
				val carveLow = max(low, airburstFloor)
				val carveHigh = min(high, highestFilledY)
				if (carveLow <= carveHigh) {
					for (secIdx in chunk.getSectionIndex(carveLow)..chunk.getSectionIndex(carveHigh)) {
						val sec = sections[secIdx]
						if (sec.hasOnlyAir()) continue
						val secMinY = chunk.getSectionYFromSectionIndex(secIdx) shl 4
						for (y in max(carveLow, secMinY)..min(carveHigh, secMinY + 15)) {
							val old = sec.getBlockState(lx, y and 15, lz)
							if (old.isAir || WorldOps.isIndestructible(old)) continue
							WorldOps.writeSectionBlockRaw(level, chunk, x, y, z, air, old, mutablePos)
							changedHere++
							dugBlocks++
							if (y < colClearedLo) colClearedLo = y
							if (y > colClearedHi) colClearedHi = y
						}
					}
				}

				val melt = BlastMath.unit(BlastMath.mix(Int3(x, 8, z), blastId), 0uL)
				val core = when {
					r >= radius * 0.3 -> null
					melt < ScorchMath.magmaChance(r, radius) -> magma
					fused && melt < 0.5 -> obsidian
					else -> null
				}
				if (core != null && (low - 1) in airburstFloor..maxY) {
					val secIdx = chunk.getSectionIndex(low - 1)
					val belowState = sections[secIdx].getBlockState(lx, (low - 1) and 15, lz)
					if (!WorldOps.isIndestructible(belowState) && belowState.`is`(BlockTags.BASE_STONE_OVERWORLD)) {
						WorldOps.writeSectionBlockRaw(level, chunk, x, low - 1, z, core, belowState, mutablePos)
						changedHere++
					}
				}
				for (y in max(low - 2, airburstFloor)..min(low - 1, maxY)) {
					val secIdx = chunk.getSectionIndex(y)
					val st = sections[secIdx].getBlockState(lx, y and 15, lz)
					if (st.isAir || WorldOps.isIndestructible(st)) continue
					val turned = WorldOps.heatResult(st) ?: continue
					if (turned != st) {
						WorldOps.writeSectionBlockRaw(level, chunk, x, y, z, turned, st, mutablePos)
						changedHere++
						bakedBlocks++
						if (turned.isAir) {
							if (y < colClearedLo) colClearedLo = y
							if (y > colClearedHi) colClearedHi = y
						}
					}
				}
				if (colClearedLo <= colClearedHi) {
					WorldOps.refreshColumnHeightmapsCleared(chunk, lx, lz, colClearedLo, colClearedHi)
					// Houses on the crater's edge lose the ground under them.
					if (r >= radius * 0.7) StructuralCollapse.noteClearedColumn(level, x, z, colClearedLo, colClearedHi)
				}
			}
			if (changedHere > 0) WorldOps.finishChunkSectionBatch(level, chunk, wasEmpty)
		}
		if (dugBlocks > 0 || bakedBlocks > 0) {
			WorldOps.debug { "carve ${from.toInt()}..${to.toInt()}: dug=$dugBlocks baked=$bakedBlocks chunks=${byChunk.size}" }
		}
	}

	fun scorchRing(level: ServerLevel, blast: BlastState, from: Double, to: Double) {
		val radius = BlastMath.craterRadius(blast.yieldTnt, BlastConfig.get(), blast.profile)
		val blastId = blast.id.toULong()
		val byChunk = LinkedHashMap<Long, ColBuf>()
		val chunkSource = level.chunkSource
		BlastMath.forEachRingColumn(blast.center, from, to) { x, z ->
			val cx = x shr 4
			val cz = z shr 4
			val chunkKey = ChunkPos.pack(cx, cz)
			if (chunkSource.getChunkNow(cx, cz) == null) {
				noteMissed(level, blast, chunkKey, DeferredBlastMath.PASS_SCORCH, from)
			} else if (!skipsMissed(blast, chunkKey, DeferredBlastMath.PASS_SCORCH)) {
				byChunk.getOrPut(chunkKey) { ColBuf() }.add(x, z)
			}
		}
		if (byChunk.isEmpty()) return

		val air = Blocks.AIR.defaultBlockState()
		val coarseDirt = Blocks.COARSE_DIRT.defaultBlockState()
		val mutablePos = BlockPos.MutableBlockPos()
		for ((chunkKey, cols) in byChunk) {
			val chunk = chunkSource.getChunkNow(ChunkPos.getX(chunkKey), ChunkPos.getZ(chunkKey)) ?: continue
			val sections = chunk.sections
			val wasEmpty = BooleanArray(sections.size) { sections[it].hasOnlyAir() }
			val minY = chunk.minY
			val maxY = chunk.maxY
			var changedHere = 0

			for (ci in 0 until cols.count) {
				val x = cols.x(ci)
				val z = cols.z(ci)
				val r = BlastMath.columnDistance(blast.center, x, z)
				val chance = (1.0 - (r - radius) / (radius * 0.8)).coerceIn(0.0, 1.0)
				if (BlastMath.unit(BlastMath.mix(Int3(x, 9, z), blastId), 0uL) >= chance) continue
				recordColumnBaseline(level, chunk, x, z)
				val lx = x and 15
				val lz = z and 15
				val top = chunk.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, lx, lz) + 1
				for (y in top..top + 1) {
					if (y !in minY..maxY) continue
					val st = sections[chunk.getSectionIndex(y)].getBlockState(lx, y and 15, lz)
					if (!WorldOps.isIndestructible(st) && (st.`is`(BlockTags.REPLACEABLE) || st.`is`(BlockTags.FLOWERS))) {
						WorldOps.writeSectionBlock(level, chunk, x, y, z, air, st, mutablePos)
						changedHere++
					}
				}
				val groundY = top - 1
				if (groundY in minY..maxY) {
					val groundState = sections[chunk.getSectionIndex(groundY)].getBlockState(lx, groundY and 15, lz)
					if (!WorldOps.isIndestructible(groundState) && groundState.`is`(BlockTags.DIRT)) {
						WorldOps.writeSectionBlock(level, chunk, x, groundY, z, coarseDirt, groundState, mutablePos)
						changedHere++
					}
				}
			}
			if (changedHere > 0) WorldOps.finishChunkSectionBatch(level, chunk, wasEmpty)
		}
	}

	fun rim(level: ServerLevel, blast: BlastState, from: Double, to: Double) {
		val radius = BlastMath.craterRadius(blast.yieldTnt, BlastConfig.get(), blast.profile)
		val maxRim = BlastMath.maxSingleRimHeight(radius)
		if (maxRim <= 0) return
		val blastId = blast.id.toULong()
		val byChunk = LinkedHashMap<Long, ColBuf>()
		val chunkSource = level.chunkSource
		BlastMath.forEachRingColumn(blast.center, from, to) { x, z ->
			val cx = x shr 4
			val cz = z shr 4
			val chunkKey = ChunkPos.pack(cx, cz)
			if (chunkSource.getChunkNow(cx, cz) == null) {
				noteMissed(level, blast, chunkKey, DeferredBlastMath.PASS_RIM, from)
			} else if (!skipsMissed(blast, chunkKey, DeferredBlastMath.PASS_RIM)) {
				byChunk.getOrPut(chunkKey) { ColBuf() }.add(x, z)
			}
		}
		if (byChunk.isEmpty()) return

		var piled = 0
		val mutablePos = BlockPos.MutableBlockPos()
		for ((chunkKey, cols) in byChunk) {
			val chunk = chunkSource.getChunkNow(ChunkPos.getX(chunkKey), ChunkPos.getZ(chunkKey)) ?: continue
			val sections = chunk.sections
			val wasEmpty = BooleanArray(sections.size) { sections[it].hasOnlyAir() }
			val minY = chunk.minY
			val maxY = chunk.maxY
			var changedHere = 0

			for (ci in 0 until cols.count) {
				val x = cols.x(ci)
				val z = cols.z(ci)
				val dx = x.toDouble() + 0.5 - blast.center[0]
				val dz = z.toDouble() + 0.5 - blast.center[2]
				val seed = BlastMath.mix(Int3(x, 21, z), blastId)
				val raw = BlastMath.rimColumnRaw(dx, dz, radius, blastId)
				if (raw < 0.10) continue
				val frac = raw - floor(raw)
				val height = floor(raw).toInt() + if (BlastMath.unit(seed, 3uL) < frac) 1 else 0
				if (height <= 0) continue

				val lx = x and 15
				val lz = z and 15
				val base = chunk.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, lx, lz) + 1
				var ground: Int? = null
				var surfaceName = ""
				val scanLow = max(minY, base - BlastConstants.RIM_DEPTH)
				for (y in (base - 1) downTo scanLow) {
					if (y > maxY) continue
					val st = sections[chunk.getSectionIndex(y)].getBlockState(lx, y and 15, lz)
					val name = WorldOps.blockName(st)
					if (!BlastMath.standsOnGround(name)) {
						ground = y
						surfaceName = name
						break
					}
				}
				if (ground == null || BlastMath.isFluidOrIce(surfaceName)) continue

				val baselineY = resolveRimBaseline(level, chunk, x, z, ground, surfaceName)
				val deposit = BlastMath.cappedRimDeposit(ground, baselineY, height, maxRim)
				if (deposit <= 0) continue

				val rCap = BlastMath.unit(seed, 2uL)
				val cap = RIM_PALETTE[if (rCap < 0.60) 0 else if (rCap < 0.85) 1 else 2]
				val rFill = BlastMath.unit(seed, 1uL)
				val fill = RIM_PALETTE[if (rFill < 0.40) 1 else if (rFill < 0.70) 0 else if (rFill < 0.90) 2 else 3]

				var topPlacedY = Int.MIN_VALUE
				var topPlacedState: BlockState? = null
				for (dy in 1..deposit) {
					val y = ground + dy
					if (y !in minY..maxY) continue
					val existing = sections[chunk.getSectionIndex(y)].getBlockState(lx, y and 15, lz)
					val canOverwrite = !WorldOps.isIndestructible(existing) && (
						existing.`is`(BlockTags.AIR) ||
							existing.`is`(BlockTags.LOGS) ||
							existing.`is`(BlockTags.LEAVES) ||
							existing.`is`(BlockTags.REPLACEABLE)
						)
					if (canOverwrite) {
						val target = if (dy == deposit) cap else fill
						WorldOps.writeSectionBlockRaw(level, chunk, x, y, z, target, existing, mutablePos)
						changedHere++
						piled++
						topPlacedY = y
						topPlacedState = target
					}
				}
				if (topPlacedState != null) {
					WorldOps.updateChunkHeightmaps(chunk, lx, topPlacedY, lz, topPlacedState)
				}
			}
			if (changedHere > 0) WorldOps.finishChunkSectionBatch(level, chunk, wasEmpty)
		}
		if (piled > 0) {
			WorldOps.debug { "rim ${from.toInt()}..${to.toInt()}: $piled blocks piled" }
		}
	}

	fun slump(level: ServerLevel, blast: BlastState, maxTries: Int = Int.MAX_VALUE, deadlineNs: Long = Long.MAX_VALUE): Int {
		if (maxTries <= 0 || System.nanoTime() >= deadlineNs) return 0
		val radius = BlastMath.craterRadius(blast.yieldTnt, BlastConfig.get(), blast.profile)
		val maxRim = BlastMath.maxSingleRimHeight(radius)
		val tries = min(maxTries, min(BlastConstants.SLUMP_TRIES + (radius / 10.0).toInt(), 24))
		val cx = blast.center[0]
		val cz = blast.center[2]
		val air = Blocks.AIR.defaultBlockState()
		var slid = 0
		var done = 0
		for (k in 0 until tries) {
			if (System.nanoTime() >= deadlineNs) break
			done++
			val seed = BlastMath.mix(Int3(blast.ticks, k, 31), blast.id.toULong())
			val angle = BlastMath.unit(seed, 0uL) * (2.0 * PI)
			val r = radius * (0.80 + 0.32 * BlastMath.unit(seed, 1uL))
			val dx = cos(angle)
			val dz = sin(angle)
			val x = floor(cx + dx * r).toInt()
			val z = floor(cz + dz * r).toInt()
			val ix = floor(cx + dx * (r - 2.0)).toInt()
			val iz = floor(cz + dz * (r - 2.0)).toInt()
			val top = WorldOps.surfaceHeight(level, Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z) ?: continue
			val inner = WorldOps.surfaceHeight(level, Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, ix, iz) ?: continue
			if (top - inner < 3) continue
			for (y in intArrayOf(top - 1, top - 2)) {
				val origState = WorldOps.blockState(level, x, y, z) ?: break
				val name = WorldOps.blockName(origState)
				if (!BlastMath.isDebris(name)) break
				val bakedState = BlastMath.baked(name)?.let { WorldOps.stateOf(it) } ?: break
				recordBaselineIfAbsent(level, x, z)
				if (!WorldOps.setBlockLoadSafe(level, x, y, z, air)) break
				val bSeed = BlastMath.mix(Int3(x, y, z), blast.id.toULong() xor 0x51uL)
				val push = 0.12 + 0.15 * BlastMath.unit(bSeed, 0uL)
				val spawned = WorldOps.spawnFallingBlock(
					level,
					bakedState,
					x.toDouble() + 0.5,
					y.toDouble(),
					z.toDouble() + 0.5,
					-dx * push,
					0.05,
					-dz * push,
					dropItem = false,
					hurts = true,
					maxSingleRim = maxRim,
				)
				if (!spawned) {
					WorldOps.setBlockLoadSafe(level, x, y, z, origState)
					break
				}
				slid++
			}
			BlastEffects.onCraterSlumpPuff(level, x, top, z)
		}
		if (slid > 0) {
			WorldOps.debug { "slump: $slid blocks slid" }
		}
		return done
	}

	private data class FlyingCandidate(
		val wanted: Double,
		val pos: Int3,
		val state: BlockState,
		val push: Double,
	)

	fun lift(
		level: ServerLevel,
		viewers: List<DoubleArray>,
		blast: BlastState,
		from: Double,
		to: Double,
	): List<Impact> {
		val impacts = mutableListOf<Impact>()
		val chunkSource = level.chunkSource
		val byChunk = LinkedHashMap<Long, ColBuf>()
		BlastMath.forEachRingColumn(blast.center, from, to) { x, z ->
			val cx = x shr 4
			val cz = z shr 4
			val chunkKey = ChunkPos.pack(cx, cz)
			if (chunkSource.getChunkNow(cx, cz) == null) {
				noteMissed(level, blast, chunkKey, DeferredBlastMath.PASS_LIFT, from)
			} else if (!skipsMissed(blast, chunkKey, DeferredBlastMath.PASS_LIFT)) {
				byChunk.getOrPut(chunkKey) { ColBuf() }.add(x, z)
			}
		}
		if (byChunk.isEmpty()) return impacts

		val baseY = blast.origin()[1]
		val blastId = blast.id.toULong()
		val tuning = BlastConfig.get()
		val flying = mutableListOf<FlyingCandidate>()
		val air = Blocks.AIR.defaultBlockState()
		val covers = Array(BlastConstants.LIFT_DEPTH) { Cover.HARD }
		val states = arrayOfNulls<BlockState>(BlastConstants.LIFT_DEPTH)
		val mutablePos = BlockPos.MutableBlockPos()

		fun nearestDist(x: Double, z: Double): Double {
			var best = Double.POSITIVE_INFINITY
			for (w in viewers) {
				val dx = w[0] - x
				val dz = w[2] - z
				val d = sqrt(dx * dx + dz * dz)
				if (d < best) best = d
			}
			return best
		}

		var dustPuffs = 0
		for ((chunkKey, cols) in byChunk) {
			val chunk = chunkSource.getChunkNow(ChunkPos.getX(chunkKey), ChunkPos.getZ(chunkKey)) ?: continue
			val sections = chunk.sections
			val wasEmpty = BooleanArray(sections.size) { sections[it].hasOnlyAir() }
			val minY = chunk.minY
			val maxY = chunk.maxY
			val highestSec = chunk.highestFilledSectionIndex
			val highestFilledY = if (highestSec < 0) minY - 1 else (chunk.getSectionYFromSectionIndex(highestSec) shl 4) + 15
			var changedHere = 0

			for (ci in 0 until cols.count) {
				val x = cols.x(ci)
				val z = cols.z(ci)
				val lx = x and 15
				val lz = z and 15
				val r = BlastMath.columnDistance(blast.center, x, z)
				val (_, basePush) = BlastMath.shockEffect(
					r,
					blast.yieldTnt,
					BlastMath.shockSize(blast.size, blast.shock),
					tuning,
					blast.profile,
				) ?: continue
				val seed = BlastMath.mix(Int3(x, 13, z), blastId)
				val shade = blast.shadow?.let { it.factor(x, chunk.getHeight(Heightmap.Types.WORLD_SURFACE, lx, lz), z) } ?: 1.0
				val push = basePush * (0.75 + 0.5 * BlastMath.unit(seed, 0uL)) * shade
				val near = nearestDist(x.toDouble() + 0.5, z.toDouble() + 0.5)
				if (push < BlastConstants.LIFT_PUSH) {
					if (near <= 96.0 && dustPuffs < BlastConstants.LIFT_PUFFS &&
						((x * 73856093 xor z * 19349663 xor blast.ticks) and 7) == 0
					) {
						val groundY = chunk.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, lx, lz)
						if (groundY in minY..maxY) {
							val groundSt = sections[chunk.getSectionIndex(groundY)].getBlockState(lx, groundY and 15, lz)
							if (!groundSt.isAir && groundSt.fluidState.isEmpty) {
								val intensity = (1.6 - r / max(to, 8.0)).coerceIn(0.6, 1.5)
								BlastEffects.onGroundDust(level, groundSt, x + 0.5, groundY.toDouble(), z + 0.5, intensity)
								dustPuffs++
							}
						}
					}
					continue
				}

				val top = chunk.getHeight(Heightmap.Types.WORLD_SURFACE, lx, lz) + 1
				val liftDepth = BlastMath.liftDepth(blast.airburst, blast.noCrater)
				val bottom = top - liftDepth
				// Top-down early-stop: halt at the first resisting block within this blast's lift depth.
				var low = 0
				var high = Int.MIN_VALUE
				for (idx in (liftDepth - 1) downTo 0) {
					val y = bottom + idx
					if (y !in minY..maxY) break
					if (y > highestFilledY) {
						states[idx] = air
						covers[idx] = Cover.AIR
						continue
					}
					val st = sections[chunk.getSectionIndex(y)].getBlockState(lx, y and 15, lz)
					if (WorldOps.isIndestructible(st)) break
					val cover = WorldOps.coverOf(st)
					states[idx] = st
					covers[idx] = cover
					when (cover.kind) {
						CoverKind.AIR -> {}
						CoverKind.FLUID, CoverKind.HARD -> break
						CoverKind.BREAKS -> {
							if (cover.breakTier == BlastConstants.SOIL && !blast.buried) break
							if (push >= tuning.breaksAt[cover.breakTier]) {
								if (high == Int.MIN_VALUE) high = y
								low = y
								if (cover.breakTier == BlastConstants.SOIL) break
							} else {
								break
							}
						}
					}
				}
				if (high == Int.MIN_VALUE) {
					if (near <= 96.0 && dustPuffs < BlastConstants.LIFT_PUFFS &&
						((x * 73856093 xor z * 19349663 xor blast.ticks) and 7) == 0
					) {
						val groundY = chunk.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, lx, lz)
						if (groundY in minY..maxY) {
							val groundSt = sections[chunk.getSectionIndex(groundY)].getBlockState(lx, groundY and 15, lz)
							if (!groundSt.isAir && groundSt.fluidState.isEmpty) {
								val intensity = (1.6 - r / max(to, 8.0)).coerceIn(0.6, 1.5)
								BlastEffects.onGroundDust(level, groundSt, x + 0.5, groundY.toDouble(), z + 0.5, intensity)
								dustPuffs++
							}
						}
					}
					continue
				}

				recordColumnBaseline(level, chunk, x, z)
				for (y in low..high) {
					if (y !in minY..maxY) continue
					val idx = y - bottom
					val old = states[idx] ?: continue
					if (old.isAir || WorldOps.isIndestructible(old)) continue
					WorldOps.writeSectionBlockRaw(level, chunk, x, y, z, air, old, mutablePos)
					changedHere++
				}
				WorldOps.refreshColumnHeightmapsCleared(chunk, lx, lz, low, high)
				StructuralCollapse.noteClearedColumn(level, x, z, low, high)

				if (near > BlastConstants.SEEN_FLYING) continue

				var lastY: Int? = null
				for (y in intArrayOf(high, (high + low) / 2, low)) {
					if (y == lastY) continue
					lastY = y
					val idx = y - bottom
					if (idx !in covers.indices) continue
					if (covers[idx].kind == CoverKind.AIR) continue
					val st = states[idx] ?: continue
					val name = WorldOps.blockName(st)
					val allowFly = if (BlastMath.isFoliage(name)) {
						false
					} else if (blast.buried) {
						BlastMath.mayFly(name) &&
							(BlastMath.isLightBlock(name) || covers[idx].breakTier == BlastConstants.SOIL)
					} else {
						BlastMath.isLightBlock(name)
					}
					if (allowFly) {
						val wanted = near + 24.0 * BlastMath.unit(seed, 2uL + (y - low).toULong())
						flying.add(FlyingCandidate(wanted, Int3(x, y, z), st.block.defaultBlockState(), push))
					} else if (dustPuffs < BlastConstants.LIFT_PUFFS && near <= 96.0) {
						BlastEffects.onGroundDust(level, st, x + 0.5, y.toDouble(), z + 0.5, 1.0)
						dustPuffs++
					}
				}
			}
			if (changedHere > 0) WorldOps.finishChunkSectionBatch(level, chunk, wasEmpty)
		}

		if (flying.isEmpty()) return impacts
		flying.sortBy { it.wanted }
		val maxThrows = tuning.liftThrows
		val maxSpeed = tuning.maxThrowSpeed
		val maxRim = BlastMath.maxSingleRimHeight(BlastMath.craterRadius(blast.yieldTnt, tuning, blast.profile))
		var thrown = 0
		var refused = 0
		var puffs = 0
		for (cand in flying) {
			if ((thrown >= maxThrows || refused >= 8) &&
				(puffs >= BlastConstants.LIFT_PUFFS || cand.wanted > 48.0)
			) {
				break
			}
			val ax = cand.pos.x.toDouble() + 0.5
			val ay = cand.pos.y.toDouble()
			val az = cand.pos.z.toDouble() + 0.5
			val seed = BlastMath.mix(cand.pos, blast.id.toULong() xor 0x5157uL)
			if (thrown < maxThrows && refused < 8) {
				val out = BlastMath.throwVec(
					blast.center,
					doubleArrayOf(ax, ay, az),
					min(cand.push, maxSpeed) * (0.6 + 0.6 * BlastMath.unit(seed, 0uL))
				)
				val vx = out[0].coerceIn(-maxSpeed, maxSpeed)
				val vy = (out[1] + 0.25 + 0.45 * BlastMath.unit(seed, 1uL)).coerceIn(-maxSpeed, maxSpeed)
				val vz = out[2].coerceIn(-maxSpeed, maxSpeed)
				val predicted = if ((thrown + 1) % 2 == 0) {
					BlastMath.predict(
						doubleArrayOf(ax, ay, az),
						doubleArrayOf(vx, vy, vz),
						baseY,
						blast.ticks,
						blast.center,
						blast.yieldTnt,
						blast.profile
					)?.let(BlastMath::impactForLargeFallingBlock)
				} else null
				var pending = predicted?.let { BlastEngine.reservePendingImpact(blast, it) }
				val spawned = if (pending != null) {
					if (WorldOps.spawnTrackedFallingBlock(
							level, cand.state, ax, ay, az, vx, vy, vz,
							dropItem = false, hurts = false, blast = blast, pendingImpact = pending, maxSingleRim = maxRim
						)
					) {
						true
					} else {
						BlastEngine.cancelPendingImpact(blast.id, blast.dimension, pending)
						pending = null
						WorldOps.spawnFallingBlock(level, cand.state, ax, ay, az, vx, vy, vz, dropItem = false, hurts = false, maxSingleRim = maxRim)
					}
				} else {
					WorldOps.spawnFallingBlock(level, cand.state, ax, ay, az, vx, vy, vz, dropItem = false, hurts = false, maxSingleRim = maxRim)
				}
				if (spawned) {
					thrown++
					refused = 0
					pending?.let { impacts.add(it) }
				} else {
					refused++
				}
			}
			if (puffs < BlastConstants.LIFT_PUFFS && cand.wanted <= 48.0) {
				BlastEffects.onLiftCrumbs(level, cand.state, ax, ay, az)
				puffs++
			}
		}
		return impacts
	}

	/** Wood, leaves and the like on top of a column: what a firestorm turns into soot (not grass or flowers). */
	private fun isFuel(state: BlockState): Boolean = state.ignitedByLava() && !state.`is`(BlockTags.REPLACEABLE)

	fun ignite(level: ServerLevel, blast: BlastState, from: Double, to: Double, deadlineNs: Long = Long.MAX_VALUE) {
		if (!BlastMath.setsFire(blast.yieldTnt, BlastConfig.get(), blast.profile) || System.nanoTime() >= deadlineNs) return
		val reach = BlastMath.fireReach(blast.yieldTnt, BlastMath.shockSize(blast.size, blast.shock), BlastConfig.get(), blast.profile)
		val blastId = blast.id.toULong()
		val fireState = Blocks.FIRE.defaultBlockState()
		var tried = 0
		var lit = 0
		var fuel = 0.0
		val chunkSource = level.chunkSource
		val byChunk = LinkedHashMap<Long, ColBuf>()
		BlastMath.forEachRingColumn(blast.center, from, to) { x, z ->
			val cx = x shr 4
			val cz = z shr 4
			val chunkKey = ChunkPos.pack(cx, cz)
			if (chunkSource.getChunkNow(cx, cz) == null) {
				noteMissed(level, blast, chunkKey, DeferredBlastMath.PASS_IGNITE, from)
			} else if (!skipsMissed(blast, chunkKey, DeferredBlastMath.PASS_IGNITE)) {
				byChunk.getOrPut(chunkKey) { ColBuf() }.add(x, z)
			}
		}
		val mutablePos = BlockPos.MutableBlockPos()
		for ((chunkKey, cols) in byChunk) {
			if (System.nanoTime() >= deadlineNs) break
			val chunk = chunkSource.getChunkNow(ChunkPos.getX(chunkKey), ChunkPos.getZ(chunkKey)) ?: continue
			val sections = chunk.sections
			val wasEmpty = BooleanArray(sections.size) { sections[it].hasOnlyAir() }
			val minY = chunk.minY
			val maxY = chunk.maxY
			var changed = 0
			for (ci in 0 until cols.count) {
				if ((ci and 15) == 15 && System.nanoTime() >= deadlineNs) break
				val x = cols.x(ci)
				val z = cols.z(ci)
				if (BlastMath.columnDistance(blast.center, x, z) > reach) continue
				val chance = ScorchMath.fireChance(BlastMath.columnDistance(blast.center, x, z), reach)
				if (BlastMath.unit(BlastMath.mix(Int3(x, 41, z), blastId), 0uL) >= chance) continue
				tried++
				val lx = x and 15
				val lz = z and 15
				val top = chunk.getHeight(Heightmap.Types.WORLD_SURFACE, lx, lz) + 1
				if (top !in (minY + 1)..maxY) continue
				val st = sections[chunk.getSectionIndex(top)].getBlockState(lx, top and 15, lz)
				val below = sections[chunk.getSectionIndex(top - 1)].getBlockState(lx, (top - 1) and 15, lz)
				// Each sampled column stands for 1/chance columns of the disc: an unbiased count of the fuel.
				if (isFuel(below)) fuel += 1.0 / chance
				if (st.isAir && !below.isAir && below.fluidState.isEmpty) {
					mutablePos.set(x, top, z)
					WorldOps.writeSectionBlock(level, chunk, x, top, z, fireState, st, mutablePos)
					level.scheduleTick(mutablePos.immutable(), Blocks.FIRE, 30 + ((x * 73856093 xor z * 19349663) and 15))
					changed++
					lit++
				}
			}
			if (changed > 0) WorldOps.finishChunkSectionBatch(level, chunk, wasEmpty)
		}
		NuclearWinter.onFuel(level, fuel)
		if (tried > 0) {
			WorldOps.debug { "ignite ${from.toInt()}..${to.toInt()}: $tried tried, $lit lit" }
		}
	}

	fun carveChunk(level: ServerLevel, dimension: String, chunk: LevelChunk, record: DeferredBlastRecord): Int {
		if (record.noCrater) return 0
		val minX = chunk.pos.minBlockX
		val minZ = chunk.pos.minBlockZ
		val center = record.centerArray()
		val radius = record.radius()
		val maxR = radius * 1.1
		val floorY = BlastMath.craterFloor(dimension)
		val blastId = record.blastId.toULong()
		val fused = record.yieldTnt >= BlastConstants.GLASS_YIELD

		val sections = chunk.sections
		val wasEmpty = BooleanArray(sections.size) { sections[it].hasOnlyAir() }
		val minY = chunk.minY
		val maxY = chunk.maxY
		val highestSec = chunk.highestFilledSectionIndex
		val highestFilledY = if (highestSec < 0) minY - 1 else (chunk.getSectionYFromSectionIndex(highestSec) shl 4) + 15

		val air = Blocks.AIR.defaultBlockState()
		val magma = Blocks.MAGMA_BLOCK.defaultBlockState()
		val obsidian = Blocks.OBSIDIAN.defaultBlockState()
		val mutablePos = BlockPos.MutableBlockPos()
		var dugBlocks = 0
		var bakedBlocks = 0
		val done = record.doneBefore(chunk.pos.pack(), DeferredBlastMath.PASS_CARVE)

		for (lx in 0 until 16) {
			val x = minX + lx
			for (lz in 0 until 16) {
				val z = minZ + lz
				val r = BlastMath.columnDistance(center, x, z)
				if (r > maxR) continue
				if (done > 0.0 && r <= done) continue
				val rough = BlastMath.unit(BlastMath.mix(Int3(x, 7, z), blastId), 0uL)
				val (low, high) = BlastMath.craterSpan(r, radius, center[1], rough, floorY) ?: continue
				recordColumnBaseline(level, chunk, x, z)

				val airburstFloor = if (record.airburst) {
					BlastMath.airburstSurfaceFloor(minY, chunk.getHeight(Heightmap.Types.WORLD_SURFACE, lx, lz))
				} else {
					minY
				}
				val carveLow = max(low, airburstFloor)
				val carveHigh = min(high, highestFilledY)
				if (carveLow <= carveHigh) {
					val startSec = chunk.getSectionIndex(carveLow)
					val endSec = chunk.getSectionIndex(carveHigh)
					for (secIdx in startSec..endSec) {
						val sec = sections[secIdx]
						if (sec.hasOnlyAir()) continue
						val secMinY = chunk.getSectionYFromSectionIndex(secIdx) shl 4
						val y0 = max(carveLow, secMinY)
						val y1 = min(carveHigh, secMinY + 15)
						for (y in y0..y1) {
							val ly = y and 15
							val old = sec.getBlockState(lx, ly, lz)
							if (old.isAir || WorldOps.isIndestructible(old)) continue
							if (old.hasBlockEntity()) {
								chunk.removeBlockEntity(mutablePos.set(x, y, z))
							}
							sec.setBlockState(lx, ly, lz, air, false)
							dugBlocks++
						}
					}
				}

				val melt = BlastMath.unit(BlastMath.mix(Int3(x, 8, z), blastId), 0uL)
				val core = when {
					r >= radius * 0.3 -> null
					melt < ScorchMath.magmaChance(r, radius) -> magma
					fused && melt < 0.5 -> obsidian
					else -> null
				}
				if (core != null && (low - 1) in airburstFloor..maxY) {
					val sec = sections[chunk.getSectionIndex(low - 1)]
					val ly = (low - 1) and 15
					val belowState = sec.getBlockState(lx, ly, lz)
					if (!WorldOps.isIndestructible(belowState) && belowState.`is`(BlockTags.BASE_STONE_OVERWORLD)) {
						if (belowState.hasBlockEntity()) {
							chunk.removeBlockEntity(mutablePos.set(x, low - 1, z))
						}
						sec.setBlockState(lx, ly, lz, core, false)
						bakedBlocks++
					}
				}

				val bakeStart = max(low - 2, airburstFloor)
				val bakeEnd = min(low - 1, maxY)
				for (y in bakeStart..bakeEnd) {
					val sec = sections[chunk.getSectionIndex(y)]
					val ly = y and 15
					val st = sec.getBlockState(lx, ly, lz)
					if (st.isAir || WorldOps.isIndestructible(st)) continue
					val turned = WorldOps.heatResult(st) ?: continue
					if (turned != st) {
						if (st.hasBlockEntity()) {
							chunk.removeBlockEntity(mutablePos.set(x, y, z))
						}
						sec.setBlockState(lx, ly, lz, turned, false)
						bakedBlocks++
					}
				}
			}
		}

		if (dugBlocks > 0 || bakedBlocks > 0) {
			Heightmap.primeHeightmaps(
				chunk,
				EnumSet.of(
					Heightmap.Types.WORLD_SURFACE,
					Heightmap.Types.OCEAN_FLOOR,
					Heightmap.Types.MOTION_BLOCKING,
					Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
				)
			)
			WorldOps.finishChunkSectionBatch(level, chunk, wasEmpty)
		}
		return dugBlocks + bakedBlocks
	}

	fun scorchChunk(level: ServerLevel, record: DeferredBlastRecord, minX: Int, minZ: Int): Int {
		val chunk = level.chunkSource.getChunkNow(minX shr 4, minZ shr 4) ?: return 0
		val center = record.centerArray()
		val radius = record.radius()
		val minR = BlastMath.surfacePassStart(radius, record.noCrater)
		val maxR = BlastMath.scorchEnd(record.yieldTnt, record.tuning(), record.profile)
		val blastId = record.blastId.toULong()
		var changed = 0
		val done = record.doneBefore(chunk.pos.pack(), DeferredBlastMath.PASS_SCORCH)
		val sections = chunk.sections
		val wasEmpty = BooleanArray(sections.size) { sections[it].hasOnlyAir() }
		val minY = chunk.minY
		val maxY = chunk.maxY
		val air = Blocks.AIR.defaultBlockState()
		val coarseDirt = Blocks.COARSE_DIRT.defaultBlockState()
		val mutablePos = BlockPos.MutableBlockPos()
		for (lx in 0 until 16) {
			val x = minX + lx
			for (lz in 0 until 16) {
				val z = minZ + lz
				val r = BlastMath.columnDistance(center, x, z)
				if (r < minR || r > maxR) continue
				if (done > 0.0 && r <= done) continue
				val chance = (1.0 - (r - radius) / (radius * 0.8)).coerceIn(0.0, 1.0)
				if (BlastMath.unit(BlastMath.mix(Int3(x, 9, z), blastId), 0uL) >= chance) continue
				recordColumnBaseline(level, chunk, x, z)
				val top = chunk.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, lx, lz) + 1
				for (y in top..top + 1) {
					if (y !in minY..maxY) continue
					val st = sections[chunk.getSectionIndex(y)].getBlockState(lx, y and 15, lz)
					if (!WorldOps.isIndestructible(st) && (st.`is`(BlockTags.REPLACEABLE) || st.`is`(BlockTags.FLOWERS))) {
						WorldOps.writeSectionBlock(level, chunk, x, y, z, air, st, mutablePos)
						changed++
					}
				}
				val groundY = top - 1
				if (groundY in minY..maxY) {
					val groundState = sections[chunk.getSectionIndex(groundY)].getBlockState(lx, groundY and 15, lz)
					if (!WorldOps.isIndestructible(groundState) && groundState.`is`(BlockTags.DIRT)) {
						WorldOps.writeSectionBlock(level, chunk, x, groundY, z, coarseDirt, groundState, mutablePos)
						changed++
					}
				}
			}
		}
		if (changed > 0) WorldOps.finishChunkSectionBatch(level, chunk, wasEmpty)
		return changed
	}

	fun rimChunk(level: ServerLevel, record: DeferredBlastRecord, minX: Int, minZ: Int): Int {
		if (record.noCrater) return 0
		val radius = record.radius()
		val maxRim = BlastMath.maxSingleRimHeight(radius)
		if (maxRim <= 0) return 0
		val chunk = level.chunkSource.getChunkNow(minX shr 4, minZ shr 4) ?: return 0
		val center = record.centerArray()
		val minR = radius * BlastConstants.RIM_START
		val maxR = BlastMath.rimReach(record.yieldTnt, record.tuning(), record.profile)
		val blastId = record.blastId.toULong()
		var piled = 0
		val done = record.doneBefore(chunk.pos.pack(), DeferredBlastMath.PASS_RIM)
		val sections = chunk.sections
		val wasEmpty = BooleanArray(sections.size) { sections[it].hasOnlyAir() }
		val minY = chunk.minY
		val maxY = chunk.maxY
		val mutablePos = BlockPos.MutableBlockPos()
		for (lx in 0 until 16) {
			val x = minX + lx
			for (lz in 0 until 16) {
				val z = minZ + lz
				val r = BlastMath.columnDistance(center, x, z)
				if (r < minR || r > maxR) continue
				if (done > 0.0 && r <= done) continue
				val dx = x.toDouble() + 0.5 - center[0]
				val dz = z.toDouble() + 0.5 - center[2]
				val seed = BlastMath.mix(Int3(x, 21, z), blastId)
				val raw = BlastMath.rimColumnRaw(dx, dz, radius, blastId)
				if (raw < 0.10) continue
				val frac = raw - floor(raw)
				val height = floor(raw).toInt() + if (BlastMath.unit(seed, 3uL) < frac) 1 else 0
				if (height <= 0) continue

				val base = chunk.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, lx, lz) + 1
				var ground: Int? = null
				var surfaceName = ""
				val scanLow = max(minY, base - BlastConstants.RIM_DEPTH)
				for (y in (base - 1) downTo scanLow) {
					if (y > maxY) continue
					val st = sections[chunk.getSectionIndex(y)].getBlockState(lx, y and 15, lz)
					val name = WorldOps.blockName(st)
					if (!BlastMath.standsOnGround(name)) {
						ground = y
						surfaceName = name
						break
					}
				}
				if (ground == null || BlastMath.isFluidOrIce(surfaceName)) continue

				val baselineY = resolveRimBaseline(level, chunk, x, z, ground, surfaceName)
				val deposit = BlastMath.cappedRimDeposit(ground, baselineY, height, maxRim)
				if (deposit <= 0) continue

				val rCap = BlastMath.unit(seed, 2uL)
				val cap = RIM_PALETTE[if (rCap < 0.60) 0 else if (rCap < 0.85) 1 else 2]
				val rFill = BlastMath.unit(seed, 1uL)
				val fill = RIM_PALETTE[if (rFill < 0.40) 1 else if (rFill < 0.70) 0 else if (rFill < 0.90) 2 else 3]

				var topPlacedY = Int.MIN_VALUE
				var topPlacedState: BlockState? = null
				for (dy in 1..deposit) {
					val y = ground + dy
					if (y !in minY..maxY) continue
					val existing = sections[chunk.getSectionIndex(y)].getBlockState(lx, y and 15, lz)
					val canOverwrite = !WorldOps.isIndestructible(existing) && (
						existing.`is`(BlockTags.AIR) ||
							existing.`is`(BlockTags.LOGS) ||
							existing.`is`(BlockTags.LEAVES) ||
							existing.`is`(BlockTags.REPLACEABLE)
						)
					if (canOverwrite) {
						val target = if (dy == deposit) cap else fill
						WorldOps.writeSectionBlockRaw(level, chunk, x, y, z, target, existing, mutablePos)
						piled++
						topPlacedY = y
						topPlacedState = target
					}
				}
				if (topPlacedState != null) {
					WorldOps.updateChunkHeightmaps(chunk, lx, topPlacedY, lz, topPlacedState)
				}
			}
		}
		if (piled > 0) WorldOps.finishChunkSectionBatch(level, chunk, wasEmpty)
		return piled
	}

	fun liftChunkDeferred(level: ServerLevel, record: DeferredBlastRecord, minX: Int, minZ: Int): Int {
		val radius = record.radius()
		val minR = BlastMath.surfacePassStart(radius, record.noCrater)
		val maxR = record.liftTo()
		if (record.yieldTnt < record.liftYield || maxR <= minR) return 0
		val chunk = level.chunkSource.getChunkNow(minX shr 4, minZ shr 4) ?: return 0
		val center = record.centerArray()
		val blastId = record.blastId.toULong()
		val tuning = record.tuning()
		val depth = BlastMath.liftDepth(record.airburst, record.noCrater)
		var cleared = 0
		val done = record.doneBefore(chunk.pos.pack(), DeferredBlastMath.PASS_LIFT)
		val sections = chunk.sections
		val wasEmpty = BooleanArray(sections.size) { sections[it].hasOnlyAir() }
		val minY = chunk.minY
		val maxY = chunk.maxY
		val highestSec = chunk.highestFilledSectionIndex
		val highestFilledY = if (highestSec < 0) minY - 1 else (chunk.getSectionYFromSectionIndex(highestSec) shl 4) + 15
		val air = Blocks.AIR.defaultBlockState()
		val mutablePos = BlockPos.MutableBlockPos()
		for (lx in 0 until 16) {
			val x = minX + lx
			for (lz in 0 until 16) {
				val z = minZ + lz
				val r = BlastMath.columnDistance(center, x, z)
				if (r < minR || r > maxR) continue
				if (done > 0.0 && r <= done) continue
				val (_, basePush) = BlastMath.shockEffect(r, record.yieldTnt, record.size, tuning, record.profile) ?: continue
				val seed = BlastMath.mix(Int3(x, 13, z), blastId)
				val push = basePush * (0.75 + 0.5 * BlastMath.unit(seed, 0uL))
				if (push < BlastConstants.LIFT_PUSH) continue
				val top = chunk.getHeight(Heightmap.Types.WORLD_SURFACE, lx, lz) + 1
				val bottom = top - depth
				var tornLow = 0
				var tornHigh = Int.MIN_VALUE
				for (y in (top - 1) downTo bottom) {
					if (y !in minY..maxY) break
					if (y > highestFilledY) continue
					val st = sections[chunk.getSectionIndex(y)].getBlockState(lx, y and 15, lz)
					if (WorldOps.isIndestructible(st)) break
					val cover = WorldOps.coverOf(st)
					when (cover.kind) {
						CoverKind.AIR -> {}
						CoverKind.FLUID, CoverKind.HARD -> break
						CoverKind.BREAKS -> {
							if (cover.breakTier == BlastConstants.SOIL && !record.buried) break
							if (push >= tuning.breaksAt[cover.breakTier]) {
								if (tornHigh == Int.MIN_VALUE) tornHigh = y
								tornLow = y
								if (cover.breakTier == BlastConstants.SOIL) break
							} else {
								break
							}
						}
					}
				}
				if (tornHigh == Int.MIN_VALUE) continue
				recordColumnBaseline(level, chunk, x, z)
				for (y in tornLow..tornHigh) {
					val st = sections[chunk.getSectionIndex(y)].getBlockState(lx, y and 15, lz)
					if (!st.isAir && !WorldOps.isIndestructible(st)) {
						WorldOps.writeSectionBlockRaw(level, chunk, x, y, z, air, st, mutablePos)
						cleared++
					}
				}
				WorldOps.refreshColumnHeightmapsCleared(chunk, lx, lz, tornLow, tornHigh)
			}
		}
		if (cleared > 0) WorldOps.finishChunkSectionBatch(level, chunk, wasEmpty)
		return cleared
	}

	fun igniteChunk(
		level: ServerLevel,
		record: DeferredBlastRecord,
		minX: Int,
		minZ: Int,
		deadlineNs: Long = Long.MAX_VALUE,
	): Pair<Int, Boolean> {
		if (!record.fire || !BlastMath.setsFire(record.yieldTnt, record.tuning(), record.profile) || record.yieldTnt < BlastConstants.FIRE_YIELD) {
			return 0 to true
		}
		val radius = record.radius()
		val minR = radius * 0.9
		val reach = BlastMath.fireReach(record.yieldTnt, record.size, record.tuning(), record.profile)
		val maxR = min(record.fireTo(), reach)
		if (maxR <= minR) return 0 to true
		if (System.nanoTime() >= deadlineNs) return 0 to false
		val chunk = level.chunkSource.getChunkNow(minX shr 4, minZ shr 4) ?: return 0 to false
		val center = record.centerArray()
		val blastId = record.blastId.toULong()
		var lit = 0
		var changed = 0
		var fuel = 0.0
		val done = record.doneBefore(chunk.pos.pack(), DeferredBlastMath.PASS_IGNITE)
		val fireState = Blocks.FIRE.defaultBlockState()
		val minY = chunk.minY
		val maxY = chunk.maxY
		val sections = chunk.sections
		val wasEmpty = BooleanArray(sections.size) { sections[it].hasOnlyAir() }
		val mutablePos = BlockPos.MutableBlockPos()
		var completed = true
		outer@ for (lx in 0 until 16) {
			val x = minX + lx
			for (lz in 0 until 16) {
				if (System.nanoTime() >= deadlineNs) {
					completed = false
					break@outer
				}
				val z = minZ + lz
				val r = BlastMath.columnDistance(center, x, z)
				if (r < minR || r > maxR) continue
				if (done > 0.0 && r <= done) continue
				val chance = ScorchMath.fireChance(BlastMath.columnDistance(center, x, z), reach)
				if (BlastMath.unit(BlastMath.mix(Int3(x, 41, z), blastId), 0uL) >= chance) continue
				val top = chunk.getHeight(Heightmap.Types.WORLD_SURFACE, lx, lz) + 1
				if (top !in (minY + 1)..maxY) continue
				val st = sections[chunk.getSectionIndex(top)].getBlockState(lx, top and 15, lz)
				val below = sections[chunk.getSectionIndex(top - 1)].getBlockState(lx, (top - 1) and 15, lz)
				if (isFuel(below)) fuel += 1.0 / chance
				if (st.isAir && !below.isAir && below.fluidState.isEmpty) {
					mutablePos.set(x, top, z)
					WorldOps.writeSectionBlock(level, chunk, x, top, z, fireState, st, mutablePos)
					level.scheduleTick(mutablePos.immutable(), Blocks.FIRE, 30 + ((x * 73856093 xor z * 19349663) and 15))
					changed++
					lit++
				}
			}
		}
		if (changed > 0) WorldOps.finishChunkSectionBatch(level, chunk, wasEmpty)
		NuclearWinter.onFuel(level, fuel)
		return lit to completed
	}

	fun impacts(level: ServerLevel, due: List<Impact>) {
		if (due.isEmpty()) return
		val air = Blocks.AIR.defaultBlockState()
		val chunkSource = level.chunkSource
		val mutablePos = BlockPos.MutableBlockPos()
		var dug = 0
		for (impact in due.take(BlastConstants.MAX_IMPACTS_PER_BLAST_TICK)) {
			if (!BlastMath.isLargeDebrisImpact(impact)) continue
			val ix = floor(impact.x).toInt()
			val iz = floor(impact.z).toInt()
			val top = WorldOps.surfaceHeight(level, Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, ix, iz) ?: continue
			val reach = ceil(impact.radius).toInt()
			var impactDug = 0
			val byChunk = LinkedHashMap<Long, ColBuf>()
			val centerArr = doubleArrayOf(impact.x, impact.y, impact.z)
			for (x in ix - reach..ix + reach) {
				for (z in iz - reach..iz + reach) {
					val d = BlastMath.columnDistance(centerArr, x, z) / impact.radius
					if (d >= 1.0) continue
					byChunk.getOrPut(ChunkPos.pack(x shr 4, z shr 4)) { ColBuf() }.add(x, z)
				}
			}
			for ((chunkKey, cols) in byChunk) {
				val chunk = chunkSource.getChunkNow(ChunkPos.getX(chunkKey), ChunkPos.getZ(chunkKey)) ?: continue
				val sections = chunk.sections
				val wasEmpty = BooleanArray(sections.size) { sections[it].hasOnlyAir() }
				val minY = chunk.minY
				val maxY = chunk.maxY
				var changedHere = 0
				for (ci in 0 until cols.count) {
					val x = cols.x(ci)
					val z = cols.z(ci)
					val d = BlastMath.columnDistance(centerArr, x, z) / impact.radius
					val depth = (impact.radius * 0.8 * (1.0 - d * d)).roundToInt()
					if (depth <= 0) continue
					recordColumnBaseline(level, chunk, x, z)
					val lx = x and 15
					val lz = z and 15
					val loY = max(minY, top - depth)
					val hiY = min(maxY, top - 1)
					if (loY > hiY) continue
					var colLo = Int.MAX_VALUE
					var colHi = Int.MIN_VALUE
					for (y in loY..hiY) {
						val st = sections[chunk.getSectionIndex(y)].getBlockState(lx, y and 15, lz)
						if (!st.hasBlockEntity() && !WorldOps.isIndestructible(st) &&
							(st.`is`(BlockTags.DIRT) || st.`is`(BlockTags.SAND) || st.`is`(BlockTags.BASE_STONE_OVERWORLD))
						) {
							WorldOps.writeSectionBlockRaw(level, chunk, x, y, z, air, st, mutablePos)
							dug++
							impactDug++
							changedHere++
							if (y < colLo) colLo = y
							if (y > colHi) colHi = y
						}
					}
					if (colLo <= colHi) {
						WorldOps.refreshColumnHeightmapsCleared(chunk, lx, lz, colLo, colHi)
					}
				}
				if (changedHere > 0) WorldOps.finishChunkSectionBatch(level, chunk, wasEmpty)
			}
			BlastEffects.onImpactPuff(level, impact.x, top.toDouble(), impact.z, impact.radius)
			WorldOps.debug {
				"secondary crater center=$ix,${floor(impact.y).toInt()},$iz radius=${impact.radius} dug=$impactDug"
			}
		}
		if (dug > 0) {
			WorldOps.debug { "impacts: ${due.size} came down, $dug blocks dug" }
		}
	}

	/** Claude M31: every window-like block in the registry (glass, tinted/stained glass, panes), any namespace. */
	private val windowBlocks: Set<Block> by lazy {
		BuiltInRegistries.BLOCK.entrySet()
			.filter { BlastMath.isWindowGlass(it.key.identifier().path) }
			.mapTo(HashSet()) { it.value }
	}

	private data class FacadeBlocks(val fixtures: Set<Block>, val materials: Map<Block, FacadeMath.Material>)
	private val facadeBlocks: FacadeBlocks by lazy {
		val fixtures = HashSet<Block>()
		val materials = HashMap<Block, FacadeMath.Material>()
		for (entry in BuiltInRegistries.BLOCK.entrySet()) {
			val id = entry.key.identifier()
			if (id.namespace == "minecraft" && (id.path in setOf("lantern", "soul_lantern", "flower_pot") ||
				id.path.startsWith("potted_") || id.path.endsWith("_hanging_sign"))) fixtures.add(entry.value)
			val material = if (id.namespace == "minecraft") FacadeMath.material(id.path) else FacadeMath.Material.OTHER
			if (material != FacadeMath.Material.OTHER) materials[entry.value] = material
		}
		FacadeBlocks(fixtures, materials)
	}

	private data class ShardLanding(val pos: BlockPos, val tick: Long)
	private val landings = java.util.WeakHashMap<ServerLevel, MutableList<ShardLanding>>()

	fun tickShardSounds(level: ServerLevel) {
		landings[level]?.removeAll { hit ->
			if (hit.tick > level.gameTime) return@removeAll false
			val p = hit.pos
			val floor = level.chunkSource.getChunkNow(p.x shr 4, p.z shr 4)?.getBlockState(p)
			if (floor != null && floor.fluidState.isEmpty && !floor.getCollisionShape(level, p).isEmpty)
				level.playSound(null, p.x + 0.5, p.y + 1.0, p.z + 0.5, net.minecraft.sounds.SoundEvents.GLASS_BREAK,
					net.minecraft.sounds.SoundSource.BLOCKS, 0.32f, 1.65f)
			true
		}
	}

	private fun facadePuff(level: ServerLevel, pos: BlockPos, dx: Double, dz: Double, state: BlockState) {
		val step = if (kotlin.math.abs(dx) >= kotlin.math.abs(dz))
			net.minecraft.core.Direction.fromAxisAndDirection(net.minecraft.core.Direction.Axis.X,
				if (dx >= 0) net.minecraft.core.Direction.AxisDirection.POSITIVE else net.minecraft.core.Direction.AxisDirection.NEGATIVE)
		else if (dz >= 0) net.minecraft.core.Direction.SOUTH else net.minecraft.core.Direction.NORTH
		val outside = pos.relative(step)
		val chunk = level.chunkSource.getChunkNow(outside.x shr 4, outside.z shr 4) ?: return
		if (!chunk.getBlockState(outside).isAir) return
		val x = outside.x + 0.5
		val z = outside.z + 0.5
		level.sendParticles(net.minecraft.core.particles.ParticleTypes.POOF, x, pos.y + 0.5, z, 4, 0.3, 0.2, 0.3, 0.04)
		level.sendParticles(net.minecraft.core.particles.BlockParticleOption(net.minecraft.core.particles.ParticleTypes.BLOCK, state),
			x, pos.y + 0.3, z, 5, 0.25, 0.1, 0.25, 0.03)
		val queue = landings.getOrPut(level) { mutableListOf() }
		if (queue.size >= 64) return
		for (drop in 1..96) {
			val below = outside.below(drop)
			if (below.y < level.minY) break
			val floor = chunk.getBlockState(below)
			if (!floor.fluidState.isEmpty) break
			if (!floor.getCollisionShape(level, below).isEmpty) {
				queue.add(ShardLanding(below, level.gameTime + sqrt(drop * 25.0).toLong()))
				break
			}
		}
	}

	// Read the live state so retries of a budget-limited shell are idempotent.
	private fun canReactToGust(state: BlockState): Boolean = when {
		state.block is AbstractCandleBlock || state.block is CampfireBlock -> state.getValue(BlockStateProperties.LIT)
		state.block is net.minecraft.world.level.block.TrapDoorBlock && state.`is`(BlockTags.WOODEN_TRAPDOORS) -> !state.getValue(BlockStateProperties.OPEN) &&
			!state.getValue(BlockStateProperties.POWERED) && !state.getValue(BlockStateProperties.WATERLOGGED)
		else -> false
	}

	private fun gustReaction(level: ServerLevel, state: BlockState, pos: Int3, showEffect: Boolean): Boolean {
		val hatch = state.`is`(BlockTags.WOODEN_TRAPDOORS)
		val changed = if (hatch) state.setValue(BlockStateProperties.OPEN, true)
			else state.setValue(BlockStateProperties.LIT, false)
		if (!WorldOps.setBlockLoadSafe(level, pos.x, pos.y, pos.z, changed)) return false
		if (showEffect) {
			val x = pos.x + 0.5
			val y = pos.y + 0.65
			val z = pos.z + 0.5
			if (!hatch) level.sendParticles(net.minecraft.core.particles.ParticleTypes.SMOKE, x, y, z, 3, 0.12, 0.08, 0.12, 0.02)
			val sound = if (hatch) net.minecraft.sounds.SoundEvents.WOODEN_TRAPDOOR_OPEN else net.minecraft.sounds.SoundEvents.FIRE_EXTINGUISH
			level.playSound(null, x, y, z, sound, net.minecraft.sounds.SoundSource.BLOCKS, 0.4f, 1.1f)
		}
		return true
	}

	private fun isWindow(state: BlockState): Boolean = state.block in windowBlocks

	private fun removeFacadeBlock(level: ServerLevel, pos: BlockPos, state: BlockState): List<Pair<BlockPos, BlockState>>? {
		val primary = FacadeMath.Edit(pos, state)
		var mate: FacadeMath.Edit<BlockPos, BlockState>? = null
		if (state.block is DoorBlock && state.`is`(BlockTags.WOODEN_DOORS)) {
			val half = state.getValue(BlockStateProperties.DOUBLE_BLOCK_HALF)
			val isLower = half == DoubleBlockHalf.LOWER
			val matePos = if (isLower) pos.above() else pos.below()
			val mateState = WorldOps.blockState(level, matePos.x, matePos.y, matePos.z) ?: return null
			val expectedHalf = if (isLower) DoubleBlockHalf.UPPER else DoubleBlockHalf.LOWER
			if (mateState.block == state.block &&
				mateState.getValue(BlockStateProperties.DOUBLE_BLOCK_HALF) == expectedHalf) {
				mate = FacadeMath.Edit(matePos, mateState)
			}
		}

		val originalStates = listOfNotNull(primary, mate).map { it.pos to it.state }
		val edits = FacadeMath.writePair(
			primary,
			mate,
			{ it.fluidState.createLegacyBlock() },
			{ targetPos, replacement -> WorldOps.setBlockLoadSafe(level, targetPos.x, targetPos.y, targetPos.z, replacement) },
			{ targetPos, replacement -> WorldOps.blockState(level, targetPos.x, targetPos.y, targetPos.z) == replacement },
		) ?: return null
		return if (edits == originalStates.size) originalStates else null
	}

	private val glassOrFacadePredicate: java.util.function.Predicate<BlockState> by lazy {
		java.util.function.Predicate {
			isWindow(it) || it.block in facadeBlocks.fixtures || it.block in facadeBlocks.materials || canReactToGust(it)
		}
	}

	/**
	 * Claude M31: shatter the windows between [from] and [to] blocks from the blast as the shock front sweeps
	 * through them, out to the end of the shock range. Only loaded chunks are touched, chunk sections whose
	 * palette holds no glass are skipped, and work stops cleanly on [deadlineNs] or [maxSections] using a
	 * resumable chunk cursor on [blast] so no shell is ever re-scanned from scratch.
	 */
	fun shatterWindows(
		level: ServerLevel,
		blast: BlastState,
		from: Double,
		to: Double,
		deadlineNs: Long = Long.MAX_VALUE,
		maxSections: Int = GlobalBlastBudget.DEFAULT_GLASS_SECTIONS_PER_TICK,
	): Double {
		if (to <= from || maxSections <= 0 || System.nanoTime() >= deadlineNs) return from
		val effectiveTo = min(to, from + 24.0)
		if (blast.glassScanTarget != effectiveTo) {
			blast.glassScanTarget = effectiveTo
			blast.glassScanCursor = 0
		}
		val range = BlastMath.glassRange(blast.yieldTnt, blast.size, blast.shock, BlastConfig.get())
		val cx = blast.center[0]
		val cy = blast.center[1]
		val cz = blast.center[2]
		val minY = level.minY
		val maxY = level.maxY
		val dyMax = max(kotlin.math.abs(minY - cy), kotlin.math.abs(maxY + 1 - cy))
		val from2 = from * from
		val to2 = effectiveTo * effectiveTo
		// A column closer than this (in 2D) has no block at least `from` away, at any height.
		val innerFlat = sqrt(max(0.0, from2 - dyMax * dyMax))
		val chunkSource = level.chunkSource
		var broken = 0
		var fx = 0
		var puffs = 0
		var sectionsScanned = 0
		val minCx = floor((cx - effectiveTo) / 16.0).toInt()
		val maxCx = floor((cx + effectiveTo) / 16.0).toInt()
		val minCz = floor((cz - effectiveTo) / 16.0).toInt()
		val maxCz = floor((cz + effectiveTo) / 16.0).toInt()
		val spanZ = maxCz - minCz + 1
		val totalChunkCells = (maxCx - minCx + 1) * spanZ
		var cellIdx = blast.glassScanCursor.coerceIn(0, totalChunkCells)
		while (cellIdx < totalChunkCells) {
			if (sectionsScanned >= maxSections || System.nanoTime() >= deadlineNs) {
				blast.glassScanCursor = cellIdx
				return from
			}
			val chx = minCx + cellIdx / spanZ
			val chz = minCz + cellIdx % spanZ
			cellIdx++

			val x0 = chx * 16.0
			val nearX = max(0.0, max(x0 - cx, cx - (x0 + 16.0)))
			val farX = max(kotlin.math.abs(x0 - cx), kotlin.math.abs(x0 + 16.0 - cx))
			val z0 = chz * 16.0
			val nearZ = max(0.0, max(z0 - cz, cz - (z0 + 16.0)))
			val farZ = max(kotlin.math.abs(z0 - cz), kotlin.math.abs(z0 + 16.0 - cz))
			val near2 = nearX * nearX + nearZ * nearZ
			if (near2 > to2) continue
			if (sqrt(farX * farX + farZ * farZ) < innerFlat) continue
			val chunk = chunkSource.getChunkNow(chx, chz) ?: continue
			val sections = chunk.sections
			for (si in sections.indices) {
				val section = sections[si]
				if (section.hasOnlyAir()) continue
				val sy0 = (chunk.getMinSectionY() + si) * 16.0
				val nearY = max(0.0, max(sy0 - cy, cy - (sy0 + 16.0)))
				if (near2 + nearY * nearY > to2) continue
				val farY = max(kotlin.math.abs(sy0 - cy), kotlin.math.abs(sy0 + 16.0 - cy))
				if (farX * farX + farZ * farZ + farY * farY < from2) continue
				sectionsScanned++
				if (!section.getStates().maybeHas(glassOrFacadePredicate)) continue
				val baseY = sy0.toInt()
				for (ly in 0 until 16) {
					val y = baseY + ly
					val dy = y + 0.5 - cy
					for (lz in 0 until 16) {
						val z = chz * 16 + lz
						val dz = z + 0.5 - cz
						for (lx in 0 until 16) {
							val state = section.getBlockState(lx, ly, lz)
							if (state.isAir) continue
							val glass = isWindow(state)
							val fixture = state.block in facadeBlocks.fixtures
							val facadeMaterial = facadeBlocks.materials[state.block]
							if (!glass && !fixture && facadeMaterial == null && !canReactToGust(state)) continue
							val x = chx * 16 + lx
							val dx = x + 0.5 - cx
							val d2 = dx * dx + dy * dy + dz * dz
							if (d2 <= from2 || d2 > to2) continue
							val pos = Int3(x, y, z)
							// Behind a hill or a building the front arrives weaker: treat the window as farther away.
							val dist = sqrt(d2) / (blast.shadow?.factor(x, y, z) ?: 1.0)
							if (!BlastMath.glassShatters(pos, blast.seed, dist, range, blast.shock.glassSureFraction)) continue
							if (!glass && !fixture && facadeMaterial == null) {
								if (gustReaction(level, state, pos, fx < BlastConstants.GLASS_FX_PER_TICK)) {
									fx++
									if (++broken >= BlastConstants.GLASS_PER_TICK) {
										blast.glassScanCursor = (cellIdx - 1).coerceAtLeast(0)
										return from
									}
								}
								continue
							}
							if (!glass && !fixture) {
								val outcome = FacadeMath.damage(
									facadeMaterial!!, dist, range,
									BlastMath.unit(BlastMath.mix(pos, blast.id.toULong()), 3uL),
								)
								val replacement = when (outcome) {
									FacadeMath.Damage.CRACK -> when (state.block) {
										Blocks.STONE_BRICKS -> Blocks.CRACKED_STONE_BRICKS.defaultBlockState()
										Blocks.DEEPSLATE_BRICKS -> Blocks.CRACKED_DEEPSLATE_BRICKS.defaultBlockState()
										Blocks.NETHER_BRICKS -> Blocks.CRACKED_NETHER_BRICKS.defaultBlockState()
										Blocks.POLISHED_BLACKSTONE_BRICKS -> Blocks.CRACKED_POLISHED_BLACKSTONE_BRICKS.defaultBlockState()
										else -> state
									}
									FacadeMath.Damage.REMOVE -> state.fluidState.createLegacyBlock()
									FacadeMath.Damage.NONE -> state
								}
								if (replacement == state) continue
								val edits = if (outcome == FacadeMath.Damage.REMOVE) {
									if (!FacadeMath.fitsSweepBudget(broken, if (state.block is DoorBlock && state.`is`(BlockTags.WOODEN_DOORS)) 2 else 1,
											BlastConstants.GLASS_PER_TICK)) {
										blast.glassScanCursor = (cellIdx - 1).coerceAtLeast(0)
										return from
									}
									removeFacadeBlock(level, BlockPos(x, y, z), state)
								} else {
									if (!WorldOps.setBlockLoadSafe(level, x, y, z, replacement)) null
									else listOf(BlockPos(x, y, z) to state)
								} ?: continue
								if (outcome == FacadeMath.Damage.REMOVE) {
									for ((editedPos, _) in edits) StructuralCollapse.noteRemoved(level, editedPos.x, editedPos.y, editedPos.z)
								}
								for ((editedPos, oldState) in edits) {
									if (fx < BlastConstants.GLASS_FX_PER_TICK) {
										level.levelEvent(LevelEvent.PARTICLES_DESTROY_BLOCK, editedPos, Block.getId(oldState))
										fx++
									}
								}
								broken += edits.size
								if (broken >= BlastConstants.GLASS_PER_TICK) {
									blast.glassScanCursor = (cellIdx - 1).coerceAtLeast(0)
									return from
								}
								continue
							}
							if (!glass && BlastMath.unit(BlastMath.mix(pos, blast.id.toULong()), 1uL) > 0.24) continue
							if (!WorldOps.setBlockLoadSafe(level, x, y, z, state.fluidState.createLegacyBlock())) continue
							if (glass && puffs < 4 && BlastMath.unit(BlastMath.mix(pos, blast.id.toULong()), 2uL) < 0.09) {
								facadePuff(level, BlockPos(x, y, z), dx, dz, state)
								puffs++
							}
							if (fx < BlastConstants.GLASS_FX_PER_TICK) {
								level.levelEvent(LevelEvent.PARTICLES_DESTROY_BLOCK, BlockPos(x, y, z), Block.getId(state))
								fx++
							}
							if (++broken >= BlastConstants.GLASS_PER_TICK) {
								WorldOps.debug { "glass: blast=${blast.id} hit the per-tick cap at r=%.1f..%.1f".format(from, effectiveTo) }
								blast.glassScanCursor = (cellIdx - 1).coerceAtLeast(0)
								return from
							}
						}
					}
				}
			}
		}
		blast.glassScanCursor = 0
		blast.glassScanTarget = -1.0
		if (broken > 0) WorldOps.debug { "glass: blast=${blast.id} r=%.1f..%.1f shattered $broken".format(from, effectiveTo) }
		return effectiveTo
	}

	private val CARDINAL_OFFSETS = arrayOf(
		0 to -1,
		0 to 1,
		-1 to 0,
		1 to 0,
	)

	private fun isSolidForEnclosure(level: ServerLevel, pos: BlockPos): Boolean {
		val chunk = level.chunkSource.getChunkNow(pos.x shr 4, pos.z shr 4) ?: return false
		if (!level.isInWorldBounds(pos)) return false
		val state = chunk.getBlockState(pos)
		if (state.isAir || !state.fluidState.isEmpty) return false
		return !state.getCollisionShape(level, pos).isEmpty
	}

	internal fun isEnclosedSpace(level: ServerLevel, entity: LivingEntity): Boolean {
		val bx = floor(entity.x).toInt()
		val refY = floor(entity.eyeY).toInt()
		val bz = floor(entity.z).toInt()
		val pos = BlockPos.MutableBlockPos()
		var hasCeiling = false
		for (dy in 1..ThermobaricProfile.ENCLOSED_CHECK_RADIUS) {
			pos.set(bx, refY + dy, bz)
			if (isSolidForEnclosure(level, pos)) {
				hasCeiling = true
				break
			}
		}
		if (!hasCeiling) return false
		val wall = BooleanArray(CARDINAL_OFFSETS.size)
		for ((i, offset) in CARDINAL_OFFSETS.withIndex()) {
			val (dx, dz) = offset
			for (step in 1..ThermobaricProfile.ENCLOSED_CHECK_RADIUS) {
				pos.set(bx + dx * step, refY, bz + dz * step)
				if (isSolidForEnclosure(level, pos)) {
					wall[i] = true
					break
				}
			}
		}
		return ThermobaricProfile.isEnclosed(hasCeiling, wall[0], wall[1], wall[2], wall[3])
	}

	fun tickSuction(level: ServerLevel, blast: BlastState) {
		if (blast.profile != BlastProfile.THERMOBARIC || blast.suctions.isEmpty()) return
		val it = blast.suctions.iterator()
		while (it.hasNext()) {
			val target = it.next()
			if (target.ticksLeft <= 0) {
				it.remove()
				continue
			}
			val entity = level.getEntity(target.entityId)
			if (entity == null || entity.isRemoved) {
				it.remove()
				continue
			}
			val impulse = ThermobaricProfile.suctionImpulseAt(target.ticksLeft, target.perTickImpulse)
			val dx = blast.center[0] - entity.x
			val dy = blast.center[1] - entity.y
			val dz = blast.center[2] - entity.z
			val dist = sqrt(dx * dx + dy * dy + dz * dz)
			if (impulse > 0.0 && dist > 1.0) {
				val ux = dx / dist
				val uy = max(dy / dist, 0.0) * 0.35
				val uz = dz / dist
				val s = impulse
				entity.push(
					(ux * s).coerceIn(-0.5, 0.5),
					(uy * s).coerceIn(-0.5, 0.5),
					(uz * s).coerceIn(-0.5, 0.5),
				)
				if (entity is ServerPlayer) {
					entity.connection.send(ClientboundSetEntityMotionPacket(entity))
				}
			}
			target.ticksLeft -= 1
			if (target.ticksLeft <= 0) {
				it.remove()
			}
		}
	}

	private fun enqueueSuction(blast: BlastState, entityId: Int, push: Double) {
		val suction = ThermobaricProfile.suctionStrength(push, blast.profile)
		if (suction > 0.0) {
			blast.suctions.add(
				SuctionTarget(
					entityId = entityId,
					ticksLeft = ThermobaricProfile.SUCTION_TOTAL_TICKS,
					perTickImpulse = ThermobaricProfile.suctionPerTick(suction),
				)
			)
		}
	}

	fun shockwave(level: ServerLevel, blast: BlastState, front: Double, followedTnt: Set<Int>): List<Int> {
		val cx = blast.center[0]
		val cy = blast.center[1]
		val cz = blast.center[2]
		val ySpan = min(front, 256.0)
		val box = AABB(
			cx - front,
			max(level.minY.toDouble(), cy - ySpan),
			cz - front,
			cx + front,
			min(level.maxY.toDouble(), cy + ySpan),
			cz + front,
		)
		val entities: List<Entity> = level.getEntities(null as Entity?, box)
		val reached = mutableListOf<Int>()
		val damageSource = level.damageSources().explosion(null, null)

		for (entity in entities) {
			val id = entity.id
			if (id in blast.hit || id in followedTnt) continue
			// Like vanilla explosions: spectators are never hit or thrown.
			if (entity.isSpectator) continue
			val at = doubleArrayOf(entity.x, entity.y, entity.z)
			val dist = BlastMath.distance(at, blast.center)
			if (dist > front) continue
			reached.add(id)
			val kind = WorldOps.entityKind(entity)
			if (!BlastMath.feelsShockwave(kind)) {
				if (blast.profile == BlastProfile.THERMOBARIC && entity is FallingBlockEntity) {
					val effect = BlastMath.shockEffect(
						dist,
						blast.yieldTnt,
						BlastMath.shockSize(blast.size, blast.shock),
						BlastConfig.get(),
						blast.profile,
					)
					if (effect != null) {
						val ox = entity.x - blast.center[0]
						val oy = entity.y - blast.center[1]
						val oz = entity.z - blast.center[2]
						val od = sqrt(ox * ox + oy * oy + oz * oz)
						val vel = entity.deltaMovement
						val radial = if (od > 1e-6) (vel.x * ox + vel.y * oy + vel.z * oz) / od else 0.0
						if (ThermobaricProfile.fallingBlockGetsSuction(effect.second, radial, blast.profile)) {
							enqueueSuction(blast, id, effect.second)
						}
					}
				}
				continue
			}
			val (shockDamage, rawPush) = BlastMath.shockEffect(
				dist,
				blast.yieldTnt,
				BlastMath.shockSize(blast.size, blast.shock),
				BlastConfig.get(),
				blast.profile,
			) ?: continue
			val covered = entity is LivingEntity && WorldOps.hasBlastCover(entity, blast.center)
			val enclosed = !covered && blast.profile == BlastProfile.THERMOBARIC && entity is LivingEntity && isEnclosedSpace(level, entity)
			// Out in the open, a hill or a building between the entity and the blast still takes the edge off.
			val shade = if (covered) 1.0 else blast.shadow?.factorAt(entity.x, entity.y, entity.z) ?: 1.0
			val damage = ThermobaricProfile.applyDamageModifiers((shockDamage * shade).toFloat(), covered, enclosed, blast.profile)
			val push = if (covered) rawPush * 0.2 else rawPush * shade
			if (damage >= 0.5f) {
				val cooldown = entity.invulnerableTime
				entity.invulnerableTime = 0
				BlastEngine.inShockwave.set(true)
				val hurt = try {
					entity.hurtServer(level, damageSource, damage)
				} finally {
					BlastEngine.inShockwave.set(false)
				}
				val hp = (entity as? LivingEntity)?.health
				WorldOps.debug { "shockwave $kind at ${"%.1f".format(dist)}m: dmg=${"%.1f".format(damage)} cd=$cooldown hurt=$hurt hp=$hp" }
			}
			// Like vanilla explosions: a creative player flying is not knocked back.
			val flyingCreative = entity is net.minecraft.world.entity.player.Player && entity.isCreative && entity.abilities.flying
			val v = BlastMath.throwVec(blast.center, at, push)
			if (!flyingCreative) entity.push(v[0], v[1], v[2])
			if (!flyingCreative && blast.profile == BlastProfile.THERMOBARIC && push > 0.0) {
				enqueueSuction(blast, id, push)
			}
			if (entity is ServerPlayer) {
				entity.connection.send(ClientboundSetEntityMotionPacket(entity))
				if (!entity.isSpectator && net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking.canSend(entity, ShockImpactPayload.TYPE)) {
					net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking.send(entity, ShockImpactPayload((push / 3.9).toFloat().coerceIn(0f, 1f)))
				}
			}
		}
		return reached
	}
}
