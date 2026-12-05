package dev.realistictnt.client

import dev.realistictnt.CargoPlaneEntity
import dev.realistictnt.ModSoundEvents
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance
import net.minecraft.client.resources.sounds.SoundInstance
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.util.RandomSource
import java.util.UUID
import kotlin.math.cos
import kotlin.math.sin

/**
 * Client-only MC-130 look and sound: samples the engine exhausts for the continuous contrail
 * ribbons (see [ContrailRibbonRenderer]) and runs the looping turboprop drone. Driven by the
 * client tick, so nothing here runs on a dedicated server.
 */
object CargoPlaneEffects {
	/** Contrails are only recorded while the player is within this distance of the plane. */
	private const val CONTRAIL_RANGE: Double = 900.0

	/** Exhaust position behind the nacelles, in plane metres (z is along the fuselage). */
	private const val EXHAUST_Z: Double = -0.6

	private val drones: MutableMap<UUID, CargoDrone> = HashMap()
	private var lastLevel: ClientLevel? = null

	init {
		LevelRenderEvents.COLLECT_SUBMITS.register { ctx -> ContrailRibbonRenderer.onCollectSubmits(ctx) }
	}

	fun onClientTick(client: Minecraft) {
		val level = client.level
		if (level !== lastLevel) {
			lastLevel = level
			ContrailRibbonRenderer.clear()
			drones.clear()
		}
		if (level == null) return
		val player = client.player ?: return
		ContrailRibbonRenderer.tick()
		val alive = HashSet<UUID>()
		for (entity in level.entitiesForRendering()) {
			if (entity !is CargoPlaneEntity || entity.isRemoved) continue
			alive.add(entity.uuid)
			if (!drones.containsKey(entity.uuid)) {
				val drone = CargoDrone(entity)
				drones[entity.uuid] = drone
				client.soundManager.queueTickingSound(drone)
			}
			if (player.distanceToSqr(entity) > CONTRAIL_RANGE * CONTRAIL_RANGE) continue
			val yaw = Math.toRadians(entity.planeYaw().toDouble())
			val sinY = sin(yaw)
			val cosY = cos(yaw)
			// Model to world: lateral axis (cos, sin), forward axis (-sin, cos).
			val centre = doubleArrayOf(entity.x - EXHAUST_Z * sinY, entity.y + CargoPlaneModel.ENGINE_Y, entity.z + EXHAUST_Z * cosY)
			val points = Array(CargoPlaneModel.ENGINE_X.size) { centre }
			ContrailRibbonRenderer.record(entity.uuid, points, cosY, sinY)
		}
		drones.keys.retainAll(alive)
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
