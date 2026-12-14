package dev.realistictnt

import dev.realistictnt.core.BlastConfig
import dev.realistictnt.core.BlastConstants
import dev.realistictnt.core.BlastMath
import dev.realistictnt.core.BlastPerfProfiler
import dev.realistictnt.core.FuseState
import dev.realistictnt.core.Int2
import dev.realistictnt.core.Int3
import net.minecraft.core.BlockPos
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.server.level.TicketType
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.item.PrimedTnt
import net.minecraft.world.level.ChunkPos
import net.minecraft.world.phys.AABB
import java.util.Comparator
import java.util.UUID
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

object FuseController {
	private data class PendingRelease(
		val dimension: String,
		val chunks: List<Int2>,
	)

	private data class Counted(
		val secs: Int,
		val fuseId: Long,
		val at: Long,
	)

	private val fuses: MutableList<FuseState> = mutableListOf()
	private val releases: MutableList<PendingRelease> = mutableListOf()
	private val counted: MutableMap<UUID, Counted> = HashMap()
	private val chunkRefCounts: MutableMap<String, MutableMap<Int2, Int>> = HashMap()
	private var nextFuseId: Long = 1L
	private var suppressEntityLoad: Boolean = false

	private var fuseTicketType: TicketType<ChunkPos> = TicketType.create(
		"${RealisticTnt.MOD_ID}_fuse",
		Comparator.comparingLong(ChunkPos::toLong)
	)

	/**
	 * Keeps the far part of a strike's blast area loaded without simulating it. Simulating ~1,000 chunks
	 * (every mob, dropped item and random tick in them) for the whole life of a megaton crater halved the
	 * server's tick rate; the crater only needs the chunks loaded to write blocks into them.
	 * In 1.21.1 addRegionTicket uses level = 33 - radius, so radius 0 holds FullChunkStatus.FULL (loaded, not ticking).
	 */
	private var areaTicketType: TicketType<ChunkPos> = TicketType.create(
		"${RealisticTnt.MOD_ID}_blast_area",
		Comparator.comparingLong(ChunkPos::toLong)
	)
	private val areaRefCounts: MutableMap<String, MutableMap<Int2, Int>> = HashMap()
	var usingPortalFallback: Boolean = false
		private set

	fun initTicketType() {
		// TicketType instances are created via TicketType.create in 1.21.1 (no BuiltInRegistries.TICKET_TYPE).
		usingPortalFallback = false
	}

	fun <T> withFixedFuseSuppress(block: () -> T): T {
		val prev = suppressEntityLoad
		suppressEntityLoad = true
		return try {
			block()
		} finally {
			suppressEntityLoad = prev
		}
	}

	fun onEntityLoad(entity: Entity, level: ServerLevel) {
		BlastPerfProfiler.measureAuto(BlastPerfProfiler.Stage.FUSES) {
			if (suppressEntityLoad || entity !is PrimedTnt) return@measureAuto
			if (fuses.any { it.entityId == entity.id }) return@measureAuto
			val worth = entity.getAttached(ModAttachments.WORTH)
				?: (entity.blockState.block as? ValuedTntBlock)?.worth
				?: 1L
			val cell = Int3(
				floor(entity.x).toInt(),
				floor(entity.y).toInt(),
				floor(entity.z).toInt()
			)
			followLitInner(level, cell, worth, fixedFuse = null, entityId = entity.id)
		}
	}

	fun followLitFixed(
		level: ServerLevel,
		cell: Int3,
		lit: Long,
		fixedFuse: Int,
		entityId: Int,
		remoteUnloaded: Boolean = false,
	) {
		followLitInner(level, cell, lit, fixedFuse = fixedFuse, entityId = entityId, remoteUnloaded = remoteUnloaded)
	}

