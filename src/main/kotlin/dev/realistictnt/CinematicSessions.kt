package dev.realistictnt

import dev.realistictnt.core.BlastPerfProfiler
import dev.realistictnt.core.CineEndReason
import dev.realistictnt.core.CinePlan
import dev.realistictnt.core.CinematicTracker
import dev.realistictnt.core.TicketRefCounter
import dev.realistictnt.core.V3
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.Entity
import net.minecraft.world.level.ChunkPos
import net.minecraft.world.phys.Vec3
import java.util.UUID
import kotlin.math.floor

/**
 * Server side of the cinematic strike camera. While a player's cinematic runs, the chunk tracking view
 * and the entity tracking distance of that player are centred on a server-chosen anchor instead of the
 * body (see ChunkMapCinematicMixin and TrackedEntityCinematicMixin), so the client receives the world
 * around the shot. The body stays put and keeps its own chunk ticketed. The anchor comes from the
 * player's own strike, never from the client, which can only ask to end the cinematic.
 */
object CinematicSessions {
	private class Ref(
		val player: ServerPlayer,
		val level: ServerLevel,
		val hold: StrikeChunkHolds.Hold,
		val ticketRadius: Int,
	) {
		var health: Float = player.health
		var ticketChunk: ChunkPos? = null
		var leadId: Int = -1
	}

	private val tracker = CinematicTracker<UUID>()
	private val refs = HashMap<UUID, Ref>()

	/** Chunks around the anchor kept loaded for the viewer; capped so a far-sighted client costs bounded work. */
	private const val MAX_TICKET_RADIUS = 12

	private data class TicketKey(val level: ServerLevel, val chunk: ChunkPos, val radius: Int)

	/** Viewers per `(level, chunk, radius)` ticket, so two viewers sharing a chunk never delete each other's ticket. */
	private val tickets = TicketRefCounter<TicketKey>()

	fun isActive(player: ServerPlayer): Boolean = tracker.isActive(player.uuid)

	/** Chunks of view distance this player gets: the smaller of the server's and the client's setting. */
	fun viewChunks(player: ServerPlayer): Int =
		minOf(player.serverLevel().server.playerList.viewDistance, player.requestedViewDistance()).coerceIn(2, 32)

	fun start(player: ServerPlayer, level: ServerLevel, plan: CinePlan, hold: StrikeChunkHolds.Hold) = BlastPerfProfiler.measureAuto(BlastPerfProfiler.Stage.CINEMATIC) {
		val had = tracker.isActive(player.uuid)
		if (had) finish(player.uuid, CineEndReason.REPLACED)
		tracker.start(player.uuid, plan)
		val ref = Ref(player, level, hold, minOf(viewChunks(player), MAX_TICKET_RADIUS))
		refs[player.uuid] = ref
		val initial = sampleStep(player.uuid, ref, plan)
		moveTicket(ref, initial?.anchor ?: tracker.anchorOf(player.uuid)!!)
		ServerPlayNetworking.send(player, CinematicStartPayload(plan))
		if (initial != null) {
			ServerPlayNetworking.send(player, CinematicSyncPayload(initial.sample))
		}
		refresh(ref)
	}

	/** Client asked to leave, or the caller knows the cinematic must stop. Safe to call without a session. */
	fun end(player: ServerPlayer, reason: CineEndReason) = BlastPerfProfiler.measureAuto(BlastPerfProfiler.Stage.CINEMATIC) {
		finish(player.uuid, reason)
	}

	fun onDisconnect(player: ServerPlayer) = BlastPerfProfiler.measureAuto(BlastPerfProfiler.Stage.CINEMATIC) {
		finish(player.uuid, CineEndReason.DISCONNECT)
	}

	fun onLevelUnload(level: ServerLevel) {
		for (id in refs.filterValues { it.level === level }.keys.toList()) finish(id, CineEndReason.DIMENSION)
		tickets.clearWhere { it.level === level }
	}

