package dev.realistictnt

import dev.realistictnt.core.BlastConfig
import dev.realistictnt.core.BlastMath
import dev.realistictnt.core.CollapseMath
import dev.realistictnt.core.CollapseMath.Kind
import dev.realistictnt.core.CoverKind
import dev.realistictnt.core.Int3
import net.minecraft.core.BlockPos
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.LevelEvent
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.block.state.properties.BlockStateProperties
import java.util.WeakHashMap
import kotlin.math.sqrt

/**
 * Structural collapse: blocks that lost their support to the blast (walls blown out by the shock, ground carved
 * from under a house, a roof ripped off) come down, block by block, a few ticks apart, the way a building gives way.
 *
 * Every block next to one the blast removed is queued. When its turn comes a bounded support search
 * ([CollapseMath.search]) looks for a path to natural ground within the block's span. Blocks without one fall
 * (as falling blocks near players, otherwise they drop straight onto the rubble pile) and queue their own
 * neighbours, so a floor that lost its wall sags in and the storeys above follow. A floating chunk of building
 * found whole comes down at once.
 *
 * All work is per-tick bounded (searches, removals, falling entities and the shared tick deadline). The queue
 * lives only in memory: after a restart what is still hanging stays up.
 */
object StructuralCollapse {
	/** Ticks between a block losing a neighbour and its support check (paces the cascade). */
	private const val DELAY_TICKS: Long = 3L
	private const val SEARCHES_PER_TICK: Int = 160
	private const val REMOVALS_PER_TICK: Int = 320
	private const val FALLING_PER_TICK: Int = 24
	private const val FX_PER_TICK: Int = 24
	private const val MAX_QUEUE: Int = 60_000
	/** Falling-block entities only where somebody can see them; elsewhere the rubble just lands. */
	private const val FALLING_VIEW_DISTANCE: Double = 128.0
	private const val SETTLE_MAX_DROP: Int = 64

	private class Queue {
		val pos = it.unimi.dsi.fastutil.longs.LongArrayFIFOQueue()
		val due = it.unimi.dsi.fastutil.longs.LongArrayFIFOQueue()
		val queued = it.unimi.dsi.fastutil.longs.LongOpenHashSet()
	}

	private val queues = WeakHashMap<ServerLevel, Queue>()

	private val kinds = java.util.IdentityHashMap<BlockState, Kind>()
	private val spans = java.util.IdentityHashMap<Block, Int>()

	fun enabled(): Boolean = BlastConfig.get().collapse

	fun hasWork(level: ServerLevel): Boolean = queues[level]?.pos?.isEmpty == false

	fun onLevelUnload(level: ServerLevel) {
		queues.remove(level)
	}

	fun clearAll() {
		queues.clear()
	}

	fun kindOf(level: ServerLevel, state: BlockState, pos: BlockPos): Kind {
		kinds[state]?.let { return it }
		val kind = classify(level, state, pos)
		kinds[state] = kind
		return kind
	}

	private fun classify(level: ServerLevel, state: BlockState, pos: BlockPos): Kind {
		if (state.isAir) return Kind.EMPTY
		if (!state.fluidState.isEmpty && state.fluidState.createLegacyBlock().block == state.block) return Kind.EMPTY
		if (WorldOps.isIndestructible(state)) return Kind.ANCHOR
		val name = WorldOps.blockName(state)
		val bare = name.substringAfter(':')
		if (name.startsWith("minecraft:") && CollapseMath.isNaturalGround(bare)) return Kind.ANCHOR
		if (BlastMath.isFoliage(name)) return Kind.LOOSE
		if (state.getCollisionShape(level, pos).isEmpty) return Kind.LOOSE
		return Kind.STRUCTURE
	}

	private fun spanOf(state: BlockState): Int = spans.getOrPut(state.block) {
		val cover = WorldOps.coverOf(state)
		CollapseMath.spanFor(if (cover.kind == CoverKind.BREAKS) cover.breakTier else -1)
	}

	/** Reads a block's kind; null when its chunk is not loaded (treated as support). */
	private fun kindAt(level: ServerLevel, x: Int, y: Int, z: Int, scratch: BlockPos.MutableBlockPos): Kind? {
		if (y < level.minBuildHeight || y >= level.maxBuildHeight) return Kind.EMPTY
		val chunk = level.chunkSource.getChunkNow(x shr 4, z shr 4) ?: return null
		scratch.set(x, y, z)
		return kindOf(level, chunk.getBlockState(scratch), scratch)
	}

