package dev.realistictnt.core

/**
 * Per-blast calibration of the shock wave. Ordinary TNT uses [STANDARD] (every factor 1.0), so its
 * behaviour is unchanged. Ordnance with a measured real-world profile (the MOAB) sets its own factors,
 * see [OrdnanceSpec.MOAB_SHOCK]. Only the shock side is calibrated: terrain shape still comes from the
 * yield and the blast size.
 *
 * @property rangeScale multiplier on the shock range (structural push, lift, fire and shock front).
 * @property damageScale multiplier on the entity shock damage (players and mobs).
 * @property glassRangeScale multiplier on the window-breaking range, relative to the shock range.
 * @property glassSureFraction share of the glass range where every window breaks.
 */
data class ShockProfile(
	val id: String,
	val rangeScale: Double = 1.0,
	val damageScale: Double = 1.0,
	val glassRangeScale: Double = 1.0,
	val glassSureFraction: Double = BlastConstants.GLASS_SURE_FRACTION,
) {
	companion object {
		val STANDARD: ShockProfile = ShockProfile(id = "standard")

		/** Maps a stored profile id back to its profile. Unknown ids fall back to [STANDARD]. */
		fun byId(id: String): ShockProfile = when (id) {
			OrdnanceSpec.MOAB_SHOCK.id -> OrdnanceSpec.MOAB_SHOCK
			else -> STANDARD
		}
	}
}
