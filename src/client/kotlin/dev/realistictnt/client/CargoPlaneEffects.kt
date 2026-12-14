package dev.realistictnt.client

import dev.realistictnt.B36BomberEntity
import dev.realistictnt.CargoPlaneEntity
import dev.realistictnt.ModSoundEvents
import dev.realistictnt.StukaEntity
import dev.realistictnt.Tu16BomberEntity
import dev.realistictnt.core.DiveBombDelivery
import dev.realistictnt.core.OrdnanceRegistry
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance
import net.minecraft.client.resources.sounds.SoundInstance
import net.minecraft.sounds.SoundSource
import net.minecraft.util.RandomSource
import net.minecraft.world.entity.Entity
import java.util.UUID
import kotlin.math.cos
import kotlin.math.sin

/**
 * Client-only aircraft look and sound: samples engine exhausts for continuous contrail ribbons
 * (see [ContrailRibbonRenderer]) and runs looping engine drones for [CargoPlaneEntity],
 * [Tu16BomberEntity], and [StukaEntity], plus the dive-modulated Jericho trumpet siren on [StukaEntity].
 */
object CargoPlaneEffects {
	/** Contrails are only recorded while the player is within this distance of the aircraft. */
	private const val CONTRAIL_RANGE: Double = 900.0
	private const val JERICHO_RANGE: Double = 200.0

	/** Exhaust position behind the MC-130 nacelles, in plane metres (z is along the fuselage). */
	private const val CARGO_EXHAUST_Z: Double = -0.6
	private const val STUKA_WAKE_Z: Double = -5.0
	private val STUKA_ENGINE_X: FloatArray = floatArrayOf(0.0f)

	private val drones: MutableMap<UUID, AircraftDrone> = HashMap()
	private val jerichos: MutableMap<UUID, JerichoSirenSound> = HashMap()
	private var lastLevel: ClientLevel? = null

	init {
		WorldRenderEvents.AFTER_TRANSLUCENT.register { ctx -> ContrailRibbonRenderer.onWorldRender(ctx) }
	}

	fun onClientTick(client: Minecraft) {
		val level = client.level
		if (level !== lastLevel) {
			lastLevel = level
			ContrailRibbonRenderer.clear()
			drones.values.forEach { it.endLoop() }
			jerichos.values.forEach { it.endLoop() }
			drones.clear()
			jerichos.clear()
		}
		if (level == null) return
		val player = client.player ?: return
		ContrailRibbonRenderer.tick()
		val aliveDrones = HashSet<UUID>()
		val aliveJerichos = HashSet<UUID>()
		val listener = if (CinematicClient.isActive()) client.gameRenderer.mainCamera.position else player.position()

		for (entity in level.entitiesForRendering()) {
			if (entity.isRemoved) continue
			when (entity) {
				is CargoPlaneEntity -> {
					aliveDrones.add(entity.uuid)
					val pitch = OrdnanceRegistry.resolveOrDefault(entity.ordnanceId()).sounds.enginePitch
					ensureDrone(client, entity, pitch)
					if (player.distanceToSqr(entity) <= CONTRAIL_RANGE * CONTRAIL_RANGE) {
						recordLevelContrail(
							entity = entity,
							yawDeg = entity.planeYaw(),
							exhaustZ = CARGO_EXHAUST_Z,
							engineY = CargoPlaneModel.ENGINE_Y.toDouble(),
							engineX = CargoPlaneModel.ENGINE_X,
						)
					}
				}
				is B36BomberEntity -> {
					aliveDrones.add(entity.uuid)
					ensureDrone(client, entity, entity.entry.sounds.enginePitch)
					if (player.distanceToSqr(entity) <= CONTRAIL_RANGE * CONTRAIL_RANGE) {
						recordLevelContrail(
							entity = entity,
							yawDeg = entity.planeYaw(),
							exhaustZ = B36Model.EXHAUST_Z.toDouble(),
							engineY = B36Model.ENGINE_Y.toDouble(),
							engineX = B36Model.ENGINE_X,
							pairCentre = B36Model.ENGINE_X,
							widthScale = 0.85,
						)
					}
				}
				is Tu16BomberEntity -> {
					aliveDrones.add(entity.uuid)
					ensureDrone(client, entity, OrdnanceRegistry.RDS37.sounds.enginePitch)
					if (player.distanceToSqr(entity) <= CONTRAIL_RANGE * CONTRAIL_RANGE) {
						recordLevelContrail(
							entity = entity,
							yawDeg = entity.planeYaw(),
							exhaustZ = Tu16Model.EXHAUST_Z.toDouble(),
							engineY = Tu16Model.ENGINE_Y.toDouble(),
							engineX = Tu16Model.ENGINE_X,
							pairCentre = Tu16Model.ENGINE_X,
							widthScale = 0.85,
						)
					}
				}
				is StukaEntity -> {
					aliveDrones.add(entity.uuid)
					ensureDrone(client, entity, OrdnanceRegistry.SC500.sounds.enginePitch)
					val phase = entity.phase()
					// Only nearby planes play the siren: a big formation would otherwise start dozens of loops.
					val sirenActive = entity.sirenEnabled() && entity.distanceToSqr(listener) <= JERICHO_RANGE * JERICHO_RANGE && (
						phase == StukaEntity.Phase.ROLL_IN ||
							phase == StukaEntity.Phase.DIVE ||
							phase == StukaEntity.Phase.PULL_OUT
						)
					if (sirenActive) {
						aliveJerichos.add(entity.uuid)
						if (!jerichos.containsKey(entity.uuid)) {
							val siren = JerichoSirenSound(entity)
							jerichos[entity.uuid] = siren
							client.soundManager.queueTickingSound(siren)
						}
					}
					if (player.distanceToSqr(entity) <= CONTRAIL_RANGE * CONTRAIL_RANGE) {
						val yaw = Math.toRadians(entity.planeYaw().toDouble())
						val pitchRad = Math.toRadians(entity.pitchDeg().toDouble())
						val sinY = sin(yaw)
						val cosY = cos(yaw)
						val cosP = cos(pitchRad)
						val sinP = sin(pitchRad)
						// Forward vector is (-sinY * cosP, -sinP, cosY * cosP) where pitchDeg > 0 is nose-down.
						val centre = doubleArrayOf(
							entity.x - STUKA_WAKE_Z * sinY * cosP,
							entity.y + StukaModel.ENGINE_Y - STUKA_WAKE_Z * sinP,
							entity.z + STUKA_WAKE_Z * cosY * cosP,
						)
						ContrailRibbonRenderer.record(
							entity.uuid,
							arrayOf(centre),
							cosY,
							sinY,
							STUKA_ENGINE_X,
							STUKA_ENGINE_X,
							widthScale = 0.35,
						)
					}
				}
			}
		}
		drones.keys.retainAll(aliveDrones)
		jerichos.entries.removeIf { (id, sound) ->
			if (id in aliveJerichos) false else {
				sound.endLoop()
				true
			}
		}
	}

