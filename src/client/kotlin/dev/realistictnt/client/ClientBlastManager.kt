package dev.realistictnt.client

import dev.realistictnt.BlastPuffPayload
import dev.realistictnt.BlastSpawnPayload
import dev.realistictnt.BlastSyncPayload
import dev.realistictnt.TsunamiSyncPayload
import dev.realistictnt.BlastTrailsPayload
import dev.realistictnt.RealisticTnt
import dev.realistictnt.TsunamiSpawnPayload
import dev.realistictnt.WorldOps
import dev.realistictnt.core.BlastConfig
import dev.realistictnt.core.BlastConstants
import dev.realistictnt.core.BlastMath
import dev.realistictnt.core.ClientEffectMath
import dev.realistictnt.core.CloudPushMath
import dev.realistictnt.core.Int3
import dev.realistictnt.core.NuclearWinterMath
import dev.realistictnt.core.ParticlePuff
import dev.realistictnt.core.PuffKind
import dev.realistictnt.core.ShockSync
import dev.realistictnt.core.SoundCue
import dev.realistictnt.core.SoundPhase
import dev.realistictnt.core.SyncClock
import dev.realistictnt.core.Trail
import dev.realistictnt.core.V3
import net.minecraft.client.Camera
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.resources.sounds.SimpleSoundInstance
import net.minecraft.client.resources.sounds.SoundInstance
import net.minecraft.core.BlockPos
import net.minecraft.core.particles.BlockParticleOption
import net.minecraft.core.particles.ParticleOptions
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.resources.ResourceLocation
import net.minecraft.world.level.ClipContext
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import net.minecraft.sounds.SoundSource
import net.minecraft.world.level.block.state.BlockState
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.sqrt
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

object ClientBlastManager {
	data class ClientBlast(
		val id: Long,
		val dimension: String,
		val center: DoubleArray,
		val ground: Double?,
		var power: Float,
		var yieldTnt: Float,
		var size: Float,
		val seed: Float,
		var bornNanos: Long,
		var ticks: Int = 0,
		var heard: Boolean = false,
		var groundHeard: Boolean = false,
		var flashCovered: Boolean = false,
		var shockHeard: Boolean = false,
		/** Ticks the blast was already old on the server when this client first learned of it. */
		val lateTicks: Int = 0,
		val trails: MutableList<Trail> = mutableListOf(),
		/** Claude M17: age clocked on server ticks (see SyncClock), not on this client's wall clock. */
		val clock: SyncClock = SyncClock(lateTicks, bornNanos),
		/** Claude M17: radius the server's destruction has really reached (null until the first sync). */
		var reportedFront: Double? = null,
		var lastSyncNanos: Long = bornNanos,
		var thermobaric: Boolean = false,
		/** Claude M32: how far the wind has pushed the mushroom cap, in blocks (x, z). */
		var driftX: Double = 0.0,
		var driftZ: Double = 0.0,
	) {
		/**
		 * The server stopped reporting this blast (evicted, or out of reach) while it still reports others.
		 * A server that is simply stalled (a huge blast can hold one tick for seconds) sends nothing at all:
		 * then the blast waits on its synced clock instead of vanishing (Claude M18: the 100k mushroom and
		 * ring used to disappear after 3 s of server stall and jump straight to the result).
		 */
		fun isStale(nowNanos: Long): Boolean = syncLost(lastSyncNanos, nowNanos)

		fun ageSecs(nowNanos: Long): Float =
			if (isStale(nowNanos)) BlastMath.lifeSecs(size) else clock.secondsAt(nowNanos)

		/** Radius of the visible shock ring: server-clocked, delivery-lagged, held at the real destruction. */
		fun visibleFront(nowNanos: Long): Double =
			ShockSync.visibleFront(BlastMath.shockSpeed(size).toDouble(), clock.ticksAt(nowNanos), reportedFront)

		fun originY(): Double = ground ?: (center[1] - size.toDouble() * 0.45)

		fun origin(): DoubleArray = doubleArrayOf(center[0], originY(), center[2])

		fun shockCenter(): DoubleArray =
			if (ground != null) origin() else center

		fun shockDone(nowNanos: Long): Boolean =
			visibleFront(nowNanos) >= BlastMath.shockRange(size).toDouble() - 1e-3

		fun isStillActive(nowNanos: Long): Boolean {
			if (isStale(nowNanos) || size <= 0.0f) return false
			val lifeTicks = BlastMath.lifeTicks(size)
			if (ticks > lifeTicks * 3 || clock.serverTicks > (lifeTicks * 3).toDouble()) return false
			val age = ageSecs(nowNanos)
			if (age < 0.0f) return false
			return age <= BlastMath.lifeSecs(size) || !shockDone(nowNanos)
		}
	}

	data class ClientTsunami(
		val id: Int,
		val dimension: String,
		val cx: Double,
		val seaLevel: Double,
		val cz: Double,
		val peakHeight: Float,
		val speedBlocksPerSec: Float,
		val startRadius: Float,
		val travelDist: Float,
		val thickness: Float,
		val seed: Float,
		val sectorScales: FloatArray,
		val sectorStartR: FloatArray,
		var bornNanos: Long,
		/** Claude M17: crest radius the server's water has reached, from TsunamiSyncPayload. */
		var crestRadius: Float = startRadius,
		var prevCrestRadius: Float = startRadius,
		var crestNanos: Long = bornNanos,
		var finished: Boolean = false,
		var finishedNanos: Long = 0L,
		var lastSyncNanos: Long = bornNanos,
		var shownCrest: Float = startRadius,
		var shownNanos: Long = bornNanos,
		var measuredSpeed: Float = 0.0f,
		var hasSynced: Boolean = false,
	) {
		/**
		 * Crest radius to draw at [nowNanos], using velocity-feedforward critically-damped tracking
		 * so the shader crest tracks the server's water smoothly without 0.12s lag or overshoot.
		 */
		fun crestAt(nowNanos: Long): Float {
			val dt = (max(0L, nowNanos - shownNanos).toFloat() / 1_000_000_000.0f).coerceAtMost(0.1f)
			shownNanos = nowNanos
			if (crestRadius < shownCrest - 0.5f) {
				shownCrest = crestRadius
			} else {
				val pred = shownCrest + measuredSpeed * dt
				val k = 1.0f - kotlin.math.exp(-dt / 0.045f)
				shownCrest = (pred + (crestRadius - pred) * k).coerceIn(crestRadius - 0.55f, crestRadius + 0.35f)
			}
			return shownCrest
		}

		/** Seconds the shader should see so its crest formula lands on [crestAt]. */
		fun shaderAgeSecs(nowNanos: Long): Float =
			(crestAt(nowNanos) - startRadius) / max(speedBlocksPerSec, 1.0f) + 0.2f

		/** 1 while the wave runs; fades to 0 once the server says the wave is over. */
		fun fadeAt(nowNanos: Long): Float {
			if (!finished) return 1.0f
			val since = max(0L, nowNanos - finishedNanos).toFloat() / 1_000_000_000.0f
			return (1.0f - since / FINISH_FADE_SECS).coerceIn(0.0f, 1.0f)
		}

		fun lifeSecs(): Float =
			(travelDist + thickness * 0.9f) / max(speedBlocksPerSec, 1.0f) + 1.0f
	}

