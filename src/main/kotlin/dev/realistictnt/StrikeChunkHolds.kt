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
	class Hold(
		val level: ServerLevel,
		val chunks: List<Int2>,
		val player: UUID,
		val carriers: MutableList<Entity>,
		/** Far part of the blast area: kept loaded, not simulated. */
		val area: List<Int2> = emptyList(),
	) {
		val blastIds = mutableListOf<Long>()
		val aircraft: List<Entity> = carriers.toList()
	}

	private val holds = mutableListOf<Hold>()

	// Vanilla coalesces equal tickets. Keep each owner's position so overlapping flights share safely.
	private data class TicketKey(val level: ServerLevel, val chunk: ChunkPos, val radius: Int)
	private val entityTickets = mutableMapOf<Entity, TicketKey>()
	private val ticketCounts = HashMap<TicketKey, Int>()

	private fun ticketRadiusFor(plane: Entity): Int =
		if (plane is StukaEntity) 2 else CargoPlaneEntity.TICKET_RADIUS

	private fun acquireTicket(key: TicketKey) {
		val prev = ticketCounts[key] ?: 0
		ticketCounts[key] = prev + 1
		if (prev == 0) {
			key.level.chunkSource.addRegionTicket(ModContent.CARGO_PLANE_TICKET, key.chunk, key.radius, key.chunk)
		}
		key.level.resetEmptyTime()
	}

	private fun releaseTicket(key: TicketKey) {
		val prev = ticketCounts[key] ?: return
		if (prev <= 1) {
			ticketCounts.remove(key)
			key.level.chunkSource.removeRegionTicket(ModContent.CARGO_PLANE_TICKET, key.chunk, key.radius, key.chunk)
		} else {
			ticketCounts[key] = prev - 1
		}
	}

	fun followAircraft(level: ServerLevel, plane: Entity) = trackEntity(level, plane, ticketRadiusFor(plane))

	/** Keep a remotely armed fuse ticking even when its operator leaves simulation distance. */
	fun holdRemoteFuse(level: ServerLevel, bomb: Entity) = trackEntity(level, bomb, 2)

	private fun trackEntity(level: ServerLevel, entity: Entity, radius: Int) = BlastPerfProfiler.measureAuto(BlastPerfProfiler.Stage.TICKETS) {
		if (entity.isRemoved) return@measureAuto
		val chunk = entity.chunkPosition()
		val prev = entityTickets[entity]
		if (prev != null && prev.chunk == chunk && prev.radius == radius && prev.level === level) return@measureAuto
		val next = TicketKey(level, chunk, radius)
		entityTickets[entity] = next
		acquireTicket(next)
		if (prev != null) releaseTicket(prev)
	}

	fun forgetAircraft(plane: Entity) = releaseEntityTicket(plane)

	private fun releaseEntityTicket(entity: Entity) = BlastPerfProfiler.measureAuto(BlastPerfProfiler.Stage.TICKETS) {
		val previous = entityTickets.remove(entity) ?: return@measureAuto
		releaseTicket(previous)
	}

	// Bound outstanding ticket work even when an item has zero cooldown.
	fun canLaunch(player: UUID): Boolean = holds.size < 16 && holds.count { it.player == player } < 4

	fun hold(level: ServerLevel, chunks: List<Int2>, player: UUID, planes: List<Entity>, area: List<Int2> = emptyList()): Hold {
		FuseController.holdChunks(level, chunks, true)
		FuseController.holdAreaChunks(level, area, true)
		// The strike's own hold is in place: the notebook preload is no longer needed.
		TargetPreload.release(player)
		return Hold(level, chunks, player, planes.toMutableList(), area).also { holds.add(it) }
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
		for ((entity, ticket) in entityTickets.entries.toList()) {
			if (ticket.level !== level) continue
			if (entity.isRemoved || entity.level() !== level) releaseEntityTicket(entity)
			else if (entity.chunkPosition() != ticket.chunk) trackEntity(level, entity, ticket.radius)
		}
		if (entityTickets.values.any { it.level === level } || holds.any { it.level === level }) {
			level.resetEmptyTime()
		}
		if (holds.isEmpty()) return
		val live = BlastEngine.blasts.mapTo(HashSet()) { it.id }
		holds.removeAll { hold ->
			if (hold.level !== level) return@removeAll false
			// Done once every aircraft or bomb is gone and every blast it caused is over.
			val done = hold.carriers.all { it.isRemoved } && hold.blastIds.none { it in live }
			if (done) {
				FuseController.holdChunks(level, hold.chunks, false)
				FuseController.holdAreaChunks(level, hold.area, false)
			}
			done
		}
	}

	fun onLevelUnload(level: ServerLevel) {
		TargetPreload.onLevelUnload(level)
		entityTickets.filterValues { it.level === level }.keys.forEach(::releaseEntityTicket)
		val it = ticketCounts.entries.iterator()
		while (it.hasNext()) {
			val (key, _) = it.next()
			if (key.level === level) {
				level.chunkSource.removeRegionTicket(ModContent.CARGO_PLANE_TICKET, key.chunk, key.radius, key.chunk)
				it.remove()
			}
		}
		holds.removeAll {
			if (it.level !== level) return@removeAll false
			FuseController.holdChunks(level, it.chunks, false)
			FuseController.holdAreaChunks(level, it.area, false)
			true
		}
	}

	fun onServerStopping() {
		for (level in (entityTickets.values.map { it.level } + holds.map { it.level }).toSet()) onLevelUnload(level)
		TargetPreload.onServerStopping()
	}
}