	private fun followLitInner(
		level: ServerLevel,
		cell: Int3,
		lit: Long,
		fixedFuse: Int?,
		entityId: Int?,
		remoteUnloaded: Boolean = false,
	) {
		val dimension = WorldOps.dimensionId(level)
		val existing = burningMassOf(dimension, cell)
		if (existing != null) {
			existing.sweep = BlastConstants.FIND_TICKS
			if (fixedFuse != null && existing.left > fixedFuse) {
				existing.total = fixedFuse
				existing.left = fixedFuse
				existing.entityId?.let { id ->
					(level.getEntity(id) as? PrimedTnt)?.fuse = fixedFuse.coerceIn(1, Short.MAX_VALUE.toInt())
				}
			}
			return
		}

		val (cluster, worth) = BlastMath.tntCluster(cell, BlastConfig.get().maxFold) { p ->
			WorldOps.blockName(level, p.x, p.y, p.z)
		}
		val mass = BlastMath.massOf(cluster, worth, cell, lit)
		val total = if (fixedFuse != null) {
			fixedFuse
		} else {
			val stretched = BlastMath.fuseTicks(mass.toFloat())
			if (stretched <= BlastConstants.FUSE_TICKS) return
			stretched
		}

		val cellsSet = cluster.toHashSet()
		val reached = fuses
			.filter { it.dimension == dimension && it.gone == null && BlastMath.sameMass(cellsSet, cell, it.pos) }
			.minByOrNull { it.left }

		if (reached != null) {
			reached.sweep = BlastConstants.FIND_TICKS
			reached.cells.addAll(cluster)
			val (lo, hi) = BlastMath.boundsOf(cluster, cell)
			reached.lo = Int3(min(reached.lo.x, lo.x), min(reached.lo.y, lo.y), min(reached.lo.z, lo.z))
			reached.hi = Int3(max(reached.hi.x, hi.x), max(reached.hi.y, hi.y), max(reached.hi.z, hi.z))
			if (fixedFuse != null && reached.left > fixedFuse) {
				reached.total = fixedFuse
				reached.left = fixedFuse
				reached.entityId?.let { id ->
					(level.getEntity(id) as? PrimedTnt)?.fuse = fixedFuse.coerceIn(1, Short.MAX_VALUE.toInt())
				}
			}
			return
		}

		val (lo, hi) = BlastMath.boundsOf(cluster, cell)
		val holdChunks = if (remoteUnloaded) {
			val seen = HashSet<Int2>()
			val list = ArrayList<Int2>(9)
			val cx = cell.x shr 4
			val cz = cell.z shr 4
			for (dx in -1..1) {
				for (dz in -1..1) {
					val c = Int2(cx + dx, cz + dz)
					if (seen.add(c)) list.add(c)
				}
			}
			for (p in cluster) {
				val c = Int2(p.x shr 4, p.z shr 4)
				if (seen.add(c)) list.add(c)
			}
			list
		} else {
			BlastMath.holdArea(cell, cluster, mass).toMutableList()
		}
		val fuse = FuseState(
			id = nextFuseId++,
			dimension = dimension,
			pos = cell,
			mass = mass,
			lo = lo,
			hi = hi,
			cells = cluster.toMutableSet(),
			total = total,
			left = total,
			entityId = entityId,
			chunks = holdChunks,
		)
		if (entityId != null) {
			(level.getEntity(entityId) as? PrimedTnt)?.fuse = total.coerceIn(1, Short.MAX_VALUE.toInt())
		}
		addFuse(fuse)
		if (!fuse.held) {
			fuse.held = true
			for (c in fuse.chunks) {
				holdChunk(level, dimension, c, true)
			}
		}
	}

	/**
	 * Temporarily loads and holds [chunk] if it is not currently loaded, returning true if a temporary
	 * refcounted hold was acquired and must later be released via [releaseRemoteChunkHold].
	 */
	fun ensureChunkLoadedForRemote(level: ServerLevel, chunk: Int2): Boolean {
		if (level.chunkSource.getChunkNow(chunk.x, chunk.z) != null) return false
		val dimension = WorldOps.dimensionId(level)
		holdChunk(level, dimension, chunk, true)
		level.getChunk(chunk.x, chunk.z)
		return true
	}

	fun releaseRemoteChunkHold(level: ServerLevel, chunk: Int2) {
		holdChunk(level, WorldOps.dimensionId(level), chunk, false)
	}