	/**
	 * Claude M32: a mushroom cloud whose blast is over on the server. It keeps drawing (rising, spreading,
	 * drifting with the wind and slowly thinning out) on this client's own clock until [lifeSecs].
	 */
	class LingeringCloud(
		val id: Long,
		val dimension: String,
		val centerX: Double,
		val originY: Double,
		val centerZ: Double,
		val size: Float,
		val seed: Float,
		val flags: Float,
		val front: Float,
		val startAge: Float,
		var startNanos: Long,
		val lifeSecs: Float,
		var driftX: Double,
		var driftZ: Double,
	) {
		fun ageSecs(nowNanos: Long): Float =
			startAge + max(0L, nowNanos - startNanos).toFloat() / 1_000_000_000.0f

		fun alive(nowNanos: Long): Boolean = ageSecs(nowNanos) < lifeSecs
	}

	private const val MAX_LINGERING: Int = 6

	/** Without a sync report for this long a blast or wave is gone (out of range, or lost by the server). */
	private const val STALE_NANOS: Long = 3_000_000_000L

	/** Even a stalled server is given up on after this long without any sync (e.g. we left its reach). */
	private const val LOST_NANOS: Long = 60_000_000_000L

	/** Last time any blast or tsunami sync arrived: tells "server stalled" from "this one is gone". */
	@Volatile
	private var lastAnySyncNanos: Long = 0L

	private fun syncLost(lastSyncNanos: Long, nowNanos: Long): Boolean {
		val quiet = nowNanos - lastSyncNanos
		if (quiet > LOST_NANOS) return true
		val serverTalking = nowNanos - lastAnySyncNanos < 1_000_000_000L
		return quiet > STALE_NANOS && serverTalking
	}
	private const val FINISH_FADE_SECS: Float = 1.2f
	private const val MAX_CLIENT_PARTICLES_PER_TICK: Int = 96

	private var particleTickCursor: Int = 0
	/** Per slot: posAge, meta, then (Claude M32) one drift vec4 per slot after all the pairs. */
	private val slotOut = Array(BlastConstants.WAVE_SLOTS * 3) { FloatArray(4) }
	private val topSlotBlasts = arrayOfNulls<ClientBlast>(BlastConstants.WAVE_SLOTS)
	private val topSlotLinger = arrayOfNulls<LingeringCloud>(BlastConstants.WAVE_SLOTS)
	private val topSlotScores = FloatArray(BlastConstants.WAVE_SLOTS)

	private data class MuffleState(
		var fromNanos: Long,
		val secs: Float,
		val depth: Float,
	)

	private val debugEnabled: Boolean = System.getenv("REALISTIC_TNT_DEBUG") != null
	private val blasts = CopyOnWriteArrayList<ClientBlast>()
	private val lingering = CopyOnWriteArrayList<LingeringCloud>()
	private val tsunamis = CopyOnWriteArrayList<ClientTsunami>()
	private val blockStateCache = HashMap<String, BlockState?>()
	private val cloudScars = CloudScarTracker()

	@Volatile
	private var activeCloudDimension: String? = null

	@Volatile
	private var muffle: MuffleState? = null

	@Volatile
	private var pauseStartNanos: Long? = null

	@Volatile
	private var effectiveNowNanos: Long = System.nanoTime()

	private var impactAt = 0L
	private var impactPeak = 0f

	fun onShockImpact(strength: Float) {
		if (!strength.isFinite() || strength <= 0f) return
		val remaining = impactIntensity()
		impactPeak = max(remaining, strength.coerceAtMost(1f))
		impactAt = currentNanos(Minecraft.getInstance().isPaused)
	}

	fun impactIntensity(): Float {
		if (impactPeak == 0f) return 0f
		val age = (currentNanos(Minecraft.getInstance().isPaused) - impactAt) / 1.0e9f
		val decay = (1f - age / (0.18f + 0.65f * impactPeak)).coerceIn(0f, 1f)
		return impactPeak * decay * decay
	}

	fun clear() {
		impactPeak = 0f
		blasts.clear()
		lingering.clear()
		tsunamis.clear()
		cloudScars.clear()
		activeCloudDimension = null
		muffle = null
		pauseStartNanos = null
		effectiveNowNanos = System.nanoTime()
	}

	private fun currentNanos(paused: Boolean): Long {
		val realNow = System.nanoTime()
		val pausedAt = pauseStartNanos
		if (paused) {
			if (pausedAt == null) {
				pauseStartNanos = realNow
			}
			return effectiveNowNanos
		}
		if (pausedAt != null) {
			val delta = max(0L, realNow - pausedAt)
			for (b in blasts) {
				b.bornNanos += delta
			}
			for (w in tsunamis) {
				w.bornNanos += delta
				w.crestNanos += delta
				w.shownNanos += delta
				w.lastSyncNanos += delta
				if (w.finished) w.finishedNanos += delta
			}
			for (b in blasts) {
				b.clock.shift(delta)
				b.lastSyncNanos += delta
			}
			for (c in lingering) {
				c.startNanos += delta
			}
			cloudScars.shift(delta)
			impactAt += delta
			lastAnySyncNanos += delta
			muffle?.let { it.fromNanos += delta }
			pauseStartNanos = null
		}
		effectiveNowNanos = realNow
		return realNow
	}

