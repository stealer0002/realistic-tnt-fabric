package dev.realistictnt.core

/**
 * Serialized tactical strike configuration stored on [dev.realistictnt.TacticalRemoteItem].
 */
data class TacticalRemoteState(
	val selectedId: String = OrdnanceRegistry.MOAB.id,
	// airburst and burstHeight are kept for save/codec compatibility and client code.
	val airburst: Boolean = true,
	val parachute: Boolean = true,
	val siren: Boolean = true,
	val powerMult: Float = 1.0f,
	val burstHeight: Int = 10,
	val dropSpeed: Float = 1.0f,
	val dropAltitude: Int = OrdnanceSpec.DEFAULT_DROP_ALTITUDE,
	val strikeRange: Int = OrdnanceSpec.DEFAULT_STRIKE_RANGE,
	val cooldownTicks: Int = OrdnanceSpec.DEFAULT_COOLDOWN_TICKS,
) {
	fun sanitized(): TacticalRemoteState {
		val entry = OrdnanceRegistry.resolveOrDefault(selectedId)
		val safePower = if (powerMult.isFinite()) {
			powerMult.coerceIn(entry.minPowerMult, entry.maxPowerMult)
		} else {
			1.0f.coerceIn(entry.minPowerMult, entry.maxPowerMult)
		}
		val safeDrop = if (dropSpeed.isFinite()) {
			dropSpeed.coerceIn(OrdnanceSpec.MIN_DROP_SPEED, OrdnanceSpec.MAX_DROP_SPEED)
		} else {
			1.0f
		}
		return copy(
			selectedId = entry.id,
			parachute = if (entry.supportsParachute) parachute else false,
			powerMult = safePower,
			burstHeight = burstHeight.coerceIn(0, 24),
			dropSpeed = safeDrop,
			dropAltitude = dropAltitude.coerceIn(OrdnanceSpec.MIN_DROP_ALTITUDE, OrdnanceSpec.MAX_DROP_ALTITUDE),
			strikeRange = strikeRange.coerceIn(OrdnanceSpec.MIN_STRIKE_RANGE, OrdnanceSpec.MAX_STRIKE_RANGE),
			cooldownTicks = cooldownTicks.coerceIn(OrdnanceSpec.MIN_COOLDOWN_TICKS, OrdnanceSpec.MAX_COOLDOWN_TICKS),
		)
	}

	fun selectedEntry(): OrdnanceEntry = OrdnanceRegistry.resolveOrDefault(selectedId)

	fun effectiveYield(): Float {
		val clean = sanitized()
		return OrdnanceSpec.effectiveYield(clean.selectedEntry(), clean.powerMult)
	}
}