	fun onServerStopping() {
		for (id in refs.keys.toList()) finish(id, CineEndReason.SERVER_STOP)
		tickets.clear()
	}

	/** Chunk the player's tracking view is centred on instead of the body, or null for normal tracking. Mixin hook. */
	@JvmStatic
	fun anchorChunk(player: ServerPlayer, level: ServerLevel): ChunkPos? {
		val a = anchorIn(player, level) ?: return null
		return ChunkPos(floor(a.x).toInt() shr 4, floor(a.z).toInt() shr 4)
	}

	/** Position entity tracking measures this player's distance from instead of the body, or null. Mixin hook. */
	@JvmStatic
	fun anchorPos(player: ServerPlayer, level: ServerLevel): Vec3? {
		val a = anchorIn(player, level) ?: return null
		return Vec3(a.x, a.y, a.z)
	}

	/** Where the player watches from: the anchor during a cinematic, else the body. */
	fun viewPos(player: ServerPlayer): Vec3 = anchorPos(player, player.serverLevel()) ?: player.position()

	private fun anchorIn(player: ServerPlayer, level: ServerLevel): V3? {
		if (refs.isEmpty()) return null
		val ref = refs[player.uuid] ?: return null
		if (ref.level !== level || ref.player !== player) return null
		return tracker.anchorOf(player.uuid)
	}

	/** Runs after the blast tick so the sample sees this tick's blasts. */
	fun onLevelTick(level: ServerLevel) {
		if (refs.isEmpty()) return
		for ((id, ref) in refs.entries.filter { it.value.level === level }.map { it.key to it.value }) {
			val player = ref.player
			val reason = when {
				player.isRemoved || !player.isAlive -> CineEndReason.DEATH
				player.level() !== ref.level -> CineEndReason.DIMENSION
				player.health < ref.health - 0.001f -> CineEndReason.HURT
				else -> null
			}
			if (reason != null) {
				finish(id, reason)
				continue
			}
			ref.health = player.health
			val plan = tracker.planOf(id) ?: continue
			val step = sampleStep(id, ref, plan) ?: continue
			ServerPlayNetworking.send(player, CinematicSyncPayload(step.sample))
			if (step.finished) {
				finish(id, if (step.sample.detonated) CineEndReason.FINISHED else CineEndReason.TIMEOUT)
			} else if (step.anchorChunkChanged) {
				moveTicket(ref, step.anchor)
				refresh(ref)
			}
		}
	}

	private fun sampleStep(id: UUID, ref: Ref, plan: CinePlan): CinematicTracker.Step? {
		val hold = ref.hold
		val aircraft = hold.aircraft.filter { !it.isRemoved }
		val lead = pickLead(ref, aircraft)
		ref.leadId = lead?.id ?: -1
		val payload = hold.carriers.firstOrNull { !it.isRemoved && hold.aircraft.none { a -> a === it } }
		val blast = BlastEngine.blasts.filter { it.id in hold.blastIds }.maxByOrNull { it.id }
		val pending = aircraft.count { it is StukaEntity && it.phase() <= StukaEntity.Phase.DIVE }
		val formationCenter = if (plan.formation > 1 && aircraft.isNotEmpty()) {
			var sx = 0.0
			var sy = 0.0
			var sz = 0.0
			for (a in aircraft) {
				sx += a.x
				sy += a.y
				sz += a.z
			}
			val inv = 1.0 / aircraft.size.toDouble()
			V3(sx * inv, sy * inv, sz * inv)
		} else {
			null
		}
		return tracker.update(
			id,
			lead = lead?.let { V3(it.x, it.y, it.z) },
			payload = payload?.let { V3(it.x, it.y, it.z) },
			effect = blast?.let { V3(it.center[0], it.center[1], it.center[2]) },
			pending = pending,
			over = !StrikeChunkHolds.isHeld(hold),
			leadId = ref.leadId,
			payloadId = payload?.id ?: -1,
			blastId = blast?.id ?: -1L,
			formationCenter = formationCenter,
		)
	}