	fun onBlastSpawn(client: Minecraft, payload: BlastSpawnPayload) {
		val now = currentNanos(client.isPaused)
		// The server's size drives its shock, so the ring must use the same value. Only reject unusable
		// sizes and cap at the absolute limit; the client's own visual config must not change it.
		if (!payload.size.isFinite() || payload.size <= 0.0f) return
		val clampedSize = min(payload.size, BlastMath.absoluteMaxVisualSize())
		val ageTicks = payload.ageTicks.coerceAtLeast(0)
		val existing = blasts.firstOrNull { it.id == payload.blastId && it.dimension == payload.dimension }
		if (existing != null) {
			existing.power = payload.power
			existing.yieldTnt = payload.yieldTnt
			existing.size = clampedSize
			existing.thermobaric = payload.thermobaric
			existing.ticks = max(existing.ticks, ageTicks)
			existing.clock.onServerTicks(ageTicks, now)
			existing.lastSyncNanos = now
			syncCloudScarsIfActive(client, payload.dimension, now)
			return
		}
		if (blasts.size >= BlastConstants.MAX_BLASTS) {
			blasts.removeAt(0)
		}
		val center = doubleArrayOf(payload.cx, payload.cy, payload.cz)
		val ground = if (payload.hasGround) payload.groundY else null
		val blast = ClientBlast(
			id = payload.blastId,
			dimension = payload.dimension,
			center = center,
			ground = ground,
			power = payload.power,
			yieldTnt = payload.yieldTnt,
			size = clampedSize,
			seed = payload.seed,
			// A late-join, dimension-change, or update packet can be the first one this client gets:
			// date bornNanos back to the real detonation time, but anchor SyncClock and lastSyncNanos
			// to `now` so the blast starts at exact ageTicks without jumping ahead or timing out as stale.
			bornNanos = now - ageTicks.toLong() * 50_000_000L,
			ticks = ageTicks,
			lateTicks = ageTicks,
			clock = SyncClock(ageTicks, now),
			lastSyncNanos = now,
			thermobaric = payload.thermobaric,
		)
		blast.flashCovered = client.player?.takeIf { it.level().dimension().location().toString() == blast.dimension }?.let { dev.realistictnt.WorldOps.hasBlastCover(it, blast.center, optical = true) } ?: false
		blasts.add(blast)
		syncCloudScarsIfActive(client, payload.dimension, now)

		val level = client.level ?: return
		if (level.dimension().location().toString() != payload.dimension) return

		if (!payload.isUpdate && ageTicks == 0) {
			for (puff in ClientEffectMath.burst(center, payload.power, clampedSize)) {
				spawnPuff(level, puff)
			}
			val spread = payload.power.toDouble() * 0.35
			for (blockId in payload.crumbBlockIds.take(3)) {
				spawnPuff(
					level,
					ParticlePuff(
						kind = PuffKind.BLOCK_CRUMBLE,
						x = center[0],
						y = center[1] + 0.5,
						z = center[2],
						sx = spread,
						sy = spread,
						sz = spread,
						speed = 0.25,
						count = 12,
						blockId = blockId,
					)
				)
			}
		}
	}

	/** Claude M17: server tick count and real destruction radius of every live blast in reach. */
	fun onBlastSync(client: Minecraft, payload: BlastSyncPayload) {
		val now = currentNanos(client.isPaused)
		for (e in payload.entries) {
			val b = blasts.firstOrNull { it.id == e.blastId && it.dimension == payload.dimension } ?: continue
			b.clock.onServerTicks(e.ticks, now)
			// Monotone: a merge can briefly pull the server's destruction front back (a finished pass
			// re-opens on the bigger crater); the ring must not jump backwards.
			b.reportedFront = max(b.reportedFront ?: 0.0, e.destructionFront.toDouble())
			b.lastSyncNanos = now
		}
		lastAnySyncNanos = now
		syncCloudScarsIfActive(client, payload.dimension, now)
	}

	/** Claude M17: crest radius, live sector energies and end of wave of a tsunami. */
	fun onTsunamiSync(client: Minecraft, payload: TsunamiSyncPayload) {
		val now = currentNanos(client.isPaused)
		val w = tsunamis.firstOrNull { it.id == payload.waveId && it.dimension == payload.dimension } ?: return
		applyTsunamiSync(w, payload.crestRadius, payload.sectorScales, payload.finished, now)
	}

	fun applyTsunamiSync(
		w: ClientTsunami,
		crestRadius: Float,
		sectorScales: FloatArray,
		finished: Boolean,
		now: Long,
	) {
		val firstSync = !w.hasSynced
		w.hasSynced = true
		if (firstSync && crestRadius > w.crestRadius + 2.0f) {
			// Late-joining / dimension-switching client: snap directly to the live crest without a velocity spike.
			w.measuredSpeed = w.speedBlocksPerSec
			w.prevCrestRadius = crestRadius
			w.crestRadius = crestRadius
			w.shownCrest = crestRadius
			w.crestNanos = now
			w.shownNanos = now
		} else if (crestRadius > w.crestRadius) {
			val dtSync = ((now - w.crestNanos) / 1_000_000_000.0f).coerceIn(0.025f, 0.25f)
			val instSpeed = (crestRadius - w.crestRadius) / dtSync
			w.measuredSpeed = w.measuredSpeed * 0.45f + instSpeed.coerceIn(0.0f, w.speedBlocksPerSec * 1.25f) * 0.55f
			w.prevCrestRadius = w.crestRadius
			w.crestRadius = crestRadius
			w.crestNanos = now
		} else if (crestRadius == w.crestRadius) {
			w.measuredSpeed *= 0.35f
			w.crestNanos = now
		} else if (crestRadius < w.startRadius + 0.5f) {
			// A merge restarted the wave from a bigger crater.
			w.measuredSpeed = 0.0f
			w.prevCrestRadius = crestRadius
			w.crestRadius = crestRadius
			w.shownCrest = crestRadius
			w.crestNanos = now
			w.shownNanos = now
		}
		for (i in 0 until 16) {
			w.sectorScales[i] = sectorScales.getOrElse(i) { 0.0f }
		}
		if (finished && !w.finished) {
			w.finished = true
			w.finishedNanos = now
		}
		w.lastSyncNanos = now
		lastAnySyncNanos = now
	}

	fun onBlastTrails(payload: BlastTrailsPayload) {
		val blast = blasts.firstOrNull { it.id == payload.blastId && it.dimension == payload.dimension } ?: return
		for (t in payload.trails) {
			if (blast.trails.size >= BlastConstants.MAX_TRAILS) break
			blast.trails.add(Trail(t.x, t.y, t.z, t.vx, t.vy, t.vz, 0))
		}
	}

	fun onBlastPuff(client: Minecraft, payload: BlastPuffPayload) {
		val level = client.level ?: return
		if (level.dimension().location().toString() != payload.dimension) return
		val kinds = PuffKind.entries
		val idx = payload.kindOrdinal.toInt()
		if (idx !in kinds.indices) return
		spawnPuff(
			level,
			ParticlePuff(
				kind = kinds[idx],
				x = payload.x,
				y = payload.y,
				z = payload.z,
				sx = payload.sx.toDouble(),
				sy = payload.sy.toDouble(),
				sz = payload.sz.toDouble(),
				speed = payload.speed.toDouble(),
				count = payload.count,
				blockId = payload.blockId.ifEmpty { null },
			)
		)
	}

	fun onTsunamiSpawn(client: Minecraft, payload: TsunamiSpawnPayload) {
		val now = currentNanos(client.isPaused)
		// A re-entry snapshot must not rewind a live wave. A merge changes its geometry.
		val existing = tsunamis.firstOrNull { it.id == payload.waveId && it.dimension == payload.dimension }
		if (existing != null) {
			if (!existing.finished && existing.peakHeight == payload.peakHeight &&
				existing.travelDist == payload.travelDist && existing.startRadius == payload.startRadius &&
				existing.speedBlocksPerSec == payload.speedBlocksPerSec && existing.thickness == payload.thickness &&
				existing.sectorStartR.contentEquals(payload.sectorStartR)) return
			tsunamis.remove(existing)
		}
		if (tsunamis.size >= BlastConstants.TSUNAMI_MAX_ACTIVE) {
			tsunamis.removeAt(0)
		}
		tsunamis.add(
			ClientTsunami(
				id = payload.waveId,
				dimension = payload.dimension,
				cx = payload.cx,
				seaLevel = payload.seaLevel,
				cz = payload.cz,
				peakHeight = payload.peakHeight,
				speedBlocksPerSec = payload.speedBlocksPerSec,
				startRadius = payload.startRadius,
				travelDist = payload.travelDist,
				thickness = payload.thickness,
				seed = payload.seed,
				sectorScales = payload.sectorScales.copyOf(),
				sectorStartR = payload.sectorStartR.copyOf(),
				bornNanos = now,
			)
		)
	}

