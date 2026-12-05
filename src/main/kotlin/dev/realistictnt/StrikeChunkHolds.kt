package dev.realistictnt

import dev.realistictnt.core.Int2
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.entity.Entity
import net.minecraft.world.level.ChunkPos
import java.util.UUID

/** One reservation follows its aircraft, then its payload, then its actual (possibly merged) blast. */
object StrikeChunkHolds {
	private class Hold(val level: ServerLevel, val chunks: List<Int2>, val player: UUID, var carrier: Entity?) {
		var blastId: Long? = null
	}

	private val holds = mutableListOf<Hold>()

	// Vanilla coalesces equal tickets. Keep each owner's position so overlapping flights share safely.
	private val aircraft = mutableMapOf<Entity, ChunkPos>()

	fun followAircraft(level: ServerLevel, plane: Entity) {
		// A Stuka may finish its departure and discard itself in the middle of its movement tick.
		if (plane.isRemoved) return
		val chunk = plane.chunkPosition()
		if (aircraft[plane] == chunk) return
		val previous = aircraft.put(plane, chunk)
		level.chunkSource.addTicketWithRadius(ModContent.CARGO_PLANE_TICKET, chunk, CargoPlaneEntity.TICKET_RADIUS)
		if (previous != null) releaseAircraftChunk(level, previous)
	}

	fun forgetAircraft(plane: Entity) {
		val previous = aircraft.remove(plane) ?: return
		releaseAircraftChunk(plane.level() as ServerLevel, previous)
	}

	private fun releaseAircraftChunk(level: ServerLevel, chunk: ChunkPos) {
		if (aircraft.none { (plane, pos) -> plane.level() === level && pos == chunk }) {
			level.chunkSource.removeTicketWithRadius(ModContent.CARGO_PLANE_TICKET, chunk, CargoPlaneEntity.TICKET_RADIUS)
		}
	}

	// Bound outstanding ticket work even when an item has zero cooldown.
	fun canLaunch(player: UUID): Boolean = holds.size < 16 && holds.count { it.player == player } < 4

	fun hold(level: ServerLevel, chunks: List<Int2>, player: UUID, plane: Entity) {
		FuseController.holdChunks(level, chunks, true)
		holds.add(Hold(level, chunks, player, plane))
	}

	fun onDrop(plane: Entity, bomb: Entity) {
		holds.firstOrNull { it.carrier === plane }?.carrier = bomb
	}

	fun onBlast(source: Entity?, id: Long) {
		if (source == null) return
		val hold = holds.firstOrNull { it.carrier === source } ?: return
		hold.blastId = id
		hold.carrier = null
	}

	fun onLevelTick(level: ServerLevel) {
		// Some world removals call setRemoved directly, bypassing the entity's remove override.
		aircraft.keys.filter { it.level() === level && it.isRemoved }.forEach(::forgetAircraft)
		holds.removeAll { hold ->
			if (hold.level !== level) return@removeAll false
			val done = hold.carrier?.isRemoved ?: BlastEngine.blasts.none { it.id == hold.blastId }
			if (done) FuseController.holdChunks(level, hold.chunks, false)
			done
		}
	}

	fun onLevelUnload(level: ServerLevel) {
		aircraft.keys.filter { it.level() === level }.forEach(::forgetAircraft)
		holds.removeAll {
			if (it.level !== level) return@removeAll false
			FuseController.holdChunks(level, it.chunks, false)
			true
		}
	}

	fun onServerStopping() {
		for (level in (aircraft.keys.map { it.level() as ServerLevel } + holds.map { it.level }).toSet()) onLevelUnload(level)
	}
}
