package dev.realistictnt.client.holo

import dev.realistictnt.ModSoundEvents
import dev.realistictnt.core.BlastConfig
import dev.realistictnt.core.CountryAnthems
import net.minecraft.client.Minecraft
import net.minecraft.client.resources.sounds.AbstractSoundInstance
import net.minecraft.client.resources.sounds.SoundInstance
import net.minecraft.sounds.SoundEvent
import net.minecraft.sounds.SoundSource
import net.minecraft.util.RandomSource

/**
 * Plays the national anthem of the selected ordnance while the Tactical Remote panel is open.
 *
 * The anthem is a looping, non-positional sound in the records category. Vanilla background music
 * is stopped while it plays. There is at most one anthem instance: [ensure] is idempotent, and
 * [stop] runs from [HoloPanelController.close], which every close path goes through (the [X] button,
 * the K key, LAUNCH, a replaced panel, death, leaving the level, and disconnect).
 */
object AnthemPlayer {
	private var playing: SoundInstance? = null
	private var playingSoundId: String? = null

	/** The anthem instance currently playing, or null. Read by the QA harness. */
	val current: SoundInstance?
		get() = playing

	/**
	 * Makes the anthem for [countryCode] the one playing. Does nothing if that anthem already plays.
	 * Stops any other anthem first. Plays nothing when the ANTHEM config is off or the country has none.
	 */
	fun ensure(countryCode: String?) {
		val client = Minecraft.getInstance()
		val soundId = countryCode?.let { CountryAnthems.soundIdFor(it) }
		if (!BlastConfig.get().anthem || soundId == null) {
			stop()
			return
		}
		val inst = playing
		if (inst != null && playingSoundId == soundId && client.soundManager.isActive(inst)) {
			// Vanilla music may restart on its own timer, so keep it stopped while the anthem plays.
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

	/** Stops the anthem if one is playing. Safe to call when none is. */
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
