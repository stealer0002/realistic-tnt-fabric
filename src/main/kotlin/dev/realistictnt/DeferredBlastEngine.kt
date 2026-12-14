package dev.realistictnt

import dev.realistictnt.core.BlastConfig
import dev.realistictnt.core.BlastMath
import dev.realistictnt.core.BlastPerfProfiler
import dev.realistictnt.core.BlastState
import dev.realistictnt.core.DeferredBlastMath
import dev.realistictnt.core.GlobalBlastBudget
import net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.level.ChunkPos
import net.minecraft.world.level.chunk.LevelChunk
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

object DeferredBlastEngine {
	private val queues: MutableMap<String, MutableList<Long>> = HashMap()
	private val queuedSets: MutableMap<String, MutableSet<Long>> = HashMap()
	private val scanCursors: MutableMap<String, Int> = HashMap()

	fun enqueue(dimension: String, chunkKey: Long) {
		val seen = queuedSets.getOrPut(dimension) { HashSet() }
		if (seen.add(chunkKey)) {
			queues.getOrPut(dimension) { ArrayList() }.add(chunkKey)
		}
	}

	private fun chunkNeedsWork(chunk: LevelChunk, records: List<DeferredBlastRecord>): Boolean {
		val cx = chunk.pos.x
		val cz = chunk.pos.z
		val appliedEntries = chunk.getAttached(ModAttachments.APPLIED_BLASTS) ?: emptyList()

		for (record in records) {
			val (minDist, maxDist) = DeferredBlastMath.chunkDistanceBounds(record.cx, record.cz, cx, cz)
			if (minDist > record.maxReach()) continue
			val rawApplicable = DeferredBlastMath.applicableMask(
				minDist = minDist,
				maxDist = maxDist,
				radius = record.radius(),
				yieldTnt = record.yieldTnt,
				scorch = record.scorch,
				fire = record.fire,
				liftYield = record.liftYield,
				liftTo = record.liftTo(),
				fireTo = record.fireTo(),
				noCrater = record.noCrater,
			)
			val applicable = if (record.noCrater) {
				rawApplicable and (DeferredBlastMath.PASS_CARVE or DeferredBlastMath.PASS_RIM).inv()
			} else {
				rawApplicable
			}
			if (applicable == 0) continue
			val applied = DeferredBlastMath.getAppliedMask(appliedEntries, record.uid)
			if ((applicable and applied.inv()) != 0) {
				return true
			}
		}
		return false
	}

	private fun popNext(
		queue: MutableList<Long>,
		seen: MutableSet<Long>,
		players: List<ServerPlayer>,
	): Long {
		val chosenIdx = if (players.isEmpty() || queue.size <= 1) {
			0
		} else {
			var bestIdx = 0
			var bestDistSq = Double.POSITIVE_INFINITY
			for (i in queue.indices) {
				val key = queue[i]
				val blockCenterX = (ChunkPos.getX(key) shl 4) + 8.0
				val blockCenterZ = (ChunkPos.getZ(key) shl 4) + 8.0
				for (p in players) {
					val dx = blockCenterX - p.x
					val dz = blockCenterZ - p.z
					val dSq = dx * dx + dz * dz
					if (dSq < bestDistSq) {
						bestDistSq = dSq
						bestIdx = i
					}
				}
			}
			bestIdx
		}
		val lastIdx = queue.lastIndex
		val chosen = queue[chosenIdx]
		if (chosenIdx != lastIdx) {
			queue[chosenIdx] = queue[lastIdx]
		}
		queue.removeAt(lastIdx)
		seen.remove(chosen)
		return chosen
	}

	fun onChunkLoad(level: ServerLevel, chunk: LevelChunk) = BlastPerfProfiler.measureAuto(BlastPerfProfiler.Stage.DEFERRED) {
		if (!BlastConfig.get().deferredChunks) return@measureAuto
		val data = DeferredBlastData.get(level)
		if (data.records.isEmpty()) return@measureAuto

		if (chunkNeedsWork(chunk, data.records)) {
			enqueue(WorldOps.dimensionId(level), chunk.pos.toLong())
		}
	}

