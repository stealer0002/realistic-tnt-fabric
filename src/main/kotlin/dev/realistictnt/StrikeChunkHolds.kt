package dev.realistictnt

import dev.realistictnt.core.BlastPerfProfiler
import dev.realistictnt.core.Int2
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.entity.Entity
import net.minecraft.world.level.ChunkPos
import java.util.UUID

/** One reservation follows each of its aircraft, then its payload, then its actual (possibly merged) blast. */
object StrikeChunkHolds {
	/** [aircraft] stays as launched; [carriers] swaps each aircraft for its bomb on release (the cinematic camera reads both). */
	class Hold(val level: ServerLevel, val chunks: List<Int2>, val player: UUID, val carriers: MutableList<Entity>) {
		val blastIds = mutableListOf<Long>()
		val aircraft: List<Entity> = carriers.toList()
	}

	private val holds = mutableListOf<Hold>()

	// Vanilla coalesces equal tickets. Keep each owner's position so overlapping flights share safely.
	private data class TicketKey(val level: ServerLevel, val chunk: ChunkPos, val radius: Int)
	private val aircraft = mutableMapOf<Entity, TicketKey>()
	private val ticketCounts = HashMap<TicketKey, Int>()

	private fun ticketRadiusFor(plane: Entity): Int =
		if (plane is StukaEntity) 2 else CargoPlaneEntity.TICKET_RADIUS

	private fun acquireAircraftTicket(key: TicketKey) {
		val prev = ticketCounts[key] ?: 0
		ticketCounts[key] = prev + 1
		if (prev == 0) {
			key.level.chunkSource.addTicketWithRadius(ModContent.CARGO_PLANE_TICKET, key.chunk, key.radius)
		}
	}

	private fun releaseAircraftTicket(key: TicketKey) {
		val prev = ticketCounts[key] ?: return
		if (prev <= 1) {
			ticketCounts.remove(key)
			key.level.chunkSource.removeTicketWithRadius(ModContent.CARGO_PLANE_TICKET, key.chunk, key.radius)
		} else {
			ticketCounts[key] = prev - 1
		}
	}

	fun followAircraft(level: ServerLevel, plane: Entity) = BlastPerfProfiler.measureAuto(BlastPerfProfiler.Stage.TICKETS) {
		// A Stuka may finish its departure and discard itself in the middle of its movement tick.
		if (plane.isRemoved) return@measureAuto
		val chunk = plane.chunkPosition()
		val radius = ticketRadiusFor(plane)
		val prev = aircraft[plane]
		if (prev != null && prev.chunk == chunk && prev.radius == radius && prev.level === level) return@measureAuto
		val next = TicketKey(level, chunk, radius)
		aircraft[plane] = next
		acquireAircraftTicket(next)
		if (prev != null) releaseAircraftTicket(prev)
	}

	fun forgetAircraft(plane: Entity) = BlastPerfProfiler.measureAuto(BlastPerfProfiler.Stage.TICKETS) {
		val previous = aircraft.remove(plane) ?: return@measureAuto
		releaseAircraftTicket(previous)
	}

	// Bound outstanding ticket work even when an item has zero cooldown.
	fun canLaunch(player: UUID): Boolean = holds.size < 16 && holds.count { it.player == player } < 4

	fun hold(level: ServerLevel, chunks: List<Int2>, player: UUID, planes: List<Entity>): Hold {
		FuseController.holdChunks(level, chunks, true)
		// The strike's own hold is in place: the notebook preload is no longer needed.
		TargetPreload.release(player)
		return Hold(level, chunks, player, planes.toMutableList()).also { holds.add(it) }
	}

	/** False once the hold is released (event over, level unloaded). */
	fun isHeld(hold: Hold): Boolean = holds.any { it === hold }

	fun onDrop(plane: Entity, bomb: Entity) {
		for (hold in holds) {
			val i = hold.carriers.indexOfFirst { it === plane }
			if (i >= 0) {
				hold.carriers[i] = bomb
				return
			}
		}
	}

	fun onBlast(source: Entity?, id: Long) {
		if (source == null) return
		for (hold in holds) {
			if (hold.carriers.removeIf { it === source }) {
				hold.blastIds.add(id)
				return
			}
		}
	}

	fun onLevelTick(level: ServerLevel) {
		// Some world removals call setRemoved directly, bypassing the entity's remove override.
		aircraft.keys.filter { it.level() === level && it.isRemoved }.forEach(::forgetAircraft)
		if (holds.isEmpty()) return
		val live = BlastEngine.blasts.mapTo(HashSet()) { it.id }
		holds.removeAll { hold ->
			if (hold.level !== level) return@removeAll false
			// Done once every aircraft or bomb is gone and every blast it caused is over.
			val done = hold.carriers.all { it.isRemoved } && hold.blastIds.none { it in live }
			if (done) FuseController.holdChunks(level, hold.chunks, false)
			done
		}
	}

	fun onLevelUnload(level: ServerLevel) {
		TargetPreload.onLevelUnload(level)
		aircraft.keys.filter { it.level() === level }.forEach(::forgetAircraft)
		val it = ticketCounts.entries.iterator()
		while (it.hasNext()) {
			val (key, _) = it.next()
			if (key.level === level) {
				level.chunkSource.removeTicketWithRadius(ModContent.CARGO_PLANE_TICKET, key.chunk, key.radius)
				it.remove()
			}
		}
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
