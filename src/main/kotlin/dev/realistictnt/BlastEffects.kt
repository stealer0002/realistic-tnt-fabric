package dev.realistictnt

import dev.realistictnt.core.BlastConstants
import dev.realistictnt.core.BlastMath
import dev.realistictnt.core.BlastProfile
import dev.realistictnt.core.BlastState
import dev.realistictnt.core.PuffKind
import dev.realistictnt.core.Trail
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.level.block.state.BlockState
import kotlin.math.max

/**
 * Emits S2C networking packets for blast spawns, updates, trails, and world-triggered particle puffs.
 */
object BlastEffects {
	fun onBlastBurst(level: ServerLevel, center: DoubleArray, power: Float, size: Float, crumbStates: List<BlockState>) {
		// Burst particles and crumble bursts are spawned client-side when BlastSpawnPayload arrives.
	}

	fun onPlumeTick(level: ServerLevel, ticks: Int, base: DoubleArray, power: Float, size: Float) {
		// Derived locally on each client in ClientBlastManager to avoid 32-block limit and packet spam.
	}

	fun onDustRing(level: ServerLevel, blastId: Long, ticks: Int, base: DoubleArray, size: Float) {
		// Derived locally on each client in ClientBlastManager using local chunk block states.
	}

	fun onTrailTick(level: ServerLevel, trails: MutableList<Trail>) {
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
				if (!BlastMath.isAir(WorldOps.blockName(level, cell.x, cell.y, cell.z))) {
					it.remove()
				}
			}
		}
	}

	fun onCraterSlumpPuff(level: ServerLevel, x: Int, topY: Int, z: Int) {
		sendPuff(
			level = level,
			kind = PuffKind.POOF,
			x = x.toDouble() + 0.5,
			y = topY.toDouble() + 0.5,
			z = z.toDouble() + 0.5,
			sx = 0.6f,
			sy = 0.3f,
			sz = 0.6f,
			speed = 0.04f,
			count = 3,
		)
	}

	fun onEjectaPuff(level: ServerLevel, x: Double, y: Double, z: Double) {
		sendPuff(
			level = level,
			kind = PuffKind.LARGE_SMOKE,
			x = x,
			y = y,
			z = z,
			sx = 0.5f,
			sy = 0.3f,
			sz = 0.5f,
			speed = 0.06f,
			count = 2,
		)
	}

	fun onLiftCrumbs(level: ServerLevel, state: BlockState, x: Double, y: Double, z: Double) {
		sendPuff(
			level = level,
			kind = PuffKind.BLOCK_CRUMBLE,
			x = x,
			y = y + 0.6,
			z = z,
			sx = 0.5f,
			sy = 0.3f,
			sz = 0.5f,
			speed = 0.2f,
			count = 6,
			blockId = WorldOps.blockName(state),
		)
	}

	fun onGroundDust(level: ServerLevel, state: BlockState, x: Double, y: Double, z: Double, intensity: Double = 1.0) {
		val crumbleCount = (3.5 * intensity).toInt().coerceIn(2, 6)
		val poofCount = (2.5 * intensity).toInt().coerceIn(2, 5)
		sendPuff(
			level = level,
			kind = PuffKind.BLOCK_CRUMBLE,
			x = x,
			y = y + 0.25,
			z = z,
			sx = 0.6f,
			sy = 0.18f,
			sz = 0.6f,
			speed = 0.04f,
			count = crumbleCount,
			blockId = WorldOps.blockName(state),
		)
		sendPuff(
			level = level,
			kind = PuffKind.POOF,
			x = x,
			y = y + 0.3,
			z = z,
			sx = 0.8f,
			sy = 0.28f,
			sz = 0.8f,
			speed = 0.06f,
			count = poofCount,
		)
		if (intensity >= 1.2) {
			val smokeCount = (1.5 * intensity).toInt().coerceIn(1, 2)
			sendPuff(
				level = level,
				kind = PuffKind.LARGE_SMOKE,
				x = x,
				y = y + 0.35,
				z = z,
				sx = 0.7f,
				sy = 0.22f,
				sz = 0.7f,
				speed = 0.04f,
				count = smokeCount,
			)
		}
	}

	fun onImpactPuff(level: ServerLevel, x: Double, y: Double, z: Double, radius: Double) {
		sendPuff(
			level = level,
			kind = PuffKind.POOF,
			x = x,
			y = y + 0.5,
			z = z,
			sx = (radius * 0.4).toFloat(),
			sy = 0.3f,
			sz = (radius * 0.4).toFloat(),
			speed = 0.08f,
			count = (6 + (radius * 3.0).toInt()).coerceAtMost(24),
		)
	}

	fun onTsunamiSpray(level: ServerLevel, x: Double, y: Double, z: Double, height: Double) {
		val splashCount = (height * 0.7).toInt().coerceIn(2, 10)
		sendPuff(
			level,
			PuffKind.SPLASH,
			x,
			y + 0.6,
			z,
			sx = 0.65f,
			sy = 0.5f,
			sz = 0.65f,
			speed = 0.35f,
			count = splashCount,
		)
		if (height >= 4.0) {
			sendPuff(
				level,
				PuffKind.CLOUD,
				x,
				y + 0.4,
				z,
				sx = 0.5f,
				sy = 0.3f,
				sz = 0.5f,
				speed = 0.08f,
				count = (height * 0.25).toInt().coerceIn(1, 4),
			)
		}
	}

	fun onUnderwaterBubble(level: ServerLevel, x: Double, y: Double, z: Double) {
		sendPuff(
			level,
			PuffKind.BUBBLE,
			x,
			y,
			z,
			sx = 0.0f,
			sy = 1.0f,
			sz = 0.0f,
			speed = 0.12f,
			count = 0,
		)
	}

	fun onUnderwaterRupture(level: ServerLevel, x: Double, surfaceY: Double, z: Double) {
		// Four deterministic upward splashes form a narrow water column without placing any fluid blocks.
		for (step in 0..3) {
			sendPuff(
				level,
				PuffKind.SPLASH,
				x,
				surfaceY + step * 1.25,
				z,
				sx = 0.0f,
				sy = 1.0f,
				sz = 0.0f,
				speed = 0.38f,
				count = 0,
			)
		}
		sendPuff(
			level,
			PuffKind.CLOUD,
			x,
			surfaceY + 1.8,
			z,
			sx = 1.1f,
			sy = 0.35f,
			sz = 1.1f,
			speed = 0.08f,
			count = 10,
		)
	}

	fun onBlastCreated(level: ServerLevel, blast: BlastState, crumbStates: List<BlockState> = emptyList()) {
		if (NuclearWinter.isNuclearBlast(blast)) {
			NuclearWinter.onBlast(level, blast)
		}
		val spawnReach = max(512.0, BlastMath.shockRange(blast.size).toDouble() * 6.5)
		val payload = BlastSpawnPayload(
			blastId = blast.id,
			dimension = blast.dimension,
			cx = blast.center[0],
			cy = blast.center[1],
			cz = blast.center[2],
			hasGround = blast.ground != null,
			groundY = blast.ground ?: 0.0,
			power = blast.power,
			yieldTnt = blast.yieldTnt,
			size = blast.size,
			seed = blast.seed,
			isUpdate = false,
			crumbBlockIds = crumbStates.take(8).map { WorldOps.blockName(it) },
			thermobaric = blast.profile == BlastProfile.THERMOBARIC,
		)
		ModNetworking.sendToNearby(level, blast.center[0], blast.center[1], blast.center[2], spawnReach, payload)
		if (blast.trails.isNotEmpty()) {
			val trailsPayload = BlastTrailsPayload(
				blastId = blast.id,
				dimension = blast.dimension,
				trails = blast.trails.map { TrailPoint(it.x, it.y, it.z, it.vx, it.vy, it.vz) },
			)
			ModNetworking.sendToNearby(level, blast.center[0], blast.center[1], blast.center[2], 256.0, trailsPayload)
		}
	}

	fun onBlastUpdated(level: ServerLevel, blast: BlastState) {
		if (NuclearWinter.isNuclearBlast(blast)) {
			NuclearWinter.onBlast(level, blast)
		}
		val spawnReach = max(512.0, BlastMath.shockRange(blast.size).toDouble() * 6.5)
		ModNetworking.sendToNearby(level, blast.center[0], blast.center[1], blast.center[2], spawnReach, snapshot(blast))
	}

	private val audiences = HashMap<Long, EffectAudience<ServerPlayer>>()

	fun forget(id: Long) {
		audiences.remove(id)
	}

	private fun snapshot(blast: BlastState) =
		BlastSpawnPayload(
			blastId = blast.id,
			dimension = blast.dimension,
			cx = blast.center[0],
			cy = blast.center[1],
			cz = blast.center[2],
			hasGround = blast.ground != null,
			groundY = blast.ground ?: 0.0,
			power = blast.power,
			yieldTnt = blast.yieldTnt,
			size = blast.size,
			seed = blast.seed,
			isUpdate = true,
			crumbBlockIds = emptyList(),
			ageTicks = blast.ticks,
			thermobaric = blast.profile == BlastProfile.THERMOBARIC,
		)

	/**
	 * Claude M17: one [BlastSyncPayload] per player per tick with every live blast in reach, so the client's
	 * ring, fireball and shake run on server ticks and stop where the destruction really is.
	 */
	fun sendSync(level: ServerLevel, live: List<BlastState>) {
		if (live.isEmpty()) return
		val players = level.players()
		val dim = WorldOps.dimensionId(level)
		for (player in players) {
			if (!ServerPlayNetworking.canSend(player, BlastSyncPayload.TYPE) ||
				!ServerPlayNetworking.canSend(player, BlastSpawnPayload.TYPE)) continue
			var entries: MutableList<BlastSyncEntry>? = null
			for (b in live) {
				val reach = max(512.0, BlastMath.shockRange(b.size).toDouble() * 6.5)
				val view = CinematicSessions.viewPos(player)
				val dx = view.x - b.center[0]
				val dy = view.y - b.center[1]
				val dz = view.z - b.center[2]
				if (dx * dx + dy * dy + dz * dz > reach * reach) continue
				val list = entries ?: ArrayList<BlastSyncEntry>(live.size).also { entries = it }
				if (list.size < BlastSyncPayload.MAX_ENTRIES) {
					val audience = audiences.getOrPut(b.id) { EffectAudience() }
					if (audience.entering(player)) ServerPlayNetworking.send(player, snapshot(b))
					list.add(BlastSyncEntry(b.id, b.ticks, b.destructionFront.toFloat()))
				}
			}
			val list = entries ?: continue
			ServerPlayNetworking.send(player, BlastSyncPayload(dim, list))
		}
		for (b in live) audiences[b.id]?.endTick()
	}

	private fun sendPuff(
		level: ServerLevel,
		kind: PuffKind,
		x: Double,
		y: Double,
		z: Double,
		sx: Float,
		sy: Float,
		sz: Float,
		speed: Float,
		count: Int,
		blockId: String = "",
	) {
		if (level.players().isEmpty()) return
		val payload = BlastPuffPayload(
			dimension = WorldOps.dimensionId(level),
			kindOrdinal = kind.ordinal.toByte(),
			x = x,
			y = y,
			z = z,
			sx = sx,
			sy = sy,
			sz = sz,
			speed = speed,
			count = count,
			blockId = blockId,
		)
		ModNetworking.sendToNearby(level, x, y, z, 192.0, payload)
	}
}
