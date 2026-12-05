package dev.realistictnt.client

import dev.realistictnt.CargoPlaneEntity
import dev.realistictnt.ModContent
import dev.realistictnt.ModSoundEvents
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance
import net.minecraft.client.resources.sounds.SoundInstance
import net.minecraft.core.particles.ParticleOptions
import net.minecraft.sounds.SoundSource
import net.minecraft.util.RandomSource
import net.minecraft.world.phys.Vec3
import java.util.UUID
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Client-only MC-130 look and sound: contrails behind the engines and wingtips, and the
 * looping turboprop drone. Driven by the client tick, so nothing here runs on a dedicated server.
 */
object CargoPlaneEffects {
	/** Contrail puffs are laid every this many blocks along each source's path. */
	private const val PUFF_SPACING: Double = 2.5

	/** Contrails are only drawn while the player is within this distance of the plane. */
	private const val CONTRAIL_RANGE: Double = 600.0

	/** Engine exhaust (x, y, z) and wingtips, in model metres (see CargoPlaneModel). */
	private val SOURCES: Array<DoubleArray> = arrayOf(
		doubleArrayOf(-11.5, 0.3, 2.5),
		doubleArrayOf(-5.5, 0.3, 2.5),
		doubleArrayOf(5.5, 0.3, 2.5),
		doubleArrayOf(11.5, 0.3, 2.5),
		doubleArrayOf(-20.0, 2.0, -2.5),
		doubleArrayOf(20.0, 2.0, -2.5),
	)

	private val lastSources: MutableMap<UUID, Array<Vec3>> = HashMap()
	private val drones: MutableMap<UUID, CargoDrone> = HashMap()
	private val random: RandomSource = RandomSource.create()

	fun onClientTick(client: Minecraft) {
		val level = client.level ?: return
		val player = client.player ?: return
		val alive = HashSet<UUID>()
		for (entity in level.entitiesForRendering()) {
			if (entity !is CargoPlaneEntity || entity.isRemoved) continue
			alive.add(entity.uuid)
			if (!drones.containsKey(entity.uuid)) {
				val drone = CargoDrone(entity)
				drones[entity.uuid] = drone
				client.soundManager.queueTickingSound(drone)
			}
			val current = sourcePositions(entity)
			val previous = lastSources[entity.uuid]
			lastSources[entity.uuid] = current
			if (previous == null) continue
			if (player.distanceToSqr(entity) > CONTRAIL_RANGE * CONTRAIL_RANGE) continue
			for (i in current.indices) {
				emitTrail(level, previous[i], current[i])
			}
		}
		lastSources.keys.retainAll(alive)
		drones.keys.retainAll(alive)
	}

	/** World positions of the engine and wingtip sources, in the plane's current orientation. */
	private fun sourcePositions(plane: CargoPlaneEntity): Array<Vec3> {
		val yaw = Math.toRadians(plane.planeYaw().toDouble())
		val sinY = sin(yaw)
		val cosY = cos(yaw)
		return Array(SOURCES.size) { i ->
			val s = SOURCES[i]
			val lx = s[0]
			val ly = s[1]
			val lz = s[2]
			// Model to world: rotate by -yaw about Y (nose +Z maps to the entity's forward vector).
			Vec3(
				plane.x + lx * cosY - lz * sinY,
				plane.y + ly,
				plane.z + lx * sinY + lz * cosY,
			)
		}
	}

	/** Lays puffs along the path a source covered since the last client tick, so the trail is unbroken. */
	private fun emitTrail(level: ClientLevel, from: Vec3, to: Vec3) {
		val distance = sqrt(
			(to.x - from.x) * (to.x - from.x) +
				(to.y - from.y) * (to.y - from.y) +
				(to.z - from.z) * (to.z - from.z)
		)
		val steps = ceil(distance / PUFF_SPACING).toInt().coerceIn(1, 8)
		for (k in 1..steps) {
			val f = k.toDouble() / steps
			val px = from.x + (to.x - from.x) * f
			val py = from.y + (to.y - from.y) * f
			val pz = from.z + (to.z - from.z) * f
			val jitterX = (random.nextDouble() - 0.5) * 0.08
			val jitterZ = (random.nextDouble() - 0.5) * 0.08
			val option: ParticleOptions = ModContent.CONTRAIL_PARTICLE
			level.addAlwaysVisibleParticle(
				option,
				true,
				px,
				py,
				pz,
				jitterX,
				0.0,
				jitterZ,
			)
		}
	}

	/** The turboprop drone follows its plane and stops on its own once the plane is removed. */
	private class CargoDrone(private val plane: CargoPlaneEntity) : AbstractTickableSoundInstance(
		ModSoundEvents.CARGO_DRONE,
		SoundSource.AMBIENT,
		RandomSource.create(),
	) {
		init {
			looping = true
			delay = 0
			volume = 0.9f
			pitch = 1.0f
			relative = false
			attenuation = SoundInstance.Attenuation.LINEAR
			x = plane.x
			y = plane.y
			z = plane.z
		}

		override fun tick() {
			if (plane.isRemoved) {
				stop()
				return
			}
			x = plane.x
			y = plane.y
			z = plane.z
		}
	}
}
