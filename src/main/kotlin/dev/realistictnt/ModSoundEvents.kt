package dev.realistictnt

import net.minecraft.core.Registry
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.resources.Identifier
import net.minecraft.sounds.SoundEvent

object ModSoundEvents {
	private val ALL_EVENTS = listOf(
		"blast.flash_small",
		"blast.flash",
		"blast.flash_huge",
		"blast.ground",
		"blast.crack",
		"blast.boom_small",
		"blast.boom_medium",
		"blast.boom_large",
		"blast.boom_huge",
		"blast.boom_far",
		"blast.rumble",
		"blast.rumble_huge",
		"blast.wind",
		"blast.debris",
		"blast.ringing",
	)

	fun init() {
		for (name in ALL_EVENTS) {
			val id = Identifier.fromNamespaceAndPath(RealisticTnt.MOD_ID, name)
			Registry.register(BuiltInRegistries.SOUND_EVENT, id, SoundEvent.createVariableRangeEvent(id))
		}
	}
}