	fun onClientTick(client: Minecraft) {
		val paused = client.isPaused
		val now = currentNanos(paused)
		if (paused) return

		val level = client.level ?: return
		val player = client.player ?: return
		val dimension = level.dimension().location().toString()
		// During a cinematic the viewer is the camera, not the body.
		val playerPos = CinematicClient.viewerPos()?.let { doubleArrayOf(it.x, it.y, it.z) } ?: doubleArrayOf(player.x, player.y, player.z)

		val toRemove = mutableListOf<ClientBlast>()
		for (b in blasts) {
			// Syncs come every tick: a blast the server finished, evicted, or that we no longer get syncs
			// for (other dimension, out of reach) is dropped, whatever its local tick count.
			if (!b.isStillActive(now)) {
				toRemove.add(b)
				continue
			}
			if (b.dimension != dimension) continue

			val base = b.shockCenter()
			val dist = BlastMath.distance(playerPos, b.center).toFloat()
			val front = b.visibleFront(now + 25_000_000L)
			val shockSpeed = BlastMath.shockSpeed(b.size).toDouble()

			if (!b.heard) {
				b.heard = true
				if (b.lateTicks == 0) {
					val flashCues = ClientEffectMath.boom(dist, b.size)
						.filter { ClientEffectMath.soundPhaseOf(it.sound) == SoundPhase.FLASH }
						.map { it.copy(delay = 0) }
					playCues(client, b, flashCues)
				}
			}
			if (!b.groundHeard && front * BlastConstants.GROUND_SPEEDUP >= dist.toDouble()) {
				b.groundHeard = true
				val pastSecs = (front - dist.toDouble() / BlastConstants.GROUND_SPEEDUP) / shockSpeed
				if (b.lateTicks == 0 || pastSecs < 1.5) {
					val groundCues = ClientEffectMath.boom(dist, b.size)
						.filter { ClientEffectMath.soundPhaseOf(it.sound) == SoundPhase.GROUND }
						.map { it.copy(delay = 0) }
					playCues(client, b, groundCues)
				}
			}
			if (!b.shockHeard && front >= dist.toDouble()) {
				b.shockHeard = true
				val pastSecs = (front - dist.toDouble()) / shockSpeed
				if (b.lateTicks == 0 || pastSecs < 1.5) {
					val arrivalCues = ClientEffectMath.shockArrivalCues(dist, b.size)
					playEnvironmentalShock(client, b, arrivalCues)
					applyMuffle(dist, b.size, now)
					if (debugEnabled) {
						RealisticTnt.LOGGER.info(
							"[realistic_tnt] shock sound arrived at {}m (front={}m, size {}): {}",
							"%.1f".format(dist),
							"%.1f".format(front),
							"%.1f".format(b.size),
							arrivalCues.map { "${it.sound}@+${it.delay}t" },
						)
					}
				}
			}

			b.ticks += 1
		}
		if (toRemove.isNotEmpty()) {
			for (b in toRemove) handOffCloud(b, now)
			blasts.removeAll(toRemove.toSet())
		}
		driftWithWind(level, dimension, now)

		val activeCount = blasts.size
		if (activeCount > 0) {
			val gpuShader = ShockwaveRenderer.isShaderActive()
			var particleBudget = MAX_CLIENT_PARTICLES_PER_TICK
			val startIdx = particleTickCursor % activeCount
			particleTickCursor = (particleTickCursor + 1) % activeCount
			for (offset in 0 until activeCount) {
				val b = blasts[(startIdx + offset) % activeCount]
				if (b.dimension != dimension) continue
				if (particleBudget > 0) {
					val base = b.shockCenter()
					val plumePuffs = ClientEffectMath.plume(b.ticks, base, b.power, b.size)
					for (puff in plumePuffs) {
						if (particleBudget <= 0) break
						val count = if (!gpuShader || puff.kind == PuffKind.LAVA) {
							puff.count
						} else if (b.ticks % 3 == 0) {
							if (puff.count > 1) max(1, puff.count / 2) else puff.count
						} else {
							0
						}
						if (count != 0 || puff.count <= 0) {
							val requested = if (count != puff.count) puff.copy(count = count) else puff
							particleBudget -= spawnPuff(level, requested, particleBudget)
						}
					}
					if (particleBudget > 0 && b.ground != null) {
						particleBudget -= emitDustRing(level, b, base, gpuShader, particleBudget)
					}
				}
				particleBudget -= tickTrails(level, b.trails, particleBudget)
			}
		}
		syncCloudScars(dimension, now)
		if (tsunamis.isNotEmpty()) {
			tsunamis.removeIf { w ->
				(w.finished && w.fadeAt(now) <= 0.0f) || syncLost(w.lastSyncNanos, now)
			}
		}
	}

	// Probe nearby geometry once on arrival. Keep the cost independent of blast radius.
	private fun playEnvironmentalShock(client: Minecraft, blast: ClientBlast, cues: List<SoundCue>) {
		if (cues.isEmpty()) return
		val player = client.player ?: return
		val level = client.level ?: return
		val ear = CinematicClient.viewerPos()?.let { Vec3(it.x, it.y, it.z) } ?: player.eyePosition
		val source = Vec3(blast.center[0], blast.center[1], blast.center[2])
		val delta = source.subtract(ear)
		val direction = delta.normalize()
		fun trace(end: Vec3) = level.clip(ClipContext(ear, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player))
		val sheltered = dev.realistictnt.WorldOps.hasBlastCover(player, blast.center)
		val direct = if (sheltered) cues.map { cue ->
			when {
				cue.inside -> cue
				cue.sound.startsWith("realistic_tnt:blast.boom_") -> {
					val gain = (1.0 - delta.length() / (16.0 * cue.volume.coerceAtLeast(1f))).coerceIn(0.0, 1.0)
					cue.copy(inside = true, volume = (0.65 * gain).toFloat(), pitch = cue.pitch * 0.8f)
				}
				cue.sound.endsWith("crack") -> cue.copy(volume = cue.volume * 0.55f, pitch = cue.pitch * 0.82f)
				else -> cue.copy(pitch = cue.pitch * 0.9f)
			}
		} else cues
		playCues(client, blast, direct)

		// A facade behind the listener returns a single, quieter reflection from that direction.
		if (sheltered || delta.lengthSqr() < 1.0) return
		val boom = cues.firstOrNull { it.sound.contains("blast.boom_") } ?: return
		val wall = trace(ear.subtract(direction.scale(24.0)))
		if (wall.type != HitResult.Type.BLOCK) return
		val distance = ear.distanceTo(wall.location)
		if (distance < 3.0) return
		// The direct cue uses volume to encode its attenuation radius in blocks.
		val directGain = (1.0 - delta.length() / (16.0 * boom.volume.coerceAtLeast(1f))).coerceIn(0.0, 1.0)
		val echoGain = (0.36 * directGain / (1.0 + distance / 24.0)).toFloat()
		if (echoGain < 0.01f) return
		val echo = boom.copy(volume = echoGain, pitch = boom.pitch * 0.88f, delay = 2 + (distance / 4).toInt())
		playCues(client, blast, listOf(echo), ear.add(wall.location.subtract(ear).normalize().scale(2.0)))
	}