	/** Queue the built blocks around a block the blast just removed. */
	fun noteRemoved(level: ServerLevel, x: Int, y: Int, z: Int) {
		if (!enabled()) return
		enqueue(level, x, y + 1, z)
		enqueue(level, x + 1, y, z)
		enqueue(level, x - 1, y, z)
		enqueue(level, x, y, z + 1)
		enqueue(level, x, y, z - 1)
		enqueue(level, x, y - 1, z)
	}

	/**
	 * Queue the built blocks around a column cleared from [low] to [high] (crater carve, surface lift).
	 * Only the top 16 blocks of the span are looked at: deep ground has nothing built on it.
	 */
	fun noteClearedColumn(level: ServerLevel, x: Int, z: Int, low: Int, high: Int) {
		if (!enabled() || low > high) return
		enqueue(level, x, high + 1, z)
		for (y in maxOf(low, high - 15)..high) {
			enqueue(level, x + 1, y, z)
			enqueue(level, x - 1, y, z)
			enqueue(level, x, y, z + 1)
			enqueue(level, x, y, z - 1)
		}
	}

	private val enqueueScratch = BlockPos.MutableBlockPos()

	private fun enqueue(level: ServerLevel, x: Int, y: Int, z: Int, delay: Long = DELAY_TICKS) {
		if (kindAt(level, x, y, z, enqueueScratch) != Kind.STRUCTURE) return
		val q = queues.getOrPut(level) { Queue() }
		if (q.pos.size() >= MAX_QUEUE) return
		val key = CollapseMath.pack(x, y, z)
		if (!q.queued.add(key)) return
		q.pos.enqueue(key)
		q.due.enqueue(level.gameTime + delay)
	}

	fun tick(level: ServerLevel, deadlineNs: Long) {
		val q = queues[level] ?: return
		if (q.pos.isEmpty) {
			queues.remove(level)
			return
		}
		if (!enabled()) {
			queues.remove(level)
			return
		}
		val now = level.gameTime
		val scratch = BlockPos.MutableBlockPos()
		val viewers = level.players().map { doubleArrayOf(it.x, it.y, it.z) }
		val budget = TickWork()
		var searches = 0
		while (!q.pos.isEmpty && searches < SEARCHES_PER_TICK && budget.removals < REMOVALS_PER_TICK) {
			if (q.due.firstLong() > now) break
			if (System.nanoTime() >= deadlineNs) break
			val key = q.pos.dequeueLong()
			q.due.dequeueLong()
			q.queued.remove(key)
			val x = CollapseMath.unpackX(key)
			val y = CollapseMath.unpackY(key)
			val z = CollapseMath.unpackZ(key)
			val chunk = level.chunkSource.getChunkNow(x shr 4, z shr 4) ?: continue
			scratch.set(x, y, z)
			val state = chunk.getBlockState(scratch)
			if (kindOf(level, state, scratch) != Kind.STRUCTURE) continue
			searches++
			val result = CollapseMath.search(
				x, y, z, spanOf(state),
				{ sx, sy, sz -> kindAt(level, sx, sy, sz, scratch) },
				minY = level.minBuildHeight,
			)
			when (result.verdict) {
				CollapseMath.Verdict.SUPPORTED -> {}
				CollapseMath.Verdict.FALLS -> bringDown(level, x, y, z, viewers, budget)
				CollapseMath.Verdict.ISLAND -> {
					// Lowest blocks first, so the falling entities don't land on blocks that are about to fall too.
					val sorted = result.island.sortedBy { CollapseMath.unpackY(it) }
					for (p in sorted) {
						bringDown(level, CollapseMath.unpackX(p), CollapseMath.unpackY(p), CollapseMath.unpackZ(p), viewers, budget)
					}
				}
			}
		}
		if (budget.removals > 0) {
			WorldOps.debug { "collapse: searched=$searches fell=${budget.removals} falling=${budget.falling} queued=${q.pos.size()}" }
		}
	}

	private class TickWork {
		var removals = 0
		var falling = 0
		var fx = 0
	}

	private fun nearestViewer(viewers: List<DoubleArray>, x: Double, y: Double, z: Double): Double {
		var best = Double.POSITIVE_INFINITY
		for (v in viewers) {
			val dx = v[0] - x
			val dy = v[1] - y
			val dz = v[2] - z
			val d = dx * dx + dy * dy + dz * dz
			if (d < best) best = d
		}
		return sqrt(best)
	}

