package dev.realistictnt

import dev.realistictnt.core.Int2
import dev.realistictnt.core.PreloadBook
import dev.realistictnt.core.RateGate
import dev.realistictnt.core.StrikeTargeting
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import java.util.UUID
import kotlin.math.floor

/**
 * Starts loading the chunks around a notebook target as soon as it is picked, so the strike (and its
 * cinematic) finds the area ready. One temporary hold per player: replaced when the target changes, released
 * after [TTL_TICKS] without a launch, on logout, on a dimension change, and when the strike's own hold takes over.
 * A player moves their preload at most once per [MIN_INTERVAL_TICKS]; the latest target waits for its turn, so
 * spamming targets across the map cannot make the server generate chunks without end.
 */
object TargetPreload {
	const val TTL_TICKS = 1200L
	/** Chunks around the target; the strike hold covers 1, the cinematic anchor and the blast need a bit more. */
	const val RADIUS = 2
	const val MIN_INTERVAL_TICKS = 40L

	private class Held(val level: ServerLevel, val chunks: List<Int2>) {
		override fun equals(other: Any?) = other is Held && other.level === level && other.chunks == chunks
		override fun hashCode() = chunks.hashCode()
	}

	private val book = PreloadBook<UUID, Held>(TTL_TICKS)

	private class Pending(val level: ServerLevel, val x: Double, val z: Double)

	private val pending = HashMap<UUID, Pending>()
	private val gate = RateGate<UUID>(MIN_INTERVAL_TICKS)

	fun chunksOf(x: Double, z: Double): List<Int2> =
		StrikeTargeting.chunkPath(x, z, x, z, pad = RADIUS)

	/** Validated by the caller (coordinates, dimension, world border). */
	fun request(player: ServerPlayer, level: ServerLevel, x: Double, z: Double) {
		pending[player.uuid] = Pending(level, x, z)
		flush(player.uuid, level.server.tickCount.toLong())
	}

	private fun flush(id: UUID, now: Long) {
		val p = pending[id] ?: return
		if (!gate.tryPass(id, now)) return
		pending.remove(id)
		val held = Held(p.level, chunksOf(floor(p.x), floor(p.z)))
		val previous = book.set(id, held, now)
		if (previous == held) return
		FuseController.holdChunks(p.level, held.chunks, true)
		if (previous != null) FuseController.holdChunks(previous.level, previous.chunks, false)
	}

	fun hasPreload(player: UUID): Boolean = book.get(player) != null

	fun release(player: UUID) {
		pending.remove(player)
		book.take(player)?.let { FuseController.holdChunks(it.level, it.chunks, false) }
	}

	fun onServerTick(server: MinecraftServer) {
		if (pending.isNotEmpty()) {
			val now = server.tickCount.toLong()
			pending.entries.removeIf { (id, p) ->
				val player = server.playerList.getPlayer(id)
				player == null || player.level() !== p.level
			}
			for (id in pending.keys.toList()) flush(id, now)
		}
		for ((_, held) in book.takeExpired(server.tickCount.toLong())) {
			FuseController.holdChunks(held.level, held.chunks, false)
		}
		if (book.size == 0) return
		val gone = book.takeWhere { id, held ->
			val p = server.playerList.getPlayer(id)
			p == null || p.level() !== held.level
		}
		for ((_, held) in gone) FuseController.holdChunks(held.level, held.chunks, false)
	}

	fun onLevelUnload(level: ServerLevel) {
		pending.values.removeIf { it.level === level }
		for ((_, held) in book.takeWhere { _, held -> held.level === level }) {
			FuseController.holdChunks(level, held.chunks, false)
		}
	}

	fun onServerStopping() {
		pending.clear()
		for ((_, held) in book.takeWhere { _, _ -> true }) {
			FuseController.holdChunks(held.level, held.chunks, false)
		}
	}
}