	/** Refcounted hold ([on]) or release of [chunks], shared with lit fuses so neither drops the other's ticket. */
	fun holdChunks(level: ServerLevel, chunks: Collection<Int2>, on: Boolean) {
		val dimension = WorldOps.dimensionId(level)
		for (c in chunks) holdChunk(level, dimension, c, on)
	}

	/** Like [holdChunks], but the chunks are only kept loaded, not simulated (see [areaTicketType]). */
	fun holdAreaChunks(level: ServerLevel, chunks: Collection<Int2>, on: Boolean) = BlastPerfProfiler.measureAuto(BlastPerfProfiler.Stage.TICKETS) {
		if (usingPortalFallback) {
			holdChunks(level, chunks, on)
			return@measureAuto
		}
		val counts = areaRefCounts.getOrPut(WorldOps.dimensionId(level)) { HashMap() }
		for (chunk in chunks) {
			val prev = counts[chunk] ?: 0
			if (on) {
				counts[chunk] = prev + 1
				if (prev == 0) {
					val cp = ChunkPos(chunk.x, chunk.z)
					level.chunkSource.addRegionTicket(areaTicketType, cp, 0, cp)
				}
			} else if (prev > 0) {
				if (prev == 1) {
					counts.remove(chunk)
					val cp = ChunkPos(chunk.x, chunk.z)
					level.chunkSource.removeRegionTicket(areaTicketType, cp, 0, cp)
				} else {
					counts[chunk] = prev - 1
				}
			}
		}
	}

	private fun burningMassOf(dimension: String, cell: Int3): FuseState? =
		fuses
			.filter { it.dimension == dimension && it.gone == null && BlastMath.inBox(it.lo, it.hi, cell, 2) }
			.filter { it.pos == cell || BlastMath.sameMass(it.cells, it.pos, cell) }
			.minByOrNull { it.left }

	private fun addFuse(fuse: FuseState) {
		if (fuses.size >= BlastConstants.MAX_FUSES) {
			val dropIdx = fuses.indexOfFirst { it.gone != null }
				.takeIf { it >= 0 }
				?: fuses.indexOfFirst { !it.held }.takeIf { it >= 0 }
				?: 0
			val dropped = fuses.removeAt(dropIdx)
			if (dropped.held && dropped.chunks.isNotEmpty()) {
				releases.add(PendingRelease(dropped.dimension, dropped.chunks.toList()))
			}
		}
		fuses.add(fuse)
	}

	fun followedTntIds(): Set<Int> {
		val ids = HashSet<Int>()
		for (f in fuses) {
			if (f.gone == null) {
				f.entityId?.let { ids.add(it) }
			}
		}
		return ids
	}

	fun onLevelTick(level: ServerLevel) {
		val dimension = WorldOps.dimensionId(level)
		if ((chunkRefCounts[dimension]?.isNotEmpty() == true) || (areaRefCounts[dimension]?.isNotEmpty() == true)) {
			level.resetEmptyTime()
		}
		followFuses(level, dimension)
		countdown(level, dimension)
	}