	/**
	 * Sticky lead selection: holds onto the active diving/pulling-out Stuka until it departs so the
	 * camera never snaps erratically between circling or diving aircraft in a formation.
	 */
	private fun pickLead(ref: Ref, aircraft: List<Entity>): Entity? {
		if (aircraft.size <= 1) return aircraft.firstOrNull()
		val previous = if (ref.leadId >= 0) aircraft.firstOrNull { it.id == ref.leadId } else null
		if (previous is StukaEntity) {
			val p = previous.phase()
			if (p == StukaEntity.Phase.ROLL_IN || p == StukaEntity.Phase.DIVE || p == StukaEntity.Phase.PULL_OUT) {
				return previous
			}
			val anyDiving = aircraft.any { it is StukaEntity && (it.phase() == StukaEntity.Phase.ROLL_IN || it.phase() == StukaEntity.Phase.DIVE) }
			if (p == StukaEntity.Phase.APPROACH && !anyDiving) {
				return previous
			}
		} else if (previous != null) {
			return previous
		}
		// hold.aircraft is ordered by slotIndex (dive order); pick the most active phase in slot order.
		return aircraft.firstOrNull { it is StukaEntity && it.phase() == StukaEntity.Phase.DIVE }
			?: aircraft.firstOrNull { it is StukaEntity && it.phase() == StukaEntity.Phase.ROLL_IN }
			?: aircraft.firstOrNull { it is StukaEntity && it.phase() == StukaEntity.Phase.PULL_OUT }
			?: aircraft.firstOrNull { it is StukaEntity && it.phase() == StukaEntity.Phase.APPROACH }
			?: aircraft.firstOrNull()
	}

	private fun finish(id: UUID, reason: CineEndReason) {
		val ref = refs.remove(id) ?: return
		tracker.end(id, reason)
		val player = ref.player
		if (reason != CineEndReason.SERVER_STOP) releaseTicket(ref)
		val gone = reason == CineEndReason.DISCONNECT || reason == CineEndReason.SERVER_STOP
		if (!gone && reason != CineEndReason.REPLACED && !player.isRemoved) {
			ServerPlayNetworking.send(player, CinematicStopPayload())
		}
		// Normal tracking is back as soon as the anchor is gone: resend entities around the body.
		if (!gone && !player.isRemoved && player.level() === ref.level) refresh(ref)
	}

	private fun refresh(ref: Ref) {
		ref.level.chunkSource.chunkMap.move(ref.player)
	}

	private fun acquire(level: ServerLevel, chunk: ChunkPos, radius: Int) {
		if (tickets.acquire(TicketKey(level, chunk, radius))) {
			level.chunkSource.addRegionTicket(ModContent.CINEMATIC_TICKET, chunk, radius, chunk)
		}
	}

	private fun release(level: ServerLevel, chunk: ChunkPos, radius: Int) {
		if (tickets.release(TicketKey(level, chunk, radius))) {
			level.chunkSource.removeRegionTicket(ModContent.CINEMATIC_TICKET, chunk, radius, chunk)
		}
	}

	private fun moveTicket(ref: Ref, anchor: V3) = BlastPerfProfiler.measureAuto(BlastPerfProfiler.Stage.TICKETS) {
		val next = ChunkPos(floor(anchor.x).toInt() shr 4, floor(anchor.z).toInt() shr 4)
		val prev = ref.ticketChunk
		if (prev == next) return@measureAuto
		acquire(ref.level, next, ref.ticketRadius)
		ref.ticketChunk = next
		if (prev != null) release(ref.level, prev, ref.ticketRadius)
	}

	private fun releaseTicket(ref: Ref) = BlastPerfProfiler.measureAuto(BlastPerfProfiler.Stage.TICKETS) {
		val prev = ref.ticketChunk ?: return@measureAuto
		ref.ticketChunk = null
		release(ref.level, prev, ref.ticketRadius)
	}
}
