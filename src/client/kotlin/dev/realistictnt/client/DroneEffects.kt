package dev.realistictnt.client

import dev.realistictnt.DroneEntity
import dev.realistictnt.core.BlastConfig
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance
import net.minecraft.client.resources.sounds.SimpleSoundInstance
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.resources.Identifier
import net.minecraft.sounds.SoundEvent
import net.minecraft.sounds.SoundSource
import net.minecraft.util.RandomSource

internal object DroneEffects {
	private fun sound(name: String) = SoundEvent.createVariableRangeEvent(
		Identifier.fromNamespaceAndPath("realistic_tnt", "drone.$name"))
	private val motor = sound("motor")
	private val start = sound("start")
	private val warning = sound("warning")
	private val noise = sound("noise")
	private val rain = sound("rain")
	private val running = java.util.WeakHashMap<DroneEntity, Boolean>()

	fun tick(mc: Minecraft, level: ClientLevel, d: DroneEntity) {
		if (!d.flying) {
			running.remove(d)
			return
		}
		val cfg = BlastConfig.get()
		val audio = mc.soundManager
		if (running.put(d, true) == null) {
			audio.queueTickingSound(Rotor(d))
			if (cfg.droneAlerts > 0) audio.play(SimpleSoundInstance(start, SoundSource.AMBIENT,
				cfg.droneAlerts / 100f, 1f, level.random, d.blockPosition()))
		}
		if (d.tickCount % 4 != 0 || mc.gameRenderer.mainCamera().position().distanceToSqr(d.position()) > 576) return
		val pos = d.blockPosition()
		val wet = level.isRainingAt(pos)
		if (cfg.droneParticles && !level.isEmptyBlock(pos.below())) {
			val particle = when {
				d.wear >= 70 -> ParticleTypes.SMOKE
				wet || !level.getFluidState(pos.below()).isEmpty -> ParticleTypes.SPLASH
				else -> ParticleTypes.DUST_PLUME
			}
			level.addParticle(particle, d.x, d.y, d.z, level.random.nextDouble() - .5, .04, level.random.nextDouble() - .5)
		}
		if (d.tickCount % 20 != 0) return
		if (cfg.droneWeather && wet && cfg.droneMotors > 0) audio.play(
			SimpleSoundInstance(rain, SoundSource.WEATHER, cfg.droneMotors / 180f, 1f, level.random, pos))
		if (cfg.droneEcho && cfg.droneMotors > 0 && !level.canSeeSky(pos)) audio.playDelayed(
			SimpleSoundInstance(motor, SoundSource.AMBIENT, cfg.droneMotors / 450f, .94f, level.random, pos), 3)
	}

	fun radio(battery: Int, signal: Float, ticks: Int) {
		if (ticks % 20 != 0) return
		val cfg = BlastConfig.get()
		val audio = Minecraft.getInstance().soundManager
		if (signal < .95f && cfg.droneStatic > 0) audio.play(
			SimpleSoundInstance.forUI(noise, 1f, (1 - signal) * cfg.droneStatic / 100f))
		if (battery <= 15 && ticks % 80 == 0 && cfg.droneAlerts > 0) audio.play(
			SimpleSoundInstance.forUI(warning, 1f, cfg.droneAlerts / 100f))
	}

	private class Rotor(private val d: DroneEntity) :
		AbstractTickableSoundInstance(motor, SoundSource.AMBIENT, RandomSource.create()) {
		init {
			looping = true
			tick()
		}
		override fun tick() {
			if (d.isRemoved || !d.flying || d.level() !== Minecraft.getInstance().level) return stop()
			x = d.x
			y = d.y
			z = d.z
			val thrust = kotlin.math.sqrt(d.distanceToSqr(d.xo, d.yo, d.zo)).toFloat().coerceAtMost(.8f)
			pitch = .76f + d.kind.ordinal * .033f + thrust * .55f
			volume = BlastConfig.get().droneMotors / 100f * (.55f + thrust * .45f)
		}
	}
}