	private fun followFuses(level: ServerLevel, dimension: String) {
		val toRelease = mutableListOf<List<Int2>>()
		val relIt = releases.iterator()
		while (relIt.hasNext()) {
			val r = relIt.next()
			if (r.dimension == dimension) {
				toRelease.add(r.chunks)
				relIt.remove()
			}
		}

		val digging = BlastEngine.blasts
			.filter { it.dimension == dimension && it.big }
			.mapNotNull { BlastMath.stillDigging(it) }

		fun diggingNear(pos: Int3): Boolean {
			val at = doubleArrayOf(pos.x.toDouble() + 0.5, pos.y.toDouble(), pos.z.toDouble() + 0.5)
			return digging.any { (center, reach) -> BlastMath.distance(center, at) <= reach }
		}

		val toHold = mutableListOf<List<Int2>>()
		val claimed = HashSet<Int>()

		val fit = fuses.iterator()
		while (fit.hasNext()) {
			val f = fit.next()
			if (f.dimension != dimension) continue
			f.age += 1
			f.gone = f.gone?.let { it + 1 }

			val lost = f.entityId == null && f.gone == null && f.age > BlastConstants.FIND_TICKS
			val stuck = f.age.toLong() > f.total.toLong() + BlastConstants.HOLD_MAX_TICKS.toLong()
			val done = lost || stuck || (f.gone?.let { g ->
				g >= BlastConstants.HOLD_MAX_TICKS || (g >= BlastConstants.HOLD_AFTER_TICKS && !diggingNear(f.pos))
			} ?: false)

			if (done) {
				if (f.held && f.chunks.isNotEmpty()) {
					toRelease.add(f.chunks.toList())
					f.chunks.clear()
				}
				fit.remove()
				continue
			}

			if (!f.held) {
				f.held = true
				toHold.add(f.chunks.toList())
			} else if (usingPortalFallback) {
				// Refresh tickets if fallback is ever used.
				for (c in f.chunks) {
					val cp = ChunkPos(c.x, c.z)
					level.chunkSource.addRegionTicket(fuseTicketType, cp, 2, cp)
				}
			}

			val eid = f.entityId
			if (eid != null && f.gone == null) {
				claimed.add(eid)
			}
		}

		for (chunks in toRelease) {
			for (chunk in chunks) {
				holdChunk(level, dimension, chunk, true.not())
			}
		}
		for (chunks in toHold) {
			for (chunk in chunks) {
				holdChunk(level, dimension, chunk, true)
			}
		}

		for (f in fuses) {
			if (f.dimension != dimension) continue
			val eid = f.entityId
			if (eid != null && f.gone == null) {
				val entity = level.getEntity(eid) as? PrimedTnt
				if (entity != null && !entity.isRemoved) {
					f.left = entity.fuse
					val chunk = Int2(floor(entity.x).toInt() shr 4, floor(entity.z).toInt() shr 4)
					if (!f.chunks.contains(chunk)) {
						f.chunks.add(chunk)
						holdChunk(level, dimension, chunk, true)
					}
				} else if (entity != null) {
					f.left = 0
					f.gone = 0
				} else if (level.isPositionEntityTicking(BlockPos(f.pos.x, f.pos.y, f.pos.z)) && f.age > BlastConstants.FIND_TICKS) {
					f.left = 0
					f.gone = 0
				} else {
					f.left = (f.total - f.age).coerceAtLeast(1)
				}
			} else if (eid == null && f.gone == null) {
				f.left = f.total - f.age
				val ax = f.pos.x.toDouble() + 0.5
				val ay = f.pos.y.toDouble()
				val az = f.pos.z.toDouble() + 0.5
				val near = level.getEntitiesOfClass(
					PrimedTnt::class.java,
					AABB(ax - 1.5, ay - 1.0, az - 1.5, ax + 1.5, ay + 2.0, az + 1.5)
				) { !claimed.contains(it.id) }
				val nearest = near.minByOrNull { it.distanceToSqr(ax, ay, az) }
				if (nearest != null) {
					val clamped = f.left.coerceIn(1, Short.MAX_VALUE.toInt())
					nearest.fuse = clamped
					f.entityId = nearest.id
					f.left = clamped
					claimed.add(nearest.id)
				}
			}

			if (f.gone == null && f.sweep > 0) {
				f.sweep -= 1
				if (f.left > 0) {
					val box = AABB(
						f.lo.x.toDouble() - 2.0, f.lo.y.toDouble() - 2.0, f.lo.z.toDouble() - 2.0,
						f.hi.x.toDouble() + 3.0, f.hi.y.toDouble() + 3.0, f.hi.z.toDouble() + 3.0
					)
					val near = level.getEntitiesOfClass(PrimedTnt::class.java, box) { !claimed.contains(it.id) }
					val clamped = f.left.coerceIn(1, Short.MAX_VALUE.toInt())
					for (tnt in near) {
						if (tnt.fuse != clamped) {
							tnt.fuse = clamped
						}
					}
				}
			}
		}
	}