	private fun ensureDrone(client: Minecraft, entity: Entity, enginePitch: Float) {
		if (!drones.containsKey(entity.uuid)) {
			val drone = AircraftDrone(entity, enginePitch)
			drones[entity.uuid] = drone
			client.soundManager.queueTickingSound(drone)
		}
	}

	private fun recordLevelContrail(
		entity: Entity,
		yawDeg: Float,
		exhaustZ: Double,
		engineY: Double,
		engineX: FloatArray,
		pairCentre: FloatArray? = null,
		widthScale: Double = 1.0,
	) {
		val yaw = Math.toRadians(yawDeg.toDouble())
		val sinY = sin(yaw)
		val cosY = cos(yaw)
		// Model to world: lateral axis (cos, sin), forward axis (-sin, cos).
		val centre = doubleArrayOf(
			entity.x - exhaustZ * sinY,
			entity.y + engineY,
			entity.z + exhaustZ * cosY,
		)
		val points = Array(engineX.size) { centre }
		if (pairCentre != null) {
			ContrailRibbonRenderer.record(entity.uuid, points, cosY, sinY, engineX, pairCentre, widthScale)
		} else {
			ContrailRibbonRenderer.record(entity.uuid, points, cosY, sinY)
		}
	}

	/** Looping engine drone following its aircraft until the aircraft is removed. */
	private class AircraftDrone(
		private val aircraft: Entity,
		enginePitch: Float,
	) : AbstractTickableSoundInstance(
		ModSoundEvents.CARGO_DRONE,
		SoundSource.AMBIENT,
		RandomSource.create(),
	) {
		init {
			looping = true
			delay = 0
			volume = 0.9f
			pitch = enginePitch.coerceIn(0.5f, 2.0f)
			relative = false
			attenuation = SoundInstance.Attenuation.LINEAR
			x = aircraft.x
			y = aircraft.y
			z = aircraft.z
		}

		override fun tick() {
			if (aircraft.isRemoved) {
				stop()
				return
			}
			x = aircraft.x
			y = aircraft.y
			z = aircraft.z
		}

		fun endLoop() = stop()
	}

	/**
	 * Looping Stuka Jericho trumpet siren during [StukaEntity.Phase.ROLL_IN], [StukaEntity.Phase.DIVE],
	 * and [StukaEntity.Phase.PULL_OUT], modulated smoothly by [DiveBombDelivery.jerichoPitch] and
	 * [DiveBombDelivery.jerichoVolume].
	 */
	private class JerichoSirenSound(private val stuka: StukaEntity) : AbstractTickableSoundInstance(
		ModSoundEvents.STUKA_JERICHO,
		SoundSource.HOSTILE,
		RandomSource.create(),
	) {
		init {
			looping = true
			delay = 0
			relative = false
			attenuation = SoundInstance.Attenuation.LINEAR
			updateFromStuka()
		}

		override fun tick() {
			val phase = stuka.phase()
			if (stuka.isRemoved ||
				!stuka.sirenEnabled() ||
				phase == StukaEntity.Phase.APPROACH ||
				phase == StukaEntity.Phase.DEPARTING
			) {
				stop()
				return
			}
			updateFromStuka()
		}

		fun endLoop() = stop()

		private fun updateFromStuka() {
			x = stuka.x
			y = stuka.y
			z = stuka.z
			val phase = stuka.phase()
			val spd = stuka.speed().toDouble()
			val inDive = phase == StukaEntity.Phase.ROLL_IN || phase == StukaEntity.Phase.DIVE
			pitch = DiveBombDelivery.jerichoPitch(spd)
			volume = DiveBombDelivery.jerichoVolume(spd, inDive)
		}
	}
}
