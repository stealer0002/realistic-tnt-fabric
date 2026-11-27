package dev.realistictnt

import dev.realistictnt.core.BlastConfig
import dev.realistictnt.core.BlastConstants
import dev.realistictnt.core.BlastMath
import dev.realistictnt.core.BlastState
import dev.realistictnt.core.Cover
import dev.realistictnt.core.CoverKind
import dev.realistictnt.core.DeferredBlastMath
import dev.realistictnt.core.Impact
import dev.realistictnt.core.Int2
import dev.realistictnt.core.Int3
import dev.realistictnt.core.Tuning
import net.minecraft.core.BlockPos
import net.minecraft.core.SectionPos
import net.minecraft.network.protocol.game.ClientboundLightUpdatePacket
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.tags.BlockTags
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.level.ChunkPos
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.state.BlockState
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

	fun scorchColumns(level: ServerLevel, blast: BlastState, columns: List<Int2>) {
		if (columns.isEmpty()) return
		val air = Blocks.AIR.defaultBlockState()
		val radius = BlastMath.scorchRadius(blast.power)
		val ground = floor(blast.center[1]).toInt()
		val depth = ceil(blast.power).toInt() + 3
		val look: (Int3) -> String = { p -> WorldOps.blockName(level, p.x, p.y, p.z) }
		for (col in columns) {
			val dx = col.x.toDouble() + 0.5 - blast.center[0]
			val dz = col.z.toDouble() + 0.5 - blast.center[2]
			val chance = (1.15 - sqrt(dx * dx + dz * dz) / radius).coerceIn(0.0, 1.0)
			if (BlastMath.unit(BlastMath.mix(Int3(col.x, 0, col.z), 911uL), 0uL) >= chance) continue
			val found = BlastMath.scorchTarget(col.x, col.z, ground + 4, ground - depth, look)
			for (plant in found.plants) {
				WorldOps.setBlockStandard(level, plant.x, plant.y, plant.z, air)
			}
			found.soil?.let { (soilPos, charredName) ->
				WorldOps.stateOf(charredName)?.let { state ->
					WorldOps.setBlockStandard(level, soilPos.x, soilPos.y, soilPos.z, state)
				}
			}
		}
	}

	fun ejecta(
		level: ServerLevel,
		blast: BlastState,
		from: Double,
		to: Double,
	): List<Impact> {
		val impacts = mutableListOf<Impact>()
		val tuning = BlastConfig.get()
		if (tuning.debrisPercent <= 0) return impacts
		val columns = BlastMath.ringColumns(blast.center, from, to)
		if (columns.isEmpty()) return impacts
		val step = max(columns.size / BlastConstants.EJECTA_PER_TICK, 1)
		val base = blast.origin()
		val ground = floor(base[1]).toInt() - 1
		val strength = Math.pow(max(blast.yieldTnt, 1.0f).toDouble(), 1.0 / 6.0)
		val maxSpeed = tuning.maxThrowSpeed
		var count = 0
		var idx = 0
		while (idx < columns.size && count < BlastConstants.EJECTA_PER_TICK) {
			val col = columns[idx]
			val st = WorldOps.blockState(level, col.x, ground, col.z)
			if (st != null && !st.isAir) {
				val name = WorldOps.blockName(st)
				val allowEjecta = if (blast.buried) BlastMath.isDebris(name) else BlastMath.isLightBlock(name)
				if (allowEjecta) {
					val bakedState = BlastMath.baked(name)?.let { WorldOps.stateOf(it) }
					if (bakedState != null) {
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
						if (WorldOps.spawnFallingBlock(level, bakedState, fx, fy, fz, vx, vy, vz, dropItem = false, hurts = true)) {
							BlastMath.predict(
								doubleArrayOf(fx, fy, fz),
								doubleArrayOf(vx, vy, vz),
								base[1],
								blast.ticks,
								blast.center,
								blast.yieldTnt
							)?.let { impacts.add(it) }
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
		val top = WorldOps.surfaceHeight(level, Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z) ?: return 0
		val air = Blocks.AIR.defaultBlockState()
		val coarseDirt = Blocks.COARSE_DIRT.defaultBlockState()
		var changed = 0
		for (y in top..top + 1) {
			val st = WorldOps.blockState(level, x, y, z) ?: continue
			if (st.`is`(BlockTags.REPLACEABLE) || st.`is`(BlockTags.FLOWERS)) {
				if (WorldOps.setBlockNoNotify(level, x, y, z, air)) changed++
			}
		}
		val groundState = WorldOps.blockState(level, x, top - 1, z) ?: return changed
		if (groundState.`is`(BlockTags.DIRT)) {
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

		val rCap = BlastMath.unit(seed, 2uL)
		val cap = RIM_PALETTE[if (rCap < 0.60) 0 else if (rCap < 0.85) 1 else 2]
		val rFill = BlastMath.unit(seed, 1uL)
		val fill = RIM_PALETTE[if (rFill < 0.40) 1 else if (rFill < 0.70) 0 else if (rFill < 0.90) 2 else 3]

		var piled = 0
		for (dy in 1..height) {
			val y = ground + dy
			val existing = WorldOps.blockState(level, x, y, z) ?: continue
			val canOverwrite = existing.`is`(BlockTags.AIR) ||
				existing.`is`(BlockTags.LOGS) ||
				existing.`is`(BlockTags.LEAVES) ||
				existing.`is`(BlockTags.REPLACEABLE)
			if (canOverwrite) {
				val target = if (dy == height) cap else fill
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
	): TornColumn? {
		val r = BlastMath.columnDistance(center, x, z)
		val (_, basePush) = BlastMath.shockEffect(r, yieldTnt, size) ?: return null
		val seed = BlastMath.mix(Int3(x, 13, z), blastId)
		val push = basePush * (0.75 + 0.5 * BlastMath.unit(seed, 0uL))
		if (push < BlastConstants.LIFT_PUSH) return null

		val top = WorldOps.surfaceHeight(level, Heightmap.Types.WORLD_SURFACE, x, z) ?: return null
		val bottom = top - BlastConstants.LIFT_DEPTH
		val covers = ArrayList<Cover>(BlastConstants.LIFT_DEPTH)
		val states = ArrayList<BlockState?>(BlastConstants.LIFT_DEPTH)
		val names = ArrayList<String>(BlastConstants.LIFT_DEPTH)
		// Claude M18: one chunk lookup and one mutable pos per column instead of per block.
		val chunk = level.chunkSource.getChunkNow(x shr 4, z shr 4) ?: return null
		val mpos = BlockPos.MutableBlockPos()
		for (y in bottom until top) {
			mpos.set(x, y, z)
			val st = if (level.isInWorldBounds(mpos)) chunk.getBlockState(mpos) else null
			states.add(st)
			if (st == null) {
				names.add("")
				covers.add(Cover.HARD)
			} else {
				val nm = WorldOps.blockName(st)
				names.add(nm)
				covers.add(BlastMath.coverOf(nm))
			}
		}
		val (low, high) = BlastMath.tornOff(covers, top, push, tuning, buried) ?: return null
		val air = Blocks.AIR.defaultBlockState()
		for (y in low..high) {
			WorldOps.setBlockNoNotify(level, x, y, z, air)
		}
		return TornColumn(top, low, high, push, seed, covers, states, names)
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
		if (BlastMath.unit(BlastMath.mix(Int3(x, 41, z), blastId), 0uL) >= BlastConstants.FIRE_CHANCE) {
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
		val radius = BlastMath.craterRadius(blast.yieldTnt)
		val floorY = BlastMath.craterFloor(dimension)
		val blastId = blast.id.toULong()
		val fused = blast.yieldTnt >= BlastConstants.GLASS_YIELD
		val center = blast.center
		val byChunk = LinkedHashMap<Long, MutableList<Int2>>()
		for (col in BlastMath.ringColumns(center, from, to)) {
			val cx = col.x shr 4
			val cz = col.z shr 4
			val chunkKey = ChunkPos.pack(cx, cz)
			if (level.chunkSource.getChunkNow(cx, cz) == null) {
				noteMissed(level, blast, chunkKey, DeferredBlastMath.PASS_CARVE, from)
				continue
			}
			if (skipsMissed(blast, chunkKey, DeferredBlastMath.PASS_CARVE)) continue
			byChunk.getOrPut(chunkKey) { ArrayList() }.add(col)
		}
		var dugBlocks = 0
		var bakedBlocks = 0
		val air = Blocks.AIR.defaultBlockState()
		val magma = Blocks.MAGMA_BLOCK.defaultBlockState()
		val obsidian = Blocks.OBSIDIAN.defaultBlockState()
		val mutablePos = BlockPos.MutableBlockPos()
		val chunkSource = level.chunkSource
		for ((_, cols) in byChunk) {
			val first = cols[0]
			val chunk = chunkSource.getChunkNow(first.x shr 4, first.z shr 4) ?: continue
			val sections = chunk.sections
			val wasEmpty = BooleanArray(sections.size) { sections[it].hasOnlyAir() }
			val minY = chunk.minY
			val maxY = chunk.maxY
			val highestSec = chunk.highestFilledSectionIndex
			val highestFilledY = if (highestSec < 0) minY - 1 else (chunk.getSectionYFromSectionIndex(highestSec) shl 4) + 15
			var changedHere = 0

			fun write(x: Int, y: Int, z: Int, secIdx: Int, state: BlockState, old: BlockState) {
				val lx = x and 15
				val lz = z and 15
				mutablePos.set(x, y, z)
				if (old.hasBlockEntity()) chunk.removeBlockEntity(mutablePos)
				sections[secIdx].setBlockState(lx, y and 15, lz, state, false)
				WorldOps.updateChunkHeightmaps(chunk, lx, y, lz, state)
				chunkSource.blockChanged(mutablePos)
				changedHere++
			}

			for (col in cols) {
				val x = col.x
				val z = col.z
				val lx = x and 15
				val lz = z and 15
				val r = BlastMath.columnDistance(center, x, z)
				val rough = BlastMath.unit(BlastMath.mix(Int3(x, 7, z), blastId), 0uL)
				val (low, high) = BlastMath.craterSpan(r, radius, center[1], rough, floorY) ?: continue

				val carveLow = max(low, minY)
				val carveHigh = min(high, highestFilledY)
				if (carveLow <= carveHigh) {
					for (secIdx in chunk.getSectionIndex(carveLow)..chunk.getSectionIndex(carveHigh)) {
						val sec = sections[secIdx]
						if (sec.hasOnlyAir()) continue
						val secMinY = chunk.getSectionYFromSectionIndex(secIdx) shl 4
						for (y in max(carveLow, secMinY)..min(carveHigh, secMinY + 15)) {
							val old = sec.getBlockState(lx, y and 15, lz)
							if (old.isAir) continue
							write(x, y, z, secIdx, air, old)
							dugBlocks++
						}
					}
				}

				val melt = BlastMath.unit(BlastMath.mix(Int3(x, 8, z), blastId), 0uL)
				val core = when {
					r >= radius * 0.3 -> null
					melt < 0.3 -> magma
					fused && melt < 0.5 -> obsidian
					else -> null
				}
				if (core != null && (low - 1) in minY..maxY) {
					val secIdx = chunk.getSectionIndex(low - 1)
					val belowState = sections[secIdx].getBlockState(lx, (low - 1) and 15, lz)
					if (belowState.`is`(BlockTags.BASE_STONE_OVERWORLD)) {
						write(x, low - 1, z, secIdx, core, belowState)
					}
				}
				for (y in max(low - 2, minY)..min(low - 1, maxY)) {
					val secIdx = chunk.getSectionIndex(y)
					val st = sections[secIdx].getBlockState(lx, y and 15, lz)
					if (st.isAir) continue
					val turned = WorldOps.heatResult(st) ?: continue
					if (turned != st) {
						write(x, y, z, secIdx, turned, st)
						bakedBlocks++
					}
				}
			}
			if (changedHere > 0) WorldOps.finishChunkSectionBatch(level, chunk, wasEmpty)
		}
		if (dugBlocks > 0 || bakedBlocks > 0) {
			WorldOps.debug { "carve ${from.toInt()}..${to.toInt()}: dug=$dugBlocks baked=$bakedBlocks chunks=${byChunk.size}" }
		}
	}

	fun scorchRing(level: ServerLevel, blast: BlastState, from: Double, to: Double) {
		val radius = BlastMath.craterRadius(blast.yieldTnt)
		val blastId = blast.id.toULong()
		val byChunk = LinkedHashMap<Long, MutableList<Int2>>()
		val chunkSource = level.chunkSource
		for (col in BlastMath.ringColumns(blast.center, from, to)) {
			val cx = col.x shr 4
			val cz = col.z shr 4
			val chunkKey = ChunkPos.pack(cx, cz)
			if (chunkSource.getChunkNow(cx, cz) == null) {
				noteMissed(level, blast, chunkKey, DeferredBlastMath.PASS_SCORCH, from)
				continue
			}
			if (skipsMissed(blast, chunkKey, DeferredBlastMath.PASS_SCORCH)) continue
			byChunk.getOrPut(chunkKey) { ArrayList() }.add(col)
		}
		if (byChunk.isEmpty()) return

		val air = Blocks.AIR.defaultBlockState()
		val coarseDirt = Blocks.COARSE_DIRT.defaultBlockState()
		val mutablePos = BlockPos.MutableBlockPos()
		for ((_, cols) in byChunk) {
			val first = cols[0]
			val chunk = chunkSource.getChunkNow(first.x shr 4, first.z shr 4) ?: continue
			val sections = chunk.sections
			val wasEmpty = BooleanArray(sections.size) { sections[it].hasOnlyAir() }
			val minY = chunk.minY
			val maxY = chunk.maxY
			var changedHere = 0

			for (col in cols) {
				val x = col.x
				val z = col.z
				val r = BlastMath.columnDistance(blast.center, x, z)
				val chance = (1.0 - (r - radius) / (radius * 0.8)).coerceIn(0.0, 1.0)
				if (BlastMath.unit(BlastMath.mix(Int3(x, 9, z), blastId), 0uL) >= chance) continue
				val lx = x and 15
				val lz = z and 15
				val top = chunk.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, lx, lz) + 1
				for (y in top..top + 1) {
					if (y !in minY..maxY) continue
					val st = sections[chunk.getSectionIndex(y)].getBlockState(lx, y and 15, lz)
					if (st.`is`(BlockTags.REPLACEABLE) || st.`is`(BlockTags.FLOWERS)) {
						WorldOps.writeSectionBlock(level, chunk, x, y, z, air, st, mutablePos)
						changedHere++
					}
				}
				val groundY = top - 1
				if (groundY in minY..maxY) {
					val groundState = sections[chunk.getSectionIndex(groundY)].getBlockState(lx, groundY and 15, lz)
					if (groundState.`is`(BlockTags.DIRT)) {
						WorldOps.writeSectionBlock(level, chunk, x, groundY, z, coarseDirt, groundState, mutablePos)
						changedHere++
					}
				}
			}
			if (changedHere > 0) WorldOps.finishChunkSectionBatch(level, chunk, wasEmpty)
		}
	}

	fun rim(level: ServerLevel, blast: BlastState, from: Double, to: Double) {
		val radius = BlastMath.craterRadius(blast.yieldTnt)
		if (BlastMath.rimPeak(radius) <= 0.0) return
		val blastId = blast.id.toULong()
		val byChunk = LinkedHashMap<Long, MutableList<Int2>>()
		val chunkSource = level.chunkSource
		for (col in BlastMath.ringColumns(blast.center, from, to)) {
			val cx = col.x shr 4
			val cz = col.z shr 4
			val chunkKey = ChunkPos.pack(cx, cz)
			if (chunkSource.getChunkNow(cx, cz) == null) {
				noteMissed(level, blast, chunkKey, DeferredBlastMath.PASS_RIM, from)
				continue
			}
			if (skipsMissed(blast, chunkKey, DeferredBlastMath.PASS_RIM)) continue
			byChunk.getOrPut(chunkKey) { ArrayList() }.add(col)
		}
		if (byChunk.isEmpty()) return

		var piled = 0
		val mutablePos = BlockPos.MutableBlockPos()
		for ((_, cols) in byChunk) {
			val first = cols[0]
			val chunk = chunkSource.getChunkNow(first.x shr 4, first.z shr 4) ?: continue
			val sections = chunk.sections
			val wasEmpty = BooleanArray(sections.size) { sections[it].hasOnlyAir() }
			val minY = chunk.minY
			val maxY = chunk.maxY
			var changedHere = 0

			for (col in cols) {
				val x = col.x
				val z = col.z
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

				val rCap = BlastMath.unit(seed, 2uL)
				val cap = RIM_PALETTE[if (rCap < 0.60) 0 else if (rCap < 0.85) 1 else 2]
				val rFill = BlastMath.unit(seed, 1uL)
				val fill = RIM_PALETTE[if (rFill < 0.40) 1 else if (rFill < 0.70) 0 else if (rFill < 0.90) 2 else 3]

				for (dy in 1..height) {
					val y = ground + dy
					if (y !in minY..maxY) continue
					val existing = sections[chunk.getSectionIndex(y)].getBlockState(lx, y and 15, lz)
					val canOverwrite = existing.`is`(BlockTags.AIR) ||
						existing.`is`(BlockTags.LOGS) ||
						existing.`is`(BlockTags.LEAVES) ||
						existing.`is`(BlockTags.REPLACEABLE)
					if (canOverwrite) {
						val target = if (dy == height) cap else fill
						WorldOps.writeSectionBlock(level, chunk, x, y, z, target, existing, mutablePos)
						changedHere++
						piled++
					}
				}
			}
			if (changedHere > 0) WorldOps.finishChunkSectionBatch(level, chunk, wasEmpty)
		}
		if (piled > 0) {
			WorldOps.debug { "rim ${from.toInt()}..${to.toInt()}: $piled blocks piled" }
		}
	}

	fun slump(level: ServerLevel, blast: BlastState) {
		val radius = BlastMath.craterRadius(blast.yieldTnt)
		val tries = min(BlastConstants.SLUMP_TRIES + (radius / 10.0).toInt(), 24)
		val cx = blast.center[0]
		val cz = blast.center[2]
		val air = Blocks.AIR.defaultBlockState()
		var slid = 0
		for (k in 0 until tries) {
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
					hurts = true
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
		val columns = BlastMath.ringColumns(blast.center, from, to)
		if (columns.isEmpty()) return impacts
		val chunkSource = level.chunkSource
		val byChunk = LinkedHashMap<Long, MutableList<Int2>>()
		for (col in columns) {
			val cx = col.x shr 4
			val cz = col.z shr 4
			val chunkKey = ChunkPos.pack(cx, cz)
			if (chunkSource.getChunkNow(cx, cz) == null) {
				noteMissed(level, blast, chunkKey, DeferredBlastMath.PASS_LIFT, from)
				continue
			}
			if (skipsMissed(blast, chunkKey, DeferredBlastMath.PASS_LIFT)) continue
			byChunk.getOrPut(chunkKey) { ArrayList() }.add(col)
		}
		if (byChunk.isEmpty()) return impacts

		val baseY = blast.origin()[1]
		val blastId = blast.id.toULong()
		val tuning = BlastConfig.get()
		val flying = mutableListOf<FlyingCandidate>()
		val air = Blocks.AIR.defaultBlockState()
		val covers = Array(BlastConstants.LIFT_DEPTH) { Cover.HARD }
		val states = arrayOfNulls<BlockState>(BlastConstants.LIFT_DEPTH)
		val names = Array(BlastConstants.LIFT_DEPTH) { "" }
		val coversList = covers.asList()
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
		for ((_, cols) in byChunk) {
			val first = cols[0]
			val chunk = chunkSource.getChunkNow(first.x shr 4, first.z shr 4) ?: continue
			val sections = chunk.sections
			val wasEmpty = BooleanArray(sections.size) { sections[it].hasOnlyAir() }
			val minY = chunk.minY
			val maxY = chunk.maxY
			val highestSec = chunk.highestFilledSectionIndex
			val highestFilledY = if (highestSec < 0) minY - 1 else (chunk.getSectionYFromSectionIndex(highestSec) shl 4) + 15
			var changedHere = 0

			for (col in cols) {
				val x = col.x
				val z = col.z
				val lx = x and 15
				val lz = z and 15
				val r = BlastMath.columnDistance(blast.center, x, z)
				val (_, basePush) = BlastMath.shockEffect(r, blast.yieldTnt, blast.size) ?: continue
				val seed = BlastMath.mix(Int3(x, 13, z), blastId)
				val push = basePush * (0.75 + 0.5 * BlastMath.unit(seed, 0uL))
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
				val bottom = top - BlastConstants.LIFT_DEPTH
				for (idx in 0 until BlastConstants.LIFT_DEPTH) {
					val y = bottom + idx
					if (y !in minY..maxY) {
						states[idx] = null
						names[idx] = ""
						covers[idx] = Cover.HARD
					} else if (y > highestFilledY) {
						states[idx] = air
						names[idx] = "minecraft:air"
						covers[idx] = Cover.AIR
					} else {
						val st = sections[chunk.getSectionIndex(y)].getBlockState(lx, y and 15, lz)
						states[idx] = st
						val nm = WorldOps.blockName(st)
						names[idx] = nm
						covers[idx] = BlastMath.coverOf(nm)
					}
				}
				val span = BlastMath.tornOff(coversList, top, push, tuning, blast.buried)
				if (span == null) {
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

				val (low, high) = span
				for (y in low..high) {
					if (y !in minY..maxY) continue
					val idx = y - bottom
					val old = states[idx] ?: continue
					if (old.isAir) continue
					WorldOps.writeSectionBlock(level, chunk, x, y, z, air, old, mutablePos)
					changedHere++
				}

				if (near > BlastConstants.SEEN_FLYING) continue

				var lastY: Int? = null
				for (y in intArrayOf(high, (high + low) / 2, low)) {
					if (y == lastY) continue
					lastY = y
					val idx = y - bottom
					if (idx !in covers.indices) continue
					if (covers[idx].kind == CoverKind.AIR) continue
					val st = states[idx] ?: continue
					val name = names[idx]
					val allowFly = if (blast.buried) {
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
				if (WorldOps.spawnFallingBlock(level, cand.state, ax, ay, az, vx, vy, vz, dropItem = false, hurts = false)) {
					thrown++
					refused = 0
					if (thrown % 2 == 0) {
						BlastMath.predict(
							doubleArrayOf(ax, ay, az),
							doubleArrayOf(vx, vy, vz),
							baseY,
							blast.ticks,
							blast.center,
							blast.yieldTnt
						)?.let { impacts.add(it) }
					}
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

	fun ignite(level: ServerLevel, blast: BlastState, from: Double, to: Double) {
		val reach = BlastMath.fireReach(blast.yieldTnt, blast.size)
		val blastId = blast.id.toULong()
		var tried = 0
		var lit = 0
		for (col in BlastMath.ringColumns(blast.center, from, to)) {
			val cx = col.x shr 4
			val cz = col.z shr 4
			val chunkKey = ChunkPos.pack(cx, cz)
			if (level.chunkSource.getChunkNow(cx, cz) == null) {
				noteMissed(level, blast, chunkKey, DeferredBlastMath.PASS_IGNITE, from)
				continue
			}
			if (skipsMissed(blast, chunkKey, DeferredBlastMath.PASS_IGNITE)) continue
			val (t, l) = igniteColumn(level, blast.center, blastId, reach, col.x, col.z)
			tried += t
			lit += l
		}
		if (tried > 0) {
			WorldOps.debug { "ignite ${from.toInt()}..${to.toInt()}: $tried tried, $lit lit" }
		}
	}

	fun carveChunk(level: ServerLevel, dimension: String, chunk: LevelChunk, record: DeferredBlastRecord): Int {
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

				val carveLow = max(low, minY)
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
							if (old.isAir) continue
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
					melt < 0.3 -> magma
					fused && melt < 0.5 -> obsidian
					else -> null
				}
				if (core != null && (low - 1) in minY..maxY) {
					val sec = sections[chunk.getSectionIndex(low - 1)]
					val ly = (low - 1) and 15
					val belowState = sec.getBlockState(lx, ly, lz)
					if (belowState.`is`(BlockTags.BASE_STONE_OVERWORLD)) {
						if (belowState.hasBlockEntity()) {
							chunk.removeBlockEntity(mutablePos.set(x, low - 1, z))
						}
						sec.setBlockState(lx, ly, lz, core, false)
						bakedBlocks++
					}
				}

				val bakeStart = max(low - 2, minY)
				val bakeEnd = min(low - 1, maxY)
				for (y in bakeStart..bakeEnd) {
					val sec = sections[chunk.getSectionIndex(y)]
					val ly = y and 15
					val st = sec.getBlockState(lx, ly, lz)
					if (st.isAir) continue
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
			val lightEngine = level.chunkSource.lightEngine
			for (i in sections.indices) {
				val nowEmpty = sections[i].hasOnlyAir()
				if (wasEmpty[i] != nowEmpty) {
					val secY = chunk.getSectionYFromSectionIndex(i)
					lightEngine.updateSectionStatus(SectionPos.of(chunk.pos, secY), nowEmpty)
				}
			}
			val pos = chunk.pos
			lightEngine.lightChunk(chunk, false).thenRun {
				level.server.execute {
					val players = level.chunkSource.chunkMap.getPlayers(pos, false)
					if (players.isNotEmpty()) {
						val lightPkt = ClientboundLightUpdatePacket(pos, lightEngine, null, null)
						for (p in players) {
							p.connection.send(lightPkt)
						}
					}
				}
			}
			chunk.markUnsaved()
		}
		return dugBlocks + bakedBlocks
	}

	fun scorchChunk(level: ServerLevel, record: DeferredBlastRecord, minX: Int, minZ: Int): Int {
		val center = record.centerArray()
		val radius = record.radius()
		val minR = radius * 0.9
		val maxR = radius * 1.7
		val blastId = record.blastId.toULong()
		var changed = 0
		val done = record.doneBefore(ChunkPos.pack(minX shr 4, minZ shr 4), DeferredBlastMath.PASS_SCORCH)
		for (x in minX until minX + 16) {
			for (z in minZ until minZ + 16) {
				val r = BlastMath.columnDistance(center, x, z)
				if (r < minR || r > maxR) continue
				if (done > 0.0 && r <= done) continue
				changed += scorchRingColumn(level, center, blastId, radius, x, z)
			}
		}
		return changed
	}

	fun rimChunk(level: ServerLevel, record: DeferredBlastRecord, minX: Int, minZ: Int): Int {
		val radius = record.radius()
		if (BlastMath.rimPeak(radius) <= 0.0) return 0
		val center = record.centerArray()
		val minR = radius * BlastConstants.RIM_START
		val maxR = radius * BlastConstants.RIM_REACH
		val blastId = record.blastId.toULong()
		var piled = 0
		val done = record.doneBefore(ChunkPos.pack(minX shr 4, minZ shr 4), DeferredBlastMath.PASS_RIM)
		for (x in minX until minX + 16) {
			for (z in minZ until minZ + 16) {
				val r = BlastMath.columnDistance(center, x, z)
				if (r < minR || r > maxR) continue
				if (done > 0.0 && r <= done) continue
				piled += rimColumn(level, center, blastId, radius, x, z)
			}
		}
		return piled
	}

	fun liftChunkDeferred(level: ServerLevel, record: DeferredBlastRecord, minX: Int, minZ: Int): Int {
		val radius = record.radius()
		val minR = radius * 0.9
		val maxR = record.liftTo()
		if (record.yieldTnt < record.liftYield || maxR <= minR) return 0
		val center = record.centerArray()
		val blastId = record.blastId.toULong()
		val tuning = record.tuning()
		var cleared = 0
		val done = record.doneBefore(ChunkPos.pack(minX shr 4, minZ shr 4), DeferredBlastMath.PASS_LIFT)
		for (x in minX until minX + 16) {
			for (z in minZ until minZ + 16) {
				val r = BlastMath.columnDistance(center, x, z)
				if (r < minR || r > maxR) continue
				if (done > 0.0 && r <= done) continue
				val torn = liftClearColumn(
					level,
					center,
					blastId,
					record.yieldTnt,
					record.size,
					tuning,
					x,
					z,
				)
				if (torn != null) {
					cleared += torn.high - torn.low + 1
				}
			}
		}
		return cleared
	}

	fun igniteChunk(level: ServerLevel, record: DeferredBlastRecord, minX: Int, minZ: Int): Int {
		if (!record.fire || record.yieldTnt < BlastConstants.FIRE_YIELD) return 0
		val radius = record.radius()
		val minR = radius * 0.9
		val reach = BlastMath.fireReach(record.yieldTnt, record.size)
		val maxR = min(record.fireTo(), reach)
		if (maxR <= minR) return 0
		val center = record.centerArray()
		val blastId = record.blastId.toULong()
		var lit = 0
		val done = record.doneBefore(ChunkPos.pack(minX shr 4, minZ shr 4), DeferredBlastMath.PASS_IGNITE)
		for (x in minX until minX + 16) {
			for (z in minZ until minZ + 16) {
				val r = BlastMath.columnDistance(center, x, z)
				if (r < minR || r > maxR) continue
				if (done > 0.0 && r <= done) continue
				val (_, l) = igniteColumn(level, center, blastId, reach, x, z)
				lit += l
			}
		}
		return lit
	}

	fun impacts(level: ServerLevel, due: List<Impact>) {
		if (due.isEmpty()) return
		val air = Blocks.AIR.defaultBlockState()
		var dug = 0
		for (impact in due) {
			val ix = floor(impact.x).toInt()
			val iz = floor(impact.z).toInt()
			val top = WorldOps.surfaceHeight(level, Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, ix, iz) ?: continue
			val reach = ceil(impact.radius).toInt()
			for (x in ix - reach..ix + reach) {
				for (z in iz - reach..iz + reach) {
					val d = BlastMath.columnDistance(doubleArrayOf(impact.x, impact.y, impact.z), x, z) / impact.radius
					if (d >= 1.0) continue
					val depth = (impact.radius * 0.8 * (1.0 - d * d)).roundToInt()
					if (depth <= 0) continue
					for (y in (top - depth) until top) {
						val st = WorldOps.blockState(level, x, y, z) ?: continue
						if (st.`is`(BlockTags.DIRT) || st.`is`(BlockTags.SAND) || st.`is`(BlockTags.BASE_STONE_OVERWORLD)) {
							if (WorldOps.setBlockNoNotify(level, x, y, z, air)) dug++
						}
					}
				}
			}
			BlastEffects.onImpactPuff(level, impact.x, top.toDouble(), impact.z, impact.radius)
		}
		if (dug > 0) {
			WorldOps.debug { "impacts: ${due.size} came down, $dug blocks dug" }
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
			val at = doubleArrayOf(entity.x, entity.y, entity.z)
			val dist = BlastMath.distance(at, blast.center)
			if (dist > front) continue
			reached.add(id)
			val kind = WorldOps.entityKind(entity)
			if (!BlastMath.feelsShockwave(kind)) continue
			val (damage, push) = BlastMath.shockEffect(dist, blast.yieldTnt, blast.size) ?: continue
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
			val v = BlastMath.throwVec(blast.center, at, push)
			entity.push(v[0], v[1], v[2])
			if (entity is ServerPlayer) {
				entity.connection.send(ClientboundSetEntityMotionPacket(entity))
			}
		}
		return reached
	}
}