	fun onLivePassAdvanced(
		level: ServerLevel,
		blast: BlastState,
		passBit: Int,
		prevProgress: Double,
		newProgress: Double,
		passStart: Double,
		passEnd: Double,
	) = BlastPerfProfiler.measureAuto(BlastPerfProfiler.Stage.DEFERRED) {
		if (!BlastConfig.get().deferredChunks || blast.deferredUid <= 0L) return@measureAuto
		if (newProgress <= prevProgress) return@measureAuto
		DeferredBlastData.get(level).noteLiveProgress(blast.deferredUid, passBit, newProgress)

		val centerX = blast.center[0]
		val centerZ = blast.center[2]
		val minCx = floor((centerX - newProgress) / 16.0).toInt()
		val maxCx = floor((centerX + newProgress) / 16.0).toInt()
		val dim = WorldOps.dimensionId(level)
		val skipInner = prevProgress > passStart
		val prev2 = prevProgress * prevProgress
		val new2 = newProgress * newProgress

		for (cx in minCx..maxCx) {
			val chunkMinX = (cx shl 4).toDouble()
			val chunkMaxX = chunkMinX + 16.0
			val nearX = centerX.coerceIn(chunkMinX, chunkMaxX)
			val ndx = centerX - nearX
			val ndx2 = ndx * ndx
			if (ndx2 > new2) continue
			val dzOuter = sqrt(new2 - ndx2)
			val minCz = floor((centerZ - dzOuter) / 16.0).toInt()
			val maxCz = floor((centerZ + dzOuter) / 16.0).toInt()

			val fdx = max(centerX - chunkMinX, chunkMaxX - centerX)
			val fdx2 = fdx * fdx
			var skipCzLo = Int.MAX_VALUE
			var skipCzHi = Int.MIN_VALUE
			if (skipInner && fdx2 < prev2) {
				val dzInner = sqrt(prev2 - fdx2)
				skipCzLo = ceil((centerZ - dzInner) / 16.0).toInt()
				skipCzHi = floor((centerZ + dzInner) / 16.0).toInt() - 1
			}

			for (cz in minCz..maxCz) {
				if (cz in skipCzLo..skipCzHi) continue
				val (minDist, maxDist) = DeferredBlastMath.chunkDistanceBounds(centerX, centerZ, cx, cz)
				if (maxDist < prevProgress || minDist > newProgress || minDist > passEnd || maxDist < passStart) {
					continue
				}
				val effectiveMax = min(maxDist, passEnd)
				val crossed = (prevProgress <= passStart && effectiveMax <= newProgress) ||
					(prevProgress > passStart && effectiveMax > prevProgress && effectiveMax <= newProgress)
				if (!crossed) continue
				val chunk = level.chunkSource.getChunkNow(cx, cz) ?: continue

				val chunkKey = ChunkPos.asLong(cx, cz)
				if (blast.isChunkMissed(chunkKey, passBit)) {
					enqueue(dim, chunkKey)
				} else {
					val existing = chunk.getAttached(ModAttachments.APPLIED_BLASTS) ?: emptyList()
					val merged = DeferredBlastMath.mergeAppliedEntries(existing, blast.deferredUid, passBit)
					if (merged !== existing) {
						chunk.setAttached(ModAttachments.APPLIED_BLASTS, merged)
						chunk.setUnsaved(true)
					}
				}
			}
		}
	}

