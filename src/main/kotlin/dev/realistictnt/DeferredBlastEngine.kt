package dev.realistictnt

import dev.realistictnt.core.BlastConfig
import dev.realistictnt.core.BlastConstants
import dev.realistictnt.core.BlastMath
import dev.realistictnt.core.BlastState
import dev.realistictnt.core.DeferredBlastMath
import net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.level.ChunkPos
import net.minecraft.world.level.chunk.LevelChunk
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.min

object DeferredBlastEngine {
	private val queues: MutableMap<String, MutableList<Long>> = HashMap()
	private val queuedSets: MutableMap<String, MutableSet<Long>> = HashMap()

	fun enqueue(dimension: String, chunkKey: Long) {
		val seen = queuedSets.getOrPut(dimension) { HashSet() }
		if (seen.add(chunkKey)) {
			queues.getOrPut(dimension) { ArrayList() }.add(chunkKey)
		}
	}

	private fun chunkNeedsWork(chunk: LevelChunk, records: List<DeferredBlastRecord>): Boolean {
		val cx = chunk.pos.x()
		val cz = chunk.pos.z()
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

	fun onChunkLoad(level: ServerLevel, chunk: LevelChunk) {
		if (!BlastConfig.get().deferredChunks) return
		val data = DeferredBlastData.get(level)
		if (data.records.isEmpty()) return

		if (chunkNeedsWork(chunk, data.records)) {
			enqueue(WorldOps.dimensionId(level), chunk.pos.pack())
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
	) {
		if (!BlastConfig.get().deferredChunks || blast.deferredUid <= 0L) return
		if (newProgress <= prevProgress) return
		DeferredBlastData.get(level).noteLiveProgress(blast.deferredUid, passBit, newProgress)

		val centerX = blast.center[0]
		val centerZ = blast.center[2]
		val minCx = floor((centerX - newProgress) / 16.0).toInt()
		val maxCx = floor((centerX + newProgress) / 16.0).toInt()
		val minCz = floor((centerZ - newProgress) / 16.0).toInt()
		val maxCz = floor((centerZ + newProgress) / 16.0).toInt()
		val dim = WorldOps.dimensionId(level)
		val innerHalf = kotlin.math.max(0.0, prevProgress - 24.0) * 0.7071
		val skipMinCz = floor((centerZ - innerHalf) / 16.0).toInt()
		val skipMaxCz = floor((centerZ + innerHalf) / 16.0).toInt()

		for (cx in minCx..maxCx) {
			val skipCol = innerHalf > 0.0 && kotlin.math.abs((cx shl 4) + 8.0 - centerX) < innerHalf
			for (cz in minCz..maxCz) {
				if (skipCol && cz in skipMinCz..skipMaxCz) continue
				val (minDist, maxDist) = DeferredBlastMath.chunkDistanceBounds(centerX, centerZ, cx, cz)
				if (maxDist < prevProgress || minDist > newProgress || minDist > passEnd || maxDist < passStart) {
					continue
				}
				val effectiveMax = min(maxDist, passEnd)
				val crossed = (prevProgress <= passStart && effectiveMax <= newProgress) ||
					(prevProgress > passStart && effectiveMax > prevProgress && effectiveMax <= newProgress)
				if (!crossed) continue
				val chunk = level.chunkSource.getChunkNow(cx, cz) ?: continue

				val chunkKey = ChunkPos.pack(cx, cz)
				if (blast.isChunkMissed(chunkKey, passBit)) {
					enqueue(dim, chunkKey)
				} else {
					val existing = chunk.getAttached(ModAttachments.APPLIED_BLASTS) ?: emptyList()
					val merged = DeferredBlastMath.mergeAppliedEntries(existing, blast.deferredUid, passBit)
					if (merged !== existing) {
						chunk.setAttached(ModAttachments.APPLIED_BLASTS, merged)
						chunk.markUnsaved()
					}
				}
			}
		}
	}

	fun onLevelTick(level: ServerLevel, budgetNs: Long = BlastConstants.DEFERRED_TICK_BUDGET_NS) {
		if (!BlastConfig.get().deferredChunks) return
		val dim = WorldOps.dimensionId(level)
		val data = DeferredBlastData.get(level)
		if (data.records.isEmpty()) {
			queues[dim]?.clear()
			queuedSets[dim]?.clear()
			return
		}

		val players = level.players()
		if (players.isNotEmpty() && level.gameTime % BlastConstants.DEFERRED_SCAN_INTERVAL_TICKS == 0L) {
			val seenNow = queuedSets.getOrPut(dim) { HashSet() }
			val scanRadius = (level.server.playerList.viewDistance + 2).coerceIn(4, 32)
			val rangeSlack = (scanRadius + 2) * 16.0
			for (player in players) {
				val anyNearby = data.records.any { r ->
					hypot(player.x - r.cx, player.z - r.cz) <= r.maxReach() + rangeSlack
				}
				if (!anyNearby) continue
				val pcx = floor(player.x).toInt() shr 4
				val pcz = floor(player.z).toInt() shr 4
				for (dx in -scanRadius..scanRadius) {
					for (dz in -scanRadius..scanRadius) {
						val cx = pcx + dx
						val cz = pcz + dz
						val chunkKey = ChunkPos.pack(cx, cz)
						if (chunkKey in seenNow) continue
						val chunk = level.chunkSource.getChunkNow(cx, cz) ?: continue
						if (chunkNeedsWork(chunk, data.records)) {
							enqueue(dim, chunkKey)
						}
					}
				}
			}
		}

		val queue = queues[dim] ?: return
		if (queue.isEmpty()) return
		val seen = queuedSets[dim] ?: return

		val effectiveBudgetNs = min(budgetNs, BlastConstants.DEFERRED_TICK_BUDGET_NS)
		val startNs = System.nanoTime()
		val requeue = mutableListOf<Long>()
		var processed = 0
		while (processed < BlastConstants.DEFERRED_CHUNKS_PER_TICK && queue.isNotEmpty()) {
			if (processed > 0 && (System.nanoTime() - startNs) >= effectiveBudgetNs) {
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

				fun passReady(bit: Int, progress: Double, passEnd: Double): Boolean {
					if ((missing and bit) == 0) return false
					if (liveBlast == null) return true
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

				if (carveReady) {
					carvedCount = BlastDestruction.carveChunk(level, dim, chunk, record)
					if (carvedCount > 0) {
						anyDirectCarved = true
					}
					ranMask = ranMask or DeferredBlastMath.PASS_CARVE
				}
				if (scorchReady) {
					BlastDestruction.scorchChunk(level, record, minX, minZ)
					ranMask = ranMask or DeferredBlastMath.PASS_SCORCH
				}
				if (rimReady) {
					rimCount = BlastDestruction.rimChunk(level, record, minX, minZ)
					ranMask = ranMask or DeferredBlastMath.PASS_RIM
				}
				if (liftReady) {
					liftCount = BlastDestruction.liftChunkDeferred(level, record, minX, minZ)
					ranMask = ranMask or DeferredBlastMath.PASS_LIFT
				}
				if (igniteReady) {
					fireCount = BlastDestruction.igniteChunk(level, record, minX, minZ)
					ranMask = ranMask or DeferredBlastMath.PASS_IGNITE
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
				chunk.markUnsaved()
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
			processed++
		}

		for (key in requeue) {
			enqueue(dim, key)
		}
	}

	fun onLevelUnload(level: ServerLevel) {
		val dim = WorldOps.dimensionId(level)
		queues.remove(dim)
		queuedSets.remove(dim)
	}

	fun onServerStopping() {
		queues.clear()
		queuedSets.clear()
	}
}