	private fun holdChunk(level: ServerLevel, dimension: String, chunk: Int2, on: Boolean) = BlastPerfProfiler.measureAuto(BlastPerfProfiler.Stage.TICKETS) {
		val counts = chunkRefCounts.getOrPut(dimension) { HashMap() }
		val prev = counts[chunk] ?: 0
		if (on) {
			counts[chunk] = prev + 1
			if (prev == 0) {
				val cp = ChunkPos(chunk.x, chunk.z)
				level.chunkSource.addRegionTicket(fuseTicketType, cp, 2, cp)
			}
		} else if (prev > 0) {
			val next = prev - 1
			if (next == 0) {
				counts.remove(chunk)
				val cp = ChunkPos(chunk.x, chunk.z)
				level.chunkSource.removeRegionTicket(fuseTicketType, cp, 2, cp)
			} else {
				counts[chunk] = next
			}
		}
	}

	private fun countdown(level: ServerLevel, dimension: String) {
		val players = level.players()
		if (players.isEmpty()) return
		val now = level.gameTime
		val server = level.server
		val rate = server.tickRateManager().tickrate()
		val mspt = server.averageTickTimeNanos.toDouble() / 1_000_000.0
		val tps = BlastMath.keptRate(rate, mspt)

		for (player in players) {
			val at = doubleArrayOf(player.x, player.y, player.z)
			val uuid = player.uuid
			val last = counted[uuid]
			val shown = fuses
				.filter { it.dimension == dimension && it.entityId != null && it.gone == null && it.left > 0 }
				.filter { f ->
					val reach = BlastMath.destructionShockRange(min(f.mass.toFloat(), BlastConstants.MAX_YIELD))
					val center = doubleArrayOf(f.pos.x.toDouble() + 0.5, f.pos.y.toDouble(), f.pos.z.toDouble() + 0.5)
					BlastMath.distance(at, center) <= reach * 4.0 + BlastConstants.COUNTDOWN_MARGIN
				}
				.maxWithOrNull(compareBy<FuseState> { it.mass }.thenByDescending { it.left })

			if (shown == null) {
				if (last != null) {
					counted.remove(uuid)
					val goneFuse = fuses.firstOrNull { it.id == last.fuseId && it.gone != null }
					val text = if (goneFuse != null) {
						val center = doubleArrayOf(goneFuse.pos.x.toDouble() + 0.5, goneFuse.pos.y.toDouble(), goneFuse.pos.z.toDouble() + 0.5)
						BlastMath.wentOffText(goneFuse.mass, BlastMath.distance(at, center))
					} else {
						""
					}
					player.displayClientMessage(Component.literal(text).withStyle { it.withColor(0xFFAA00) }, true)
				}
				continue
			}

			var secs = BlastMath.countdownSecs(shown.left, tps)
			if (last == null) {
				counted[uuid] = Counted(secs, shown.id, now)
				val text = BlastMath.countdownText(shown.mass, secs)
				player.displayClientMessage(Component.literal(text).withStyle { it.withColor(0xFF5555) }, true)
				continue
			}
			val same = last.fuseId == shown.id
			if (same) {
				secs = min(secs, last.secs)
			}
			val changed = !same || last.secs != secs
			val due = (now - last.at) >= BlastConstants.COUNTDOWN_RESEND
			if (changed || due) {
				counted[uuid] = Counted(secs, shown.id, now)
				val text = BlastMath.countdownText(shown.mass, secs)
				player.displayClientMessage(Component.literal(text).withStyle { it.withColor(0xFF5555) }, true)
			} else {
				counted[uuid] = last.copy(secs = secs)
			}
		}
	}

	fun onPlayerDisconnect(player: ServerPlayer) {
		counted.remove(player.uuid)
	}

	fun onLevelUnload(level: ServerLevel) {
		val dimension = WorldOps.dimensionId(level)
		fuses.removeAll { it.dimension == dimension }
		releases.removeAll { it.dimension == dimension }
		chunkRefCounts.remove(dimension)?.keys?.forEach { c ->
			val cp = ChunkPos(c.x, c.z)
			level.chunkSource.removeRegionTicket(fuseTicketType, cp, 2, cp)
		}
		areaRefCounts.remove(dimension)?.keys?.forEach { c ->
			val cp = ChunkPos(c.x, c.z)
			level.chunkSource.removeRegionTicket(areaTicketType, cp, 0, cp)
		}
	}

	fun onServerStopping() {
		fuses.clear()
		releases.clear()
		counted.clear()
		chunkRefCounts.clear()
		areaRefCounts.clear()
	}
}