	fun onLevelTick(level: ServerLevel, deadlineNs: Long) {
		if (!BlastConfig.get().deferredChunks || System.nanoTime() >= deadlineNs) return
		val dim = WorldOps.dimensionId(level)
		val data = DeferredBlastData.get(level)
		if (data.records.isEmpty()) {
			queues[dim]?.clear()
			queuedSets[dim]?.clear()
			return
		}

		val players = level.players()
		if (players.isNotEmpty() && System.nanoTime() < deadlineNs) {
			val seenNow = queuedSets.getOrPut(dim) { HashSet() }
			val scanRadius = (level.server.playerList.viewDistance + 2).coerceIn(4, 32)
			val side = scanRadius * 2 + 1
			val totalCells = side * side
			val rangeSlack = (scanRadius + 2) * 16.0
			var scanned = 0
			var cursor = (scanCursors[dim] ?: 0).coerceIn(0, totalCells - 1)
			for (player in players) {
				if (scanned >= GlobalBlastBudget.DEFAULT_DEFERRED_SCAN_CHUNKS_PER_TICK || System.nanoTime() >= deadlineNs) break
				val nearbyRecords = data.records.filter { r ->
					hypot(player.x - r.cx, player.z - r.cz) <= r.maxReach() + rangeSlack
				}
				if (nearbyRecords.isEmpty()) continue
				val pcx = floor(player.x).toInt() shr 4
				val pcz = floor(player.z).toInt() shr 4
				while (scanned < GlobalBlastBudget.DEFAULT_DEFERRED_SCAN_CHUNKS_PER_TICK && System.nanoTime() < deadlineNs) {
					val dx = (cursor % side) - scanRadius
					val dz = (cursor / side) - scanRadius
					cursor = (cursor + 1) % totalCells
					scanned++
					val cx = pcx + dx
					val cz = pcz + dz
					val chunkKey = ChunkPos.asLong(cx, cz)
					if (chunkKey in seenNow) continue
					val chunk = level.chunkSource.getChunkNow(cx, cz) ?: continue
					if (chunkNeedsWork(chunk, nearbyRecords)) {
						enqueue(dim, chunkKey)
					}
				}
			}
			scanCursors[dim] = cursor
		}

		val queue = queues[dim] ?: return
		if (queue.isEmpty()) return
		val seen = queuedSets[dim] ?: return

		val maxChunks = if (BlastEngine.blasts.any { it.dimension == dim }) {
			1
		} else {
			GlobalBlastBudget.DEFAULT_DEFERRED_CHUNKS_PER_TICK
		}
		val requeue = mutableListOf<Long>()
		var processed = 0
		var popped = 0
		while (processed < maxChunks && queue.isNotEmpty() && popped < MAX_POPS_PER_TICK) {
			popped++
			if (System.nanoTime() >= deadlineNs) {
				break
			}
			val chunkKey = popNext(queue, seen, players)
			val cx = ChunkPos.getX(chunkKey)
			val cz = ChunkPos.getZ(chunkKey)
			val chunk = level.chunkSource.getChunkNow(cx, cz) ?: continue

			val minX = chunk.pos.minBlockX
			val minZ = chunk.pos.minBlockZ
			var entries = chunk.getAttached(ModAttachments.APPLIED_BLASTS) ?: emptyList()
			var chunkWaitingOnLive = false
			var chunkTouched = false
			var anyDirectCarved = false

			for (record in data.records) {
				if (System.nanoTime() >= deadlineNs) {
					chunkWaitingOnLive = true
					break
				}
				val (minDist, maxDist) = DeferredBlastMath.chunkDistanceBounds(record.cx, record.cz, cx, cz)
				if (minDist > record.maxReach()) continue

				val t = record.tuning()
				val radius = record.radius()
				val liftTo = record.liftTo()
				val fireTo = record.fireTo()
				val rawApplicable = DeferredBlastMath.applicableMask(
					minDist = minDist,
					maxDist = maxDist,
					radius = radius,
					yieldTnt = record.yieldTnt,
					scorch = record.scorch,
					fire = record.fire,
					liftYield = record.liftYield,
					liftTo = liftTo,
					fireTo = fireTo,
					tuning = t,
					noCrater = record.noCrater,
				)
				val applicable = if (record.noCrater) {
					rawApplicable and (DeferredBlastMath.PASS_CARVE or DeferredBlastMath.PASS_RIM).inv()
				} else {
					rawApplicable
				}
				val already = DeferredBlastMath.getAppliedMask(entries, record.uid)
				val missing = applicable and already.inv()
				if (missing == 0) continue

				val liveBlast = BlastEngine.blasts.firstOrNull {
					it.dimension == dim && it.deferredUid == record.uid
				}

				val missedHere = record.missedFrom[chunkKey]

				fun passReady(bit: Int, progress: Double, passEnd: Double): Boolean {
					if ((missing and bit) == 0) return false
					if (liveBlast == null) return true
					// The live ring already skips a chunk it missed (skipsMissed), so waiting for it gains nothing;
					// doneBefore() keeps the deferred pass off the columns the live ring did reach.
					if (missedHere?.get(DeferredBlastRecord.passIndex(bit))?.isNaN() == false) return true
					return progress + 1e-6 >= min(maxDist, passEnd)
				}

				val carveReady = passReady(DeferredBlastMath.PASS_CARVE, liveBlast?.carved ?: 0.0, radius * 1.1)
				val scorchReady = passReady(
					DeferredBlastMath.PASS_SCORCH,
					liveBlast?.scorched ?: 0.0,
					BlastMath.scorchEnd(record.yieldTnt, t, record.profile),
				)
				val carveClearedAfterRun = ((missing and DeferredBlastMath.PASS_CARVE) == 0) || carveReady
				val scorchClearedAfterRun = ((missing and DeferredBlastMath.PASS_SCORCH) == 0) || scorchReady
				val rimReady = carveClearedAfterRun &&
					passReady(
						DeferredBlastMath.PASS_RIM,
						liveBlast?.rimmed ?: 0.0,
						BlastMath.rimReach(record.yieldTnt, t, record.profile),
					)
				val liftReady = carveClearedAfterRun &&
					passReady(DeferredBlastMath.PASS_LIFT, liveBlast?.lifted ?: 0.0, liftTo)
				val rimClearedAfterRun = ((missing and DeferredBlastMath.PASS_RIM) == 0) || rimReady
				val liftClearedAfterRun = ((missing and DeferredBlastMath.PASS_LIFT) == 0) || liftReady
				val igniteReady = carveClearedAfterRun &&
					scorchClearedAfterRun &&
					rimClearedAfterRun &&
					liftClearedAfterRun &&
					passReady(DeferredBlastMath.PASS_IGNITE, liveBlast?.fired ?: 0.0, fireTo)

				var ranMask = 0
				var carvedCount = 0
				var rimCount = 0
				var liftCount = 0
				var fireCount = 0

				if (carveReady && System.nanoTime() < deadlineNs) {
					carvedCount = BlastDestruction.carveChunk(level, dim, chunk, record)
					if (carvedCount > 0) {
						anyDirectCarved = true
					}
					ranMask = ranMask or DeferredBlastMath.PASS_CARVE
				}
				if (scorchReady && System.nanoTime() < deadlineNs) {
					BlastDestruction.scorchChunk(level, record, minX, minZ)
					ranMask = ranMask or DeferredBlastMath.PASS_SCORCH
				}
				if (rimReady && System.nanoTime() < deadlineNs) {
					rimCount = BlastDestruction.rimChunk(level, record, minX, minZ)
					ranMask = ranMask or DeferredBlastMath.PASS_RIM
				}
				if (liftReady && System.nanoTime() < deadlineNs) {
					liftCount = BlastDestruction.liftChunkDeferred(level, record, minX, minZ)
					ranMask = ranMask or DeferredBlastMath.PASS_LIFT
				}
				if (igniteReady && System.nanoTime() < deadlineNs) {
					val (lit, igniteCompleted) = BlastDestruction.igniteChunk(level, record, minX, minZ, deadlineNs)
					fireCount = lit
					if (igniteCompleted) {
						ranMask = ranMask or DeferredBlastMath.PASS_IGNITE
					}
				}

				if (ranMask != 0) {
					data.clearMissed(record.uid, chunkKey, ranMask)
					entries = DeferredBlastMath.mergeAppliedEntries(entries, record.uid, ranMask)
					chunkTouched = true
					WorldOps.debug {
						"deferred chunk ($cx,$cz) uid=${record.uid} mask=$ranMask " +
							"carved=$carvedCount rim=$rimCount lift=$liftCount fire=$fireCount"
					}
				}
				if ((missing and ranMask.inv()) != 0) {
					chunkWaitingOnLive = true
				}
			}

			if (chunkTouched) {
				chunk.setAttached(ModAttachments.APPLIED_BLASTS, entries)
				chunk.setUnsaved(true)
			}
			if (anyDirectCarved) {
				val trackingPlayers = level.chunkSource.chunkMap.getPlayers(chunk.pos, false)
				if (trackingPlayers.isNotEmpty()) {
					val pkt = ClientboundLevelChunkWithLightPacket(chunk, level.chunkSource.lightEngine, null, null)
					for (p in trackingPlayers) {
						p.connection.send(pkt)
					}
				}
			}
			if (chunkWaitingOnLive) {
				requeue.add(chunkKey)
			}
			// A chunk that only waited for the live ring did no work: it must not use up the slot, or chunks
			// near the player that the ring has not reached yet starve every farther chunk.
			if (chunkTouched || anyDirectCarved) processed++
		}

		for (key in requeue) {
			enqueue(dim, key)
		}
	}

	/** Cap on queue entries looked at per tick, so skipping waiting chunks stays cheap. */
	private const val MAX_POPS_PER_TICK: Int = 64

	fun onLevelUnload(level: ServerLevel) {
		val dim = WorldOps.dimensionId(level)
		queues.remove(dim)
		queuedSets.remove(dim)
		scanCursors.remove(dim)
	}

	fun onServerStopping() {
		queues.clear()
		queuedSets.clear()
		scanCursors.clear()
	}
}