	private fun playCues(client: Minecraft, blast: ClientBlast, cues: List<SoundCue>, origin: Vec3? = null) {
		if (cues.isEmpty()) return
		val soundManager = client.soundManager
		val random = SoundInstance.createUnseededRandom()
		for (cue in cues) {
			val id = ResourceLocation.tryParse(cue.sound) ?: continue
			val instance = SimpleSoundInstance(
				id,
				SoundSource.BLOCKS,
				cue.volume,
				cue.pitch,
				random,
				false,
				0,
				if (cue.inside) SoundInstance.Attenuation.NONE else SoundInstance.Attenuation.LINEAR,
				if (cue.inside) 0.0 else origin?.x ?: blast.center[0],
				if (cue.inside) 0.0 else origin?.y ?: blast.center[1],
				if (cue.inside) 0.0 else origin?.z ?: blast.center[2],
				cue.inside,
			)
			if (cue.delay <= 0) {
				soundManager.play(instance)
			} else {
				soundManager.playDelayed(instance, cue.delay)
			}
		}
	}

	private fun applyMuffle(dist: Float, size: Float, nowNanos: Long) {
		val loud = ClientEffectMath.ringing(dist, size) ?: return
		val next = MuffleState(
			fromNanos = nowNanos,
			secs = 3.0f + 5.0f * loud,
			depth = min(loud * 0.9f, 0.75f),
		)
		val existing = muffle
		val keep = existing != null && run {
			val since = max(0L, nowNanos - existing.fromNanos).toFloat() / 1_000_000_000.0f
			ClientEffectMath.muffled(existing.secs, existing.depth, since) < 1.0f - next.depth
		}
		if (!keep) {
			muffle = next
		}
	}

	private fun emitDustRing(level: ClientLevel, blast: ClientBlast, base: DoubleArray, gpuShader: Boolean, maxParticles: Int): Int {
		if (maxParticles <= 0) return 0
		val secs = blast.ticks.toDouble() / 20.0
		if (secs > 1.3 * BlastMath.timeScale(blast.size).toDouble()) return 0
		val radius = ClientEffectMath.dustRingRadius(blast.size, secs)
		val points = if (gpuShader) {
			(4.0 + radius * 0.6).toInt().coerceIn(5, 11)
		} else {
			(6.0 + radius * 1.2).toInt().coerceIn(8, 22)
		}
		val ground = floor(base[1]).toInt()
		val turn = BlastMath.unit(blast.id.toULong(), blast.ticks.toULong())
		val mpos = BlockPos.MutableBlockPos()
		val look: (Int3) -> String = { p -> clientBlockName(level, p.x, p.y, p.z, mpos) }
		val crumbleCount = if (gpuShader) 2 else 4
		val poofCount = if (gpuShader) 1 else 2
		var used = 0
		for (i in 0 until points) {
			if (used >= maxParticles) break
			val angle = 2.0 * PI * (i.toDouble() + turn) / points.toDouble()
			val x = base[0] + radius * cos(angle)
			val z = base[2] + radius * sin(angle)
			val found = BlastMath.surface(floor(x).toInt(), floor(z).toInt(), ground + 3, ground - 4, look) ?: continue
			val (y, name) = found
			if (name.contains("water") || name.contains("lava")) continue
			val atY = y.toDouble() + 0.35
			used += spawnPuff(level, ParticlePuff(PuffKind.BLOCK_CRUMBLE, x, atY, z, 0.35, 0.1, 0.35, 0.04, crumbleCount, name), maxParticles - used)
			if (i % 2 == 0 && used < maxParticles) {
				used += spawnPuff(level, ParticlePuff(PuffKind.POOF, x, atY + 0.25, z, 0.35, 0.15, 0.35, 0.04, poofCount), maxParticles - used)
			}
		}
		return used
	}

	private fun tickTrails(level: ClientLevel, trails: MutableList<Trail>, maxParticles: Int): Int {
		if (trails.isEmpty()) return 0
		val mpos = BlockPos.MutableBlockPos()
		val it = trails.iterator()
		var used = 0
		while (it.hasNext()) {
			val trail = it.next()
			trail.advance()
			if (trail.age > BlastConstants.TRAIL_TICKS) {
				it.remove()
				continue
			}
			if (used >= maxParticles) continue
			if (trail.age > 2) {
				val cell = BlastMath.cellOf(doubleArrayOf(trail.x, trail.y, trail.z))
				val name = clientBlockName(level, cell.x, cell.y, cell.z, mpos)
				if (name.isNotEmpty() && !BlastMath.isAir(name)) {
					it.remove()
					continue
				}
			}
			used += spawnPuff(level, ParticlePuff(PuffKind.SMOKE, trail.x, trail.y, trail.z, 0.08, 0.08, 0.08, 0.01, 2), maxParticles - used)
			if (trail.age <= 14 && trail.age % 2 == 0 && used < maxParticles) {
				used += spawnPuff(level, ParticlePuff(PuffKind.FLAME, trail.x, trail.y, trail.z, 0.05, 0.05, 0.05, 0.0, 1), maxParticles - used)
			}
		}
		return used
	}

	private fun clientBlockName(level: ClientLevel, x: Int, y: Int, z: Int, mpos: BlockPos.MutableBlockPos): String {
		mpos.set(x, y, z)
		if (!level.isInWorldBounds(mpos)) return ""
		if (!level.hasChunk(x shr 4, z shr 4)) return ""
		return WorldOps.blockName(level.getBlockState(mpos))
	}

	private fun resolveBlockState(blockId: String?): BlockState? {
		if (blockId.isNullOrEmpty()) return null
		return blockStateCache.getOrPut(blockId) {
			val id = ResourceLocation.tryParse(blockId) ?: return@getOrPut null
			if (!BuiltInRegistries.BLOCK.containsKey(id)) return@getOrPut null
			BuiltInRegistries.BLOCK.get(id).defaultBlockState()
		}
	}

