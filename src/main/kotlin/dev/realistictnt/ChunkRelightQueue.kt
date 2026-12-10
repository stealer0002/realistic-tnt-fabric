package dev.realistictnt

import dev.realistictnt.core.GlobalBlastBudget
import net.minecraft.network.protocol.game.ClientboundLightUpdatePacket
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.level.ChunkPos
import kotlin.math.min

/**
 * Coalesces chunk relighting during active blasts and tsunamis so rapid multi-tick edits trigger
 * at most one async relight + light-packet sync once settled (or every ~25 ticks max).
 */
object ChunkRelightQueue {
	private data class DirtyEntry(
		var dueTick: Long,
		val firstTick: Long,
	)

	private const val DEBOUNCE_TICKS: Long = 10L
	private const val MAX_DEFER_TICKS: Long = 35L
	private const val MAX_CHUNKS_PER_TICK: Int = GlobalBlastBudget.DEFAULT_RELIGHT_CHUNKS_PER_TICK

	private val dirtyByDim: HashMap<String, LinkedHashMap<Long, DirtyEntry>> = HashMap()

	fun markDirty(level: ServerLevel, chunkKey: Long) {
		val dim = WorldOps.dimensionId(level)
		val map = dirtyByDim.getOrPut(dim) { LinkedHashMap() }
		val now = level.gameTime
		val existing = map[chunkKey]
		if (existing == null) {
			map[chunkKey] = DirtyEntry(dueTick = now + DEBOUNCE_TICKS, firstTick = now)
		} else {
			existing.dueTick = min(now + DEBOUNCE_TICKS, existing.firstTick + MAX_DEFER_TICKS)
		}
	}

	fun tick(level: ServerLevel, deadlineNs: Long) {
		if (System.nanoTime() >= deadlineNs) return
		val dim = WorldOps.dimensionId(level)
		val map = dirtyByDim[dim] ?: return
		if (map.isEmpty()) return

		val now = level.gameTime
		val lightEngine = level.chunkSource.lightEngine
		var processed = 0
		val it = map.entries.iterator()
		while (it.hasNext() && processed < MAX_CHUNKS_PER_TICK) {
			if (System.nanoTime() >= deadlineNs) break
			val entry = it.next()
			if (entry.value.dueTick > now) continue
			val chunkKey = entry.key
			it.remove()
			val chunk = level.chunkSource.getChunkNow(ChunkPos.getX(chunkKey), ChunkPos.getZ(chunkKey)) ?: continue
			val pos = chunk.pos
			// Mark on this thread so lightChunk's setLightCorrect on the light thread finds the chunk already unsaved
			// and doesn't touch ChunkMap's unsaved set off-thread (C2ME: "Async chunk modification").
			chunk.markUnsaved()
			lightEngine.lightChunk(chunk, false).thenRun {
				level.server.execute {
					if (!level.server.isRunning || level.chunkSource.getChunkNow(pos.x, pos.z) == null) return@execute
					val players = level.chunkSource.chunkMap.getPlayers(pos, false)
					if (players.isNotEmpty()) {
						val lightPkt = ClientboundLightUpdatePacket(pos, lightEngine, null, null)
						for (p in players) p.connection.send(lightPkt)
					}
				}
			}
			processed++
		}
	}

	fun onLevelUnload(level: ServerLevel) {
		dirtyByDim.remove(WorldOps.dimensionId(level))
	}

	fun onServerStopping() {
		dirtyByDim.clear()
	}
}
