package dev.realistictnt

import dev.realistictnt.core.Int2
import dev.realistictnt.core.PreloadBook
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
 */
object TargetPreload {
	const val TTL_TICKS = 1200L
	/** Chunks around the target; the strike hold covers 1, the cinematic anchor and the blast need a bit more. */
	const val RADIUS = 2

	private class Held(val level: ServerLevel, val chunks: List<Int2>) {
		override fun equals(other: Any?) = other is Held && other.level === level && other.chunks == chunks
		override fun hashCode() = chunks.hashCode()
	}

	private val book = PreloadBook<UUID, Held>(TTL_TICKS)

	/** Ticks between preloads per player: spamming new targets must not turn into a worldgen flood. */
	const val MIN_INTERVAL_TICKS = 40L
	private val lastRequest = HashMap<UUID, Long>()

	fun chunksOf(x: Double, z: Double): List<Int2> =
		StrikeTargeting.chunkPath(x, z, x, z, pad = RADIUS)

	/** Validated by the caller (coordinates, dimension, world border). */
	fun request(player: ServerPlayer, level: ServerLevel, x: Double, z: Double) {
		val now = level.server.tickCount.toLong()
		val last = lastRequest[player.uuid]
		// shortcut: a target picked inside the interval is not preloaded; the strike still loads it when it fires.
		if (last != null && now - last in 0 until MIN_INTERVAL_TICKS) return
		lastRequest[player.uuid] = now
		val held = Held(level, chunksOf(floor(x), floor(z)))
		val previous = book.set(player.uuid, held, level.server.tickCount.toLong())
		if (previous == held) return
		FuseController.holdChunks(level, held.chunks, true)
		if (previous != null) FuseController.holdChunks(previous.level, previous.chunks, false)
	}

	fun hasPreload(player: UUID): Boolean = book.get(player) != null

	fun release(player: UUID) {
		lastRequest.remove(player)
		book.take(player)?.let { FuseController.holdChunks(it.level, it.chunks, false) }
	}

	fun onServerTick(server: MinecraftServer) {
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
		for ((_, held) in book.takeWhere { _, held -> held.level === level }) {
			FuseController.holdChunks(level, held.chunks, false)
		}
	}
}