	private fun spawnPuff(level: ClientLevel, puff: ParticlePuff, maxAllowed: Int = Int.MAX_VALUE): Int {
		if (maxAllowed <= 0) return 0
		val options: ParticleOptions = when (puff.kind) {
			PuffKind.LAVA -> ParticleTypes.LAVA
			PuffKind.FLAME -> ParticleTypes.FLAME
			PuffKind.LARGE_SMOKE -> ParticleTypes.LARGE_SMOKE
			PuffKind.POOF -> ParticleTypes.POOF
			PuffKind.CAMPFIRE_SIGNAL_SMOKE -> ParticleTypes.CAMPFIRE_SIGNAL_SMOKE
			PuffKind.WHITE_ASH -> ParticleTypes.WHITE_ASH
			PuffKind.ASH -> ParticleTypes.ASH
			PuffKind.SMOKE -> ParticleTypes.SMOKE
			PuffKind.DUST_PILLAR -> {
				val state = resolveBlockState(puff.blockId) ?: return 0
				BlockParticleOption(ParticleTypes.DUST_PILLAR, state)
			}
			PuffKind.BLOCK_CRUMBLE -> {
				val state = resolveBlockState(puff.blockId) ?: return 0
				BlockParticleOption(ParticleTypes.BLOCK, state)
			}
			PuffKind.SPLASH -> ParticleTypes.SPLASH
			PuffKind.CLOUD -> ParticleTypes.CLOUD
			PuffKind.BUBBLE -> ParticleTypes.BUBBLE
		}
		val rand = level.random
		if (puff.count <= 0) {
			level.addAlwaysVisibleParticle(
				options,
				true,
				puff.x,
				puff.y,
				puff.z,
				puff.sx * puff.speed,
				puff.sy * puff.speed,
				puff.sz * puff.speed,
			)
			return 1
		}
		val count = min(puff.count, maxAllowed)
		for (i in 0 until count) {
			val px = puff.x + rand.nextGaussian() * puff.sx
			val py = puff.y + rand.nextGaussian() * puff.sy
			val pz = puff.z + rand.nextGaussian() * puff.sz
			val vx = rand.nextGaussian() * puff.speed
			val vy = rand.nextGaussian() * puff.speed
			val vz = rand.nextGaussian() * puff.speed
			level.addAlwaysVisibleParticle(options, true, px, py, pz, vx, vy, vz)
		}
		return count
	}

	@JvmStatic
	fun computeCameraShake(camera: Camera): FloatArray? {
		if (blasts.isEmpty()) return null
		val client = Minecraft.getInstance()
		val dimension = client.level?.dimension()?.location()?.toString() ?: return null
		val now = currentNanos(client.isPaused)
		val pos = camera.position
		val camAt = doubleArrayOf(pos.x, pos.y, pos.z)
		// Vanilla's accessibility "Distortion Effects" slider: 0 turns the shake off for motion-sensitive players.
		val scale = client.options.screenEffectScale().get().toFloat()
		if (scale <= 0.0f) return null

		var pitch = 0.0f
		var yaw = 0.0f
		var roll = 0.0f
		var dy = 0.0f
		var any = false

		for (b in blasts) {
			if (b.dimension != dimension) continue
			val age = b.ageSecs(now)
			val dist = BlastMath.distance(camAt, b.shockCenter()).toFloat()
			val k = scale * ClientEffectMath.shakeStrength(b.size, dist, age, b.visibleFront(now).toFloat())
			if (!k.isFinite() || k < 0.002f) continue
			any = true
			val phase = b.seed * 40.0f
			pitch += k * 0.9f * ClientEffectMath.wobble(age, 5.3f, phase)
			yaw += k * 0.6f * ClientEffectMath.wobble(age, 4.6f, phase + 1.7f)
			roll += k * 0.5f * ClientEffectMath.wobble(age, 6.1f, phase + 3.1f)
			dy += k * 0.04f * ClientEffectMath.wobble(age, 5.8f, phase + 5.9f)
		}
		if (!any || !pitch.isFinite() || !yaw.isFinite() || !roll.isFinite() || !dy.isFinite()) return null
		return floatArrayOf(pitch, yaw, roll, dy)
	}

	/** Vanilla's explosion sound plays at (1 + (r1 - r2) * 0.2) * 0.7: this is its middle. */
	private const val VANILLA_BOOM_PITCH = 0.7f

	/**
	 * Whether [sound] is vanilla's explosion boom for one of our blasts, which we drop so the blast is
	 * not heard twice. Called from `SoundEngine.play` at its HEAD, before the engine resolves the sound:
	 * there `sound.pitch` throws (it reads the not-yet-resolved `Sound`), so the pitch falls back to
	 * vanilla's. This runs inside the explosion packet's handler, where any exception disconnects the
	 * player ("Network Protocol Error"), so it never throws: at worst the vanilla boom plays too.
	 */
	@JvmStatic
	fun shouldDropVanillaExplode(sound: SoundInstance): Boolean = try {
		dropsVanillaExplode(sound)
	} catch (e: RuntimeException) {
		RealisticTnt.LOGGER.warn("[realistic_tnt] could not check a sound for the vanilla boom", e)
		false
	}

	private fun dropsVanillaExplode(sound: SoundInstance): Boolean {
		if (blasts.isEmpty()) return false
		if (sound.location.namespace != "minecraft" || sound.location.path != "entity.generic.explode") {
			return false
		}
		val pitch = try {
			sound.pitch
		} catch (e: NullPointerException) {
			VANILLA_BOOM_PITCH
		}
		val now = currentNanos(Minecraft.getInstance().isPaused)
		val at = doubleArrayOf(sound.x, sound.y, sound.z)
		return blasts.any { b ->
			val age = b.ageSecs(now)
			ClientEffectMath.vanillaBoomOf(
				pitch,
				BlastMath.distance(at, b.center),
				b.size,
				age,
			)
		}
	}

	@JvmStatic
	fun muffleMultiplier(sound: SoundInstance): Float {
		val m = muffle ?: return 1.0f
		if (sound.location.namespace == RealisticTnt.MOD_ID) return 1.0f
		val now = currentNanos(Minecraft.getInstance().isPaused)
		val diff = now - m.fromNanos
		if (diff < 0L) return 1.0f
		val since = diff.toFloat() / 1_000_000_000.0f
		if (since >= m.secs) {
			muffle = null
			return 1.0f
		}
		return ClientEffectMath.muffled(m.secs, m.depth, since)
	}

	fun hasActiveBlasts(dimension: String): Boolean {
		if (blasts.isEmpty() && lingering.isEmpty()) return false
		val now = currentNanos(Minecraft.getInstance().isPaused)
		return blasts.any { b -> b.dimension == dimension && b.isStillActive(now) } ||
			lingering.any { c -> c.dimension == dimension && c.alive(now) }
	}