	private fun bringDown(level: ServerLevel, x: Int, y: Int, z: Int, viewers: List<DoubleArray>, work: TickWork) {
		val pos = BlockPos(x, y, z)
		val chunk = level.chunkSource.getChunkNow(x shr 4, z shr 4) ?: return
		val state = chunk.getBlockState(pos)
		if (kindOf(level, state, pos) != Kind.STRUCTURE) return
		if (state.hasBlockEntity()) {
			// Chests, furnaces, signs...: break them for real so their contents spill instead of vanishing.
			if (level.destroyBlock(pos, true)) {
				work.removals++
				noteRemoved(level, x, y, z)
			}
			return
		}
		val leftover = state.fluidState.createLegacyBlock()
		if (!WorldOps.setBlockNoNotify(level, x, y, z, leftover)) return
		work.removals++
		popAttachments(level, x, y, z)

		val seed = BlastMath.mix(Int3(x, y, z), 0xC011A95EuL)
		val near = nearestViewer(viewers, x + 0.5, y + 0.5, z + 0.5)
		val falling = if (near <= FALLING_VIEW_DISTANCE && work.falling < FALLING_PER_TICK) {
			val cleanState = if (state.hasProperty(BlockStateProperties.DOUBLE_BLOCK_HALF)) null else state
			cleanState != null && WorldOps.spawnFallingBlock(
				level, cleanState, x + 0.5, y.toDouble(), z + 0.5,
				(BlastMath.unit(seed, 1uL) - 0.5) * 0.08, -0.05, (BlastMath.unit(seed, 2uL) - 0.5) * 0.08,
				dropItem = false, hurts = true,
			)
		} else {
			false
		}
		if (falling) {
			work.falling++
		} else if (!state.hasProperty(BlockStateProperties.DOUBLE_BLOCK_HALF) && BlastMath.unit(seed, 3uL) < 0.55) {
			settle(level, x, y, z, state)
		}
		if (work.fx < FX_PER_TICK && near <= FALLING_VIEW_DISTANCE * 1.5 && (falling || BlastMath.unit(seed, 4uL) < 0.4)) {
			level.levelEvent(LevelEvent.PARTICLES_DESTROY_BLOCK, pos, Block.getId(state))
			work.fx++
		}
		noteRemoved(level, x, y, z)
	}

	/** Drops the block straight onto whatever is under it (rubble where nobody watches it fall). */
	private fun settle(level: ServerLevel, x: Int, y: Int, z: Int, state: BlockState) {
		val scratch = BlockPos.MutableBlockPos()
		var landY = y - 1
		val floor = maxOf(level.minBuildHeight, y - SETTLE_MAX_DROP)
		while (landY >= floor) {
			val kind = kindAt(level, x, landY, z, scratch) ?: return
			if (kind == Kind.ANCHOR || kind == Kind.STRUCTURE) break
			landY--
		}
		if (landY < floor) return
		val restY = landY + 1
		if (restY >= y) return
		val chunk = level.chunkSource.getChunkNow(x shr 4, z shr 4) ?: return
		scratch.set(x, restY, z)
		val there = chunk.getBlockState(scratch)
		if (!there.isAir && there.fluidState.isEmpty) return
		val placed = if (state.hasProperty(BlockStateProperties.WATERLOGGED)) {
			state.setValue(BlockStateProperties.WATERLOGGED, !there.fluidState.isEmpty)
		} else {
			state
		}
		WorldOps.setBlockNoNotify(level, x, restY, z, placed)
	}

	/** Torches, signs, carpets, plants and other attachments on a block that fell go with it. */
	private fun popAttachments(level: ServerLevel, x: Int, y: Int, z: Int) {
		val scratch = BlockPos.MutableBlockPos()
		for ((dx, dy, dz) in ATTACH_OFFSETS) {
			val ax = x + dx
			val ay = y + dy
			val az = z + dz
			if (kindAt(level, ax, ay, az, scratch) != Kind.LOOSE) continue
			val chunk = level.chunkSource.getChunkNow(ax shr 4, az shr 4) ?: continue
			val st = chunk.getBlockState(scratch)
			if (BlastMath.isFoliage(WorldOps.blockName(st)) && dy != 1) continue
			if (st.canSurvive(level, scratch)) continue
			WorldOps.setBlockNoNotify(level, ax, ay, az, st.fluidState.createLegacyBlock())
		}
	}

	private val ATTACH_OFFSETS = arrayOf(
		Triple(0, 1, 0), Triple(1, 0, 0), Triple(-1, 0, 0), Triple(0, 0, 1), Triple(0, 0, -1), Triple(0, -1, 0),
	)
}
