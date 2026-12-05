package dev.realistictnt.core

/**
 * National anthem played while the Tactical Remote is open, keyed by the ISO country code of the
 * selected ordnance. To add a country: add its anthem sound to sounds.json and this map, and register
 * the sound event in ModSoundEvents (it reads this map, so no other Kotlin change is needed).
 */
object CountryAnthems {
	/** Country code -> sound event id of its anthem. */
	val BY_COUNTRY: Map<String, String> = mapOf(
		"US" to "realistic_tnt:anthem.us",
		"SU" to "realistic_tnt:anthem.su",
		"DE" to "realistic_tnt:anthem.de",
		"BR" to "realistic_tnt:anthem.br",
	)

	/** Sound event id of the anthem for [countryCode], or null if no anthem is registered for it. */
	fun soundIdFor(countryCode: String): String? = BY_COUNTRY[countryCode]
}