	/**
	 * Claude M32: when the server is done with a blast that made a mushroom, its cloud stays in the sky on
	 * this client's clock instead of vanishing with the blast. Blasts dropped early (another dimension,
	 * evicted, out of reach before they played out) do not linger.
	 */
	private fun handOffCloud(b: ClientBlast, nowNanos: Long) {
		if (b.size <= 0.0f || lingering.any { it.id == b.id && it.dimension == b.dimension }) return
		val life = NuclearWinterMath.cloudLifeSecs(b.size)
		val ownLife = BlastMath.lifeSecs(b.size)
		if (life <= ownLife + 1.0f) return
		val age = b.ageSecs(nowNanos)
		if (!age.isFinite() || age < ownLife * 0.5f || age >= life) return
		while (lingering.size >= MAX_LINGERING) {
			lingering.removeAt(0)
		}
		val flags = (if (b.ground != null) 1.0f else 0.0f) + (if (b.flashCovered) 2.0f else 0.0f) + (if (b.thermobaric) 4.0f else 0.0f)
		lingering.add(
			LingeringCloud(
				id = b.id,
				dimension = b.dimension,
				centerX = b.center[0],
				originY = b.originY(),
				centerZ = b.center[2],
				size = b.size,
				seed = b.seed,
				flags = flags,
				// Past every ring the shader draws, so the lingering cloud never shows a shock front again.
				front = maxOf(BlastMath.shockRange(b.size), b.size * 6.0f, 40.0f) + 1.0f,
				startAge = age,
				startNanos = nowNanos,
				lifeSecs = life,
				driftX = b.driftX,
				driftZ = b.driftZ,
			)
		)
	}

	/** Claude M32: push every mushroom cap in this dimension along with the wind for one client tick. */
	private fun driftWithWind(level: ClientLevel, dimension: String, nowNanos: Long) {
		if (blasts.isEmpty() && lingering.isEmpty()) return
		val wind = NuclearWinterMath.windAt(level.gameTime.toDouble(), level.getRainLevel(1.0f), level.getThunderLevel(1.0f))
		val dt = 0.05
		for (b in blasts) {
			if (b.dimension != dimension) continue
			val push = NuclearWinterMath.windExposure(b.ageSecs(nowNanos) / BlastMath.timeScale(b.size)) * dt
			b.driftX += wind[0] * push
			b.driftZ += wind[1] * push
		}
		shockOtherClouds(dimension, nowNanos, dt)
		val dead = ArrayList<LingeringCloud>()
		for (c in lingering) {
			if (!c.alive(nowNanos)) {
				dead.add(c)
				continue
			}
			if (c.dimension != dimension) continue
			val push = NuclearWinterMath.windExposure(c.ageSecs(nowNanos) / BlastMath.timeScale(c.size)) * dt
			c.driftX += wind[0] * push
			c.driftZ += wind[1] * push
		}
		if (dead.isNotEmpty()) lingering.removeAll(dead.toSet())
	}

	/** A blast's shock wave shoves the clouds of the other blasts around it outward, on top of the wind. */
	private fun shockOtherClouds(dimension: String, nowNanos: Long, dt: Double) {
		for (src in blasts) {
			if (src.dimension != dimension || src.shockDone(nowNanos)) continue
			val o = src.shockCenter()
			val s = src.size.toDouble()
			val front = src.visibleFront(nowNanos)
			val speed = BlastMath.shockSpeed(src.size).toDouble()
			fun shove(x: Double, z: Double, apply: (Double, Double) -> Unit) {
				val dx = x - o[0]
				val dz = z - o[2]
				val d = sqrt(dx * dx + dz * dz)
				if (d < 1.0) return
				val step = CloudPushMath.pushStep(s, front, speed, dt, d)
				if (step > 0.0) apply(dx / d * step, dz / d * step)
			}
			for (b in blasts) {
				if (b === src || b.dimension != dimension) continue
				shove(b.center[0] + b.driftX, b.center[2] + b.driftZ) { px, pz -> b.driftX += px; b.driftZ += pz }
			}
			for (c in lingering) {
				if (c.dimension != dimension) continue
				shove(c.centerX + c.driftX, c.centerZ + c.driftZ) { px, pz -> c.driftX += px; c.driftZ += pz }
			}
		}
	}

	/** Snapshot of a live client-side blast for cinematic camera tracking and shockwave timing. */
	data class LiveBlastInfo(
		val id: Long,
		val center: V3,
		val shockCenter: V3,
		val groundY: Double?,
		val size: Double,
		val ageSecs: Double,
		val visibleFront: Double,
		val shockSpeed: Double,
	)

	fun liveBlast(blastId: Long, dimension: String): LiveBlastInfo? {
		if (blasts.isEmpty()) return null
		val now = currentNanos(Minecraft.getInstance().isPaused)
		val b = if (blastId >= 0L) {
			blasts.firstOrNull { it.id == blastId && it.dimension == dimension }
		} else {
			null
		} ?: return null
		return toLiveBlastInfo(b, now)
	}

	fun latestBlast(dimension: String): LiveBlastInfo? {
		if (blasts.isEmpty()) return null
		val now = currentNanos(Minecraft.getInstance().isPaused)
		val b = blasts.lastOrNull { it.dimension == dimension && it.isStillActive(now) }
			?: blasts.lastOrNull { it.dimension == dimension }
			?: return null
		return toLiveBlastInfo(b, now)
	}

	private fun toLiveBlastInfo(b: ClientBlast, nowNanos: Long): LiveBlastInfo {
		val sc = b.shockCenter()
		return LiveBlastInfo(
			id = b.id,
			center = V3(b.center[0], b.center[1], b.center[2]),
			shockCenter = V3(sc[0], sc[1], sc[2]),
			groundY = b.ground,
			size = b.size.toDouble(),
			ageSecs = b.ageSecs(nowNanos).toDouble(),
			visibleFront = b.visibleFront(nowNanos),
			shockSpeed = BlastMath.shockSpeed(b.size).toDouble(),
		)
	}

