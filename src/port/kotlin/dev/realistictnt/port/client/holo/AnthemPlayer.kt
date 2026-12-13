package dev.realistictnt.port.client.holo

import dev.realistictnt.ModSoundEvents
import dev.realistictnt.core.BlastConfig
import net.minecraft.client.Minecraft
import net.minecraft.client.resources.sounds.AbstractSoundInstance
import net.minecraft.client.resources.sounds.SoundInstance
import net.minecraft.sounds.SoundEvent
import net.minecraft.sounds.SoundSource
import net.minecraft.util.RandomSource

object AnthemPlayer {
	private var playing: SoundInstance? = null
	private var playingSoundId: String? = null

	fun ensure(soundId: String?) {
		val client = Minecraft.getInstance()
		if (!BlastConfig.get().anthem || soundId == null) {
			stop()
			return
		}
		val inst = playing
		if (inst != null && playingSoundId == soundId && client.soundManager.isActive(inst)) {
			client.musicManager.stopPlaying()
			return
		}
		stop()
		val event: SoundEvent = ModSoundEvents.anthemEvent(soundId) ?: return
		val started = AnthemInstance(event)
		client.soundManager.play(started)
		client.musicManager.stopPlaying()
		playing = started
		playingSoundId = soundId
	}

	fun stop() {
		val inst = playing ?: return
		playing = null
		playingSoundId = null
		Minecraft.getInstance().soundManager.stop(inst)
	}

	private class AnthemInstance(event: SoundEvent) : AbstractSoundInstance(
		event,
		SoundSource.RECORDS,
		RandomSource.create(),
	) {
		init {
			looping = true
			delay = 0
			volume = 1.0f
			pitch = 1.0f
			relative = true
			attenuation = SoundInstance.Attenuation.NONE
		}
	}
}
