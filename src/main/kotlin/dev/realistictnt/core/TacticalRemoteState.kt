package dev.realistictnt.core

/**
 * Serialized tactical strike configuration stored on [dev.realistictnt.TacticalRemoteItem].
 */
data class TacticalRemoteState(
	val selectedId: String = OrdnanceRegistry.MOAB.id,
	val airburst: Boolean = true,
	val parachute: Boolean = true,
	val siren: Boolean = true,
	val powerMult: Float = 1.0f,
	val burstHeight: Int = 10,
	val dropSpeed: Float = 1.0f,
) {
	fun sanitized(): TacticalRemoteState {
		val entry = OrdnanceRegistry.resolveOrDefault(selectedId)
		val safePower = if (powerMult.isFinite()) {
			powerMult.coerceIn(OrdnanceSpec.MIN_POWER_MULT, OrdnanceSpec.MAX_POWER_MULT)
		} else {
			1.0f
		}
		val safeDrop = if (dropSpeed.isFinite()) {
			dropSpeed.coerceIn(OrdnanceSpec.MIN_DROP_SPEED, OrdnanceSpec.MAX_DROP_SPEED)
		} else {
			1.0f
		}
		return copy(
			selectedId = entry.id,
			powerMult = safePower,
			burstHeight = burstHeight.coerceIn(0, 24),
			dropSpeed = safeDrop,
		)
	}

	fun selectedEntry(): OrdnanceEntry = OrdnanceRegistry.resolveOrDefault(selectedId)

	fun effectiveYield(): Float {
		val clean = sanitized()
		return OrdnanceSpec.effectiveYield(clean.selectedEntry().baseYield, clean.powerMult)
	}
}