	fun activeSlots(dimension: String, camX: Double = 0.0, camY: Double = 0.0, camZ: Double = 0.0): Array<FloatArray> {
		for (arr in slotOut) {
			arr[0] = 0.0f
			arr[1] = 0.0f
			arr[2] = 0.0f
			arr[3] = 0.0f
		}
		if (blasts.isEmpty() && lingering.isEmpty()) return slotOut
		for (k in 0 until BlastConstants.WAVE_SLOTS) {
			topSlotBlasts[k] = null
			topSlotLinger[k] = null
			topSlotScores[k] = -1.0f
		}
		val now = currentNanos(Minecraft.getInstance().isPaused)
		for (b in blasts) {
			if (b.dimension != dimension || b.size <= 0.0f) continue
			val age = b.ageSecs(now)
			if (age < 0.0f) continue
			val life = max(BlastMath.lifeSecs(b.size), 1e-3f)
			val front = b.visibleFront(now).toFloat()
			val range = BlastMath.shockRange(b.size)
			if (age >= life && front >= range) continue
			val dx = b.center[0] + b.driftX - camX
			val dy = b.originY() - camY
			val dz = b.center[2] + b.driftZ - camZ
			val maxReach = max(range.toDouble(), b.size.toDouble() * 7.5) + 128.0
			if (dx * dx + dy * dy + dz * dz > maxReach * maxReach) continue
			val score = b.size * (1.0f - (age / life).coerceIn(0.0f, 0.99f))
			insertSlot(score, b, null)
		}
		for (c in lingering) {
			if (c.dimension != dimension || !c.alive(now)) continue
			val dx = c.centerX + c.driftX - camX
			val dy = c.originY - camY
			val dz = c.centerZ + c.driftZ - camZ
			// The cap of an old cloud spreads to several times the blast size; keep it in view from afar.
			val maxReach = c.size.toDouble() * 12.0 + 256.0
			if (dx * dx + dy * dy + dz * dz > maxReach * maxReach) continue
			// A live blast always wins a slot over the leftover cloud of an older one.
			val score = c.size * 0.3f * (1.0f - (c.ageSecs(now) / c.lifeSecs).coerceIn(0.0f, 0.99f))
			insertSlot(score, null, c)
		}
		val drifts = BlastConstants.WAVE_SLOTS * 2
		for (slot in 0 until BlastConstants.WAVE_SLOTS) {
			val p0 = slotOut[slot * 2]
			val p1 = slotOut[slot * 2 + 1]
			val p2 = slotOut[drifts + slot]
			val b = topSlotBlasts[slot]
			val c = topSlotLinger[slot]
			if (b != null) {
				val age = b.ageSecs(now)
				val front = b.visibleFront(now).toFloat()
				p0[0] = (b.center[0] - camX).toFloat()
				p0[1] = (b.originY() - camY).toFloat()
				p0[2] = (b.center[2] - camZ).toFloat()
				p0[3] = age
				p1[0] = b.size
				p1[1] = b.seed
				p1[2] = (if (b.ground != null) 1.0f else 0.0f) + (if (b.flashCovered) 2.0f else 0.0f) + (if (b.thermobaric) 4.0f else 0.0f)
				p1[3] = 1.0f + front
				p2[0] = b.driftX.toFloat()
				p2[1] = 0.0f
				p2[2] = b.driftZ.toFloat()
				p2[3] = NuclearWinterMath.cloudLifeSecs(b.size)
			} else if (c != null) {
				p0[0] = (c.centerX - camX).toFloat()
				p0[1] = (c.originY - camY).toFloat()
				p0[2] = (c.centerZ - camZ).toFloat()
				p0[3] = c.ageSecs(now)
				p1[0] = c.size
				p1[1] = c.seed
				p1[2] = c.flags
				p1[3] = 1.0f + c.front
				p2[0] = c.driftX.toFloat()
				p2[1] = 0.0f
				p2[2] = c.driftZ.toFloat()
				p2[3] = c.lifeSecs
			} else {
				break
			}
		}
		return slotOut
	}

	private fun insertSlot(score: Float, b: ClientBlast?, c: LingeringCloud?) {
		for (k in 0 until BlastConstants.WAVE_SLOTS) {
			if (score > topSlotScores[k]) {
				for (j in BlastConstants.WAVE_SLOTS - 1 downTo k + 1) {
					topSlotBlasts[j] = topSlotBlasts[j - 1]
					topSlotLinger[j] = topSlotLinger[j - 1]
					topSlotScores[j] = topSlotScores[j - 1]
				}
				topSlotBlasts[k] = b
				topSlotLinger[k] = c
				topSlotScores[k] = score
				return
			}
		}
	}

	private fun liveCloudInputs(dimension: String, nowNanos: Long): List<CloudBlastInput> {
		if (blasts.isEmpty()) return emptyList()
		val out = ArrayList<CloudBlastInput>(blasts.size)
		for (b in blasts) {
			if (b.dimension != dimension || !b.isStillActive(nowNanos)) continue
			val origin = b.origin()
			out.add(
				CloudBlastInput(
					id = b.id,
					dimension = dimension,
					originX = origin[0],
					originY = origin[1],
					originZ = origin[2],
					grounded = b.ground != null,
					size = b.size,
					ageSecs = b.ageSecs(nowNanos),
					// Clouds follow the airborne shock at its own speed instead of waiting for the server's carving front.
					front = max(b.visibleFront(nowNanos).toFloat(), min(max(b.size * 7.5f, CloudPushMath.reach(b.size.toDouble()).toFloat() * 1.05f), BlastMath.shockSpeed(b.size) * b.ageSecs(nowNanos))),
				)
			)
		}
		return out
	}

	private fun syncCloudScarsIfActive(client: Minecraft, dimension: String, nowNanos: Long) {
		val clientDim = client.level?.dimension()?.location()?.toString()
		if (clientDim == null || clientDim == dimension) {
			syncCloudScars(dimension, nowNanos)
		}
	}

	private fun syncCloudScars(dimension: String, nowNanos: Long) {
		val prevDim = activeCloudDimension
		if (prevDim != null && prevDim != dimension) {
			cloudScars.clearOtherDimensions(dimension)
		}
		activeCloudDimension = dimension
		cloudScars.sync(dimension, liveCloudInputs(dimension, nowNanos), nowNanos)
	}

	fun hasActiveCloudScars(dimension: String): Boolean {
		val now = currentNanos(Minecraft.getInstance().isPaused)
		val prevDim = activeCloudDimension
		if (prevDim != null && prevDim != dimension) {
			cloudScars.clearOtherDimensions(dimension)
		}
		activeCloudDimension = dimension
		return cloudScars.hasActiveScars(dimension, now)
	}

	fun resolveCloudWaves(
		dimension: String,
		camX: Double,
		camY: Double,
		camZ: Double,
		distortion: Float,
	): CloudWaveSnapshot {
		val now = currentNanos(Minecraft.getInstance().isPaused)
		val prevDim = activeCloudDimension
		if (prevDim != null && prevDim != dimension) {
			cloudScars.clearOtherDimensions(dimension)
		}
		activeCloudDimension = dimension
		return cloudScars.resolve(dimension, camX, camY, camZ, now, distortion, liveCloudInputs(dimension, now))
	}

	fun hasActiveTsunamis(dimension: String): Boolean {
		if (tsunamis.isEmpty()) return false
		val now = currentNanos(Minecraft.getInstance().isPaused)
		return tsunamis.any { w -> w.dimension == dimension && w.fadeAt(now) > 0.0f }
	}

	/** (wave, shader age in seconds, fade 0..1) for the waves to draw, oldest first. */
	fun activeTsunamis(dimension: String, maxSlots: Int = 2): List<Triple<ClientTsunami, Float, Float>> {
		if (tsunamis.isEmpty()) return emptyList()
		val now = currentNanos(Minecraft.getInstance().isPaused)
		return tsunamis
			.asSequence()
			.filter { it.dimension == dimension }
			.mapNotNull { w ->
				val fade = w.fadeAt(now)
				if (fade > 0.0f) Triple(w, w.shaderAgeSecs(now), fade) else null
			}
			.sortedBy { it.first.bornNanos }
			.take(maxSlots)
			.toList()
	}
}
