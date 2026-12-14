package dev.realistictnt

import net.minecraft.core.Registry
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.resources.ResourceLocation
import net.minecraft.sounds.SoundEvent
import dev.realistictnt.core.CountryAnthems
import dev.realistictnt.core.OrdnanceRegistry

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
		"geiger.click",
	)

	/** Audible range of the MOAB air-raid siren, in blocks. Matches attenuation_distance in sounds.json. */
	const val MOAB_SIREN_RANGE: Float = 256.0f

	private val MOAB_SIREN_ID: ResourceLocation = ResourceLocation.fromNamespaceAndPath(RealisticTnt.MOD_ID, "moab.siren")

	/**
	 * Fixed-range event: the server only sends it to players within [MOAB_SIREN_RANGE] blocks,
	 * whatever the volume. A variable-range event would need volume 16 for 256 blocks, which
	 * would amplify the file about 24 dB and clip it.
	 */
	val MOAB_SIREN: SoundEvent = SoundEvent.createFixedRangeEvent(MOAB_SIREN_ID, MOAB_SIREN_RANGE)

	/** Audible range of the MC-130 turboprop drone, in blocks. Matches attenuation_distance in sounds.json. */
	const val CARGO_DRONE_RANGE: Float = 300.0f

	private val CARGO_DRONE_ID: ResourceLocation = ResourceLocation.fromNamespaceAndPath(RealisticTnt.MOD_ID, "aircraft.drone")

	/** Looping turboprop drone; the client plays it from the MC-130 while it is in range. */
	val CARGO_DRONE: SoundEvent = SoundEvent.createFixedRangeEvent(CARGO_DRONE_ID, CARGO_DRONE_RANGE)

	/** Audible range of the Ju 87 Stuka Jericho trumpet siren, in blocks. Matches attenuation_distance in sounds.json. */
	const val STUKA_JERICHO_RANGE: Float = 256.0f

	private val STUKA_JERICHO_ID: ResourceLocation = ResourceLocation.fromNamespaceAndPath(RealisticTnt.MOD_ID, "stuka.jericho")

	/** Looping Stuka dive siren; the client plays and pitch-modulates it from the Ju 87 during dives. */
	val STUKA_JERICHO: SoundEvent = SoundEvent.createFixedRangeEvent(STUKA_JERICHO_ID, STUKA_JERICHO_RANGE)

	fun init() {
		for (name in ALL_EVENTS) {
			val id = ResourceLocation.fromNamespaceAndPath(RealisticTnt.MOD_ID, name)
			Registry.register(BuiltInRegistries.SOUND_EVENT, id, SoundEvent.createVariableRangeEvent(id))
		}
		Registry.register(BuiltInRegistries.SOUND_EVENT, MOAB_SIREN_ID, MOAB_SIREN)
		Registry.register(BuiltInRegistries.SOUND_EVENT, CARGO_DRONE_ID, CARGO_DRONE)
		Registry.register(BuiltInRegistries.SOUND_EVENT, STUKA_JERICHO_ID, STUKA_JERICHO)
		// National anthems (anthem.us, ...): one event per country in CountryAnthems, plus the era
		// recordings some bombs carry (anthem.us_1954, ...). Non-positional and streamed, so the
		// variable-range event is used; the client plays it with relative = true.
		val anthemIds = CountryAnthems.BY_COUNTRY.values + OrdnanceRegistry.ALL.mapNotNull { it.sounds.anthemSoundId }
		for (soundId in anthemIds.distinct()) {
			val id = ResourceLocation.fromNamespaceAndPath(RealisticTnt.MOD_ID, soundId.substringAfter(':'))
			val event = SoundEvent.createVariableRangeEvent(id)
			Registry.register(BuiltInRegistries.SOUND_EVENT, id, event)
			anthemEvents[soundId] = event
		}
	}

	private val anthemEvents = HashMap<String, SoundEvent>()

	/** Registered anthem event for a sound id from [CountryAnthems] (for example "realistic_tnt:anthem.us"), or null. */
	fun anthemEvent(soundId: String): SoundEvent? = anthemEvents[soundId]
}
