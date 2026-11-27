package dev.realistictnt.client

import dev.realistictnt.BlastPuffPayload
import dev.realistictnt.BlastSpawnPayload
import dev.realistictnt.BlastTrailsPayload
import dev.realistictnt.RealisticTnt
import dev.realistictnt.TsunamiSpawnPayload
import dev.realistictnt.core.BlastConstants
import dev.realistictnt.core.BlastMath
import dev.realistictnt.core.ClientEffectMath
import dev.realistictnt.core.Int3
import dev.realistictnt.core.ParticlePuff
import dev.realistictnt.core.PuffKind
import dev.realistictnt.core.ShownBlast
import dev.realistictnt.core.Trail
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
import net.minecraft.resources.Identifier
import net.minecraft.sounds.SoundSource
import net.minecraft.world.level.block.state.BlockState
import java.util.concurrent.CopyOnWriteArrayList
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
		val trails: MutableList<Trail> = mutableListOf(),
	) {
		fun origin(): DoubleArray {
			val y = ground ?: (center[1] - size.toDouble() * 0.45)
			return doubleArrayOf(center[0], y, center[2])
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
	) {
		fun lifeSecs(): Float =
			(travelDist + thickness * 0.9f) / max(speedBlocksPerSec, 1.0f) + 1.0f
	}

	data class ClientCloudWave(
		val id: Long,
		val dimension: String,
		val origin: DoubleArray,
		var size: Float,
		val seed: Float,
		var bornNanos: Long,
		var holdSecs: Float,
		var totalSecs: Float,
	)

	private data class MuffleState(
		var fromNanos: Long,
		val secs: Float,
		val depth: Float,
	)

	private val debugEnabled: Boolean = System.getenv("REALISTIC_TNT_DEBUG") != null
	private val blasts = CopyOnWriteArrayList<ClientBlast>()
	private val tsunamis = CopyOnWriteArrayList<ClientTsunami>()
	private val cloudWaves = CopyOnWriteArrayList<ClientCloudWave>()

	@Volatile
	private var muffle: MuffleState? = null

	@Volatile
	private var pauseStartNanos: Long? = null

	@Volatile
	private var effectiveNowNanos: Long = System.nanoTime()

	fun clear() {
		blasts.clear()
		tsunamis.clear()
		cloudWaves.clear()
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
			}
			for (c in cloudWaves) {
				c.bornNanos += delta
			}
			muffle?.let { it.fromNanos += delta }
			pauseStartNanos = null
		}
		effectiveNowNanos = realNow
		return realNow
	}

	fun onBlastSpawn(client: Minecraft, payload: BlastSpawnPayload) {
		val now = currentNanos(client.isPaused)
		val existing = blasts.firstOrNull { it.id == payload.blastId && it.dimension == payload.dimension }
		if (existing != null) {
			existing.power = payload.power
			existing.yieldTnt = payload.yieldTnt
			existing.size = payload.size
			if (ClientEffectMath.canPushClouds(payload.yieldTnt)) {
				recordCloudWave(payload.blastId, payload.dimension, existing.origin(), payload.size, payload.seed, now)
			}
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
			size = payload.size,
			seed = payload.seed,
			bornNanos = now,
		)
		blasts.add(blast)
		if (ClientEffectMath.canPushClouds(payload.yieldTnt)) {
			recordCloudWave(payload.blastId, payload.dimension, blast.origin(), payload.size, payload.seed, now)
		}

		val level = client.level ?: return
		if (level.dimension().identifier().toString() != payload.dimension) return

		if (!payload.isUpdate) {
			for (puff in ClientEffectMath.burst(center, payload.power, payload.size)) {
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

	fun onBlastTrails(payload: BlastTrailsPayload) {
		val blast = blasts.firstOrNull { it.id == payload.blastId && it.dimension == payload.dimension } ?: return
		for (t in payload.trails) {
			if (blast.trails.size >= BlastConstants.MAX_TRAILS) break
			blast.trails.add(Trail(t.x, t.y, t.z, t.vx, t.vy, t.vz, 0))
		}
	}

	fun onBlastPuff(client: Minecraft, payload: BlastPuffPayload) {
		val level = client.level ?: return
		if (level.dimension().identifier().toString() != payload.dimension) return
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

	private fun recordCloudWave(
		blastId: Long,
		dimension: String,
		origin: DoubleArray,
		size: Float,
		seed: Float,
		nowNanos: Long,
	) {
		val hold = ClientEffectMath.cloudHoldSecs(size)
		val total = ClientEffectMath.cloudLifeSecs(size)
		val existing = cloudWaves.firstOrNull { it.id == blastId && it.dimension == dimension }
		if (existing != null) {
			existing.size = size
			existing.holdSecs = hold
			existing.totalSecs = total
			return
		}
		if (cloudWaves.size >= ClientEffectMath.CLOUD_WAVE_SLOTS) {
			cloudWaves.removeAt(0)
		}
		cloudWaves.add(
			ClientCloudWave(
				id = blastId,
				dimension = dimension,
				origin = origin.copyOf(),
				size = size,
				seed = seed,
				bornNanos = nowNanos,
				holdSecs = hold,
				totalSecs = total,
			)
		)
	}

	fun onTsunamiSpawn(client: Minecraft, payload: TsunamiSpawnPayload) {
		val now = currentNanos(client.isPaused)
		tsunamis.removeIf { it.id == payload.waveId && it.dimension == payload.dimension }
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
		val dimension = level.dimension().identifier().toString()
		val playerPos = doubleArrayOf(player.x, player.y, player.z)

		val toRemove = mutableListOf<ClientBlast>()
		for (b in blasts) {
			val ageSecs = (now - b.bornNanos).toDouble() / 1_000_000_000.0
			if (ageSecs > BlastMath.lifeSecs(b.size).toDouble() + 1.0 && b.ticks > BlastMath.lifeTicks(b.size)) {
				toRemove.add(b)
				continue
			}
			if (b.dimension != dimension) continue

			if (!b.heard) {
				b.heard = true
				triggerSounds(client, b, playerPos, now)
			}

			b.ticks += 1
			val base = b.origin()
			for (puff in ClientEffectMath.plume(b.ticks, base, b.power, b.size)) {
				spawnPuff(level, puff)
			}
			if (b.ground != null) {
				emitDustRing(level, b, base)
			}
			tickTrails(level, b.trails)
		}
		if (toRemove.isNotEmpty()) {
			blasts.removeAll(toRemove.toSet())
		}
		if (tsunamis.isNotEmpty()) {
			tsunamis.removeIf { w ->
				val age = (now - w.bornNanos).toFloat() / 1_000_000_000.0f
				age > w.lifeSecs()
			}
		}
		if (cloudWaves.isNotEmpty()) {
			cloudWaves.removeIf { c ->
				val age = (now - c.bornNanos).toFloat() / 1_000_000_000.0f
				age > c.totalSecs + 2.0f
			}
		}
	}

	private fun triggerSounds(client: Minecraft, blast: ClientBlast, playerPos: DoubleArray, nowNanos: Long) {
		val dist = BlastMath.distance(playerPos, blast.center).toFloat()
		val cues = ClientEffectMath.boom(dist, blast.size)
		if (debugEnabled) {
			RealisticTnt.LOGGER.info(
				"[realistic_tnt] heard {} blocks off (size {}, reach {}): {}",
				"%.1f".format(dist),
				"%.1f".format(blast.size),
				"%.0f".format(BlastMath.shockRange(blast.size)),
				cues.map { "${it.sound}@${it.delay}t" },
			)
		}
		val soundManager = client.soundManager
		val random = SoundInstance.createUnseededRandom()
		for (cue in cues) {
			val id = Identifier.tryParse(cue.sound) ?: continue
			val instance = SimpleSoundInstance(
				id,
				SoundSource.BLOCKS,
				cue.volume,
				cue.pitch,
				random,
				false,
				0,
				if (cue.inside) SoundInstance.Attenuation.NONE else SoundInstance.Attenuation.LINEAR,
				if (cue.inside) 0.0 else blast.center[0],
				if (cue.inside) 0.0 else blast.center[1],
				if (cue.inside) 0.0 else blast.center[2],
				cue.inside,
			)
			if (cue.delay <= 0) {
				soundManager.play(instance)
			} else {
				soundManager.playDelayed(instance, cue.delay)
			}
		}

		val loud = ClientEffectMath.ringing(dist, blast.size)
		if (loud != null) {
			val arrivesSecs = ClientEffectMath.soundDelay(dist, blast.size).toDouble() / 20.0
			val next = MuffleState(
				fromNanos = nowNanos + (arrivesSecs * 1_000_000_000.0).toLong(),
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
	}

	private fun emitDustRing(level: ClientLevel, blast: ClientBlast, base: DoubleArray) {
		val secs = blast.ticks.toDouble() / 20.0
		if (secs > 1.3 * BlastMath.timeScale(blast.size).toDouble()) return
		val radius = ClientEffectMath.dustRingRadius(blast.size, secs)
		val points = (6.0 + radius * 1.2).toInt().coerceIn(8, 22)
		val ground = floor(base[1]).toInt()
		val turn = BlastMath.unit(blast.id.toULong(), blast.ticks.toULong())
		val look: (Int3) -> String = { p -> clientBlockName(level, p.x, p.y, p.z) }
		for (i in 0 until points) {
			val angle = 2.0 * PI * (i.toDouble() + turn) / points.toDouble()
			val x = base[0] + radius * cos(angle)
			val z = base[2] + radius * sin(angle)
			val found = BlastMath.surface(floor(x).toInt(), floor(z).toInt(), ground + 3, ground - 4, look) ?: continue
			val (y, name) = found
			if (name.contains("water") || name.contains("lava")) continue
			val atY = y.toDouble() + 0.35
			spawnPuff(level, ParticlePuff(PuffKind.BLOCK_CRUMBLE, x, atY, z, 0.35, 0.1, 0.35, 0.04, 4, name))
			if (i % 2 == 0) {
				spawnPuff(level, ParticlePuff(PuffKind.POOF, x, atY + 0.25, z, 0.35, 0.15, 0.35, 0.04, 2))
			}
		}
	}

	private fun tickTrails(level: ClientLevel, trails: MutableList<Trail>) {
		val it = trails.iterator()
		while (it.hasNext()) {
			val trail = it.next()
			trail.advance()
			if (trail.age > BlastConstants.TRAIL_TICKS) {
				it.remove()
				continue
			}
			if (trail.age > 2) {
				val cell = BlastMath.cellOf(doubleArrayOf(trail.x, trail.y, trail.z))
				val name = clientBlockName(level, cell.x, cell.y, cell.z)
				if (name.isNotEmpty() && !BlastMath.isAir(name)) {
					it.remove()
					continue
				}
			}
			spawnPuff(level, ParticlePuff(PuffKind.SMOKE, trail.x, trail.y, trail.z, 0.08, 0.08, 0.08, 0.01, 2))
			if (trail.age <= 14 && trail.age % 2 == 0) {
				spawnPuff(level, ParticlePuff(PuffKind.FLAME, trail.x, trail.y, trail.z, 0.05, 0.05, 0.05, 0.0, 1))
			}
		}
	}

	private fun clientBlockName(level: ClientLevel, x: Int, y: Int, z: Int): String {
		val pos = BlockPos(x, y, z)
		if (!level.isInWorldBounds(pos)) return ""
		if (!level.hasChunk(x shr 4, z shr 4)) return ""
		return BuiltInRegistries.BLOCK.getKey(level.getBlockState(pos).block).toString()
	}

	private fun resolveBlockState(blockId: String?): BlockState? {
		if (blockId.isNullOrEmpty()) return null
		val id = Identifier.tryParse(blockId) ?: return null
		if (!BuiltInRegistries.BLOCK.containsKey(id)) return null
		return BuiltInRegistries.BLOCK.getValue(id).defaultBlockState()
	}

	private fun spawnPuff(level: ClientLevel, puff: ParticlePuff) {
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
				val state = resolveBlockState(puff.blockId) ?: return
				BlockParticleOption(ParticleTypes.DUST_PILLAR, state)
			}
			PuffKind.BLOCK_CRUMBLE -> {
				val state = resolveBlockState(puff.blockId) ?: return
				BlockParticleOption(ParticleTypes.BLOCK_CRUMBLE, state)
			}
			PuffKind.SPLASH -> ParticleTypes.SPLASH
			PuffKind.CLOUD -> ParticleTypes.CLOUD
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
			return
		}
		for (i in 0 until puff.count) {
			val px = puff.x + rand.nextGaussian() * puff.sx
			val py = puff.y + rand.nextGaussian() * puff.sy
			val pz = puff.z + rand.nextGaussian() * puff.sz
			val vx = rand.nextGaussian() * puff.speed
			val vy = rand.nextGaussian() * puff.speed
			val vz = rand.nextGaussian() * puff.speed
			level.addAlwaysVisibleParticle(options, true, px, py, pz, vx, vy, vz)
		}
	}

	@JvmStatic
	fun computeCameraShake(camera: Camera): FloatArray? {
		if (blasts.isEmpty()) return null
		val client = Minecraft.getInstance()
		val dimension = client.level?.dimension()?.identifier()?.toString() ?: return null
		val now = currentNanos(client.isPaused)
		val pos = camera.position()
		val camAt = doubleArrayOf(pos.x, pos.y, pos.z)

		var pitch = 0.0f
		var yaw = 0.0f
		var roll = 0.0f
		var dy = 0.0f
		var any = false

		for (b in blasts) {
			if (b.dimension != dimension) continue
			val age = (now - b.bornNanos).toFloat() / 1_000_000_000.0f
			val dist = BlastMath.distance(camAt, b.center).toFloat()
			val k = ClientEffectMath.shakeStrength(b.size, dist, age)
			if (k < 0.002f) continue
			any = true
			val phase = b.seed * 40.0f
			pitch += k * 0.9f * ClientEffectMath.wobble(age, 5.3f, phase)
			yaw += k * 0.6f * ClientEffectMath.wobble(age, 4.6f, phase + 1.7f)
			roll += k * 0.5f * ClientEffectMath.wobble(age, 6.1f, phase + 3.1f)
			dy += k * 0.04f * ClientEffectMath.wobble(age, 5.8f, phase + 5.9f)
		}
		return if (any) floatArrayOf(pitch, yaw, roll, dy) else null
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
		if (sound.identifier.namespace != "minecraft" || sound.identifier.path != "entity.generic.explode") {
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
			val age = (now - b.bornNanos).toFloat() / 1_000_000_000.0f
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
		if (sound.identifier.namespace == RealisticTnt.MOD_ID) return 1.0f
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
		if (blasts.isEmpty()) return false
		val now = currentNanos(Minecraft.getInstance().isPaused)
		return blasts.any { b ->
			b.dimension == dimension &&
				b.size > 0.0f &&
				((now - b.bornNanos).toFloat() / 1_000_000_000.0f) in 0.0f..BlastMath.lifeSecs(b.size)
		}
	}

	fun activeSlots(dimension: String): Array<FloatArray> {
		val now = currentNanos(Minecraft.getInstance().isPaused)
		val shown = blasts
			.filter { it.dimension == dimension }
			.map { b ->
				ShownBlast(
					origin = b.origin(),
					age = (now - b.bornNanos).toFloat() / 1_000_000_000.0f,
					size = b.size,
					seed = b.seed,
					grounded = b.ground != null,
				)
			}
		return ClientEffectMath.slots(shown)
	}

	fun hasActiveTsunamis(dimension: String): Boolean {
		if (tsunamis.isEmpty()) return false
		val now = currentNanos(Minecraft.getInstance().isPaused)
		return tsunamis.any { w ->
			w.dimension == dimension &&
				((now - w.bornNanos).toFloat() / 1_000_000_000.0f) in 0.0f..w.lifeSecs()
		}
	}

	fun activeTsunamis(dimension: String, maxSlots: Int = 2): List<Pair<ClientTsunami, Float>> {
		if (tsunamis.isEmpty()) return emptyList()
		val now = currentNanos(Minecraft.getInstance().isPaused)
		return tsunamis
			.asSequence()
			.filter { it.dimension == dimension }
			.mapNotNull { w ->
				val age = (now - w.bornNanos).toFloat() / 1_000_000_000.0f
				if (age in 0.0f..w.lifeSecs()) w to age else null
			}
			.sortedBy { it.second }
			.take(maxSlots)
			.toList()
	}

	fun activeCloudWaves(
		dimension: String,
		maxSlots: Int = ClientEffectMath.CLOUD_WAVE_SLOTS,
	): List<Pair<ClientCloudWave, Float>> {
		if (cloudWaves.isEmpty()) return emptyList()
		val now = currentNanos(Minecraft.getInstance().isPaused)
		return cloudWaves
			.asSequence()
			.filter { it.dimension == dimension }
			.mapNotNull { c ->
				val age = (now - c.bornNanos).toFloat() / 1_000_000_000.0f
				if (age in 0.0f..(c.totalSecs + 1.0f)) c to age else null
			}
			.sortedBy { it.second }
			.take(maxSlots)
			.toList()
	}
}
