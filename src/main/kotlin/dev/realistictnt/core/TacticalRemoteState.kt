package dev.realistictnt.core

/**
 * Serialized tactical strike configuration stored on [dev.realistictnt.TacticalRemoteItem].
 */
data class TacticalRemoteState @JvmOverloads constructor(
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
	/** Aircraft in a dive-bomber strike: one of [StrikeFormation.SIZES]. */
	val formation: Int = StrikeFormation.DEFAULT_SIZE,
	/** Watch the strike from a detached cinematic camera (the body stays where it is). */
	val cinematic: Boolean = true,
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
			formation = StrikeFormation.sanitize(formation),
		)
	}

	fun selectedEntry(): OrdnanceEntry = OrdnanceRegistry.resolveOrDefault(selectedId)

	fun effectiveYield(): Float {
		val clean = sanitized()
		return OrdnanceSpec.effectiveYield(clean.selectedEntry(), clean.powerMult)
	}
}

/**
 * Remembers the power multiplier chosen for each bomb while the remote is being configured, so a
 * bomb with a narrower range (clamping x4 down to x2.7) does not lose the wider value on the way back.
 * Only the value used for the current bomb is clamped.
 */
class PowerMemory {
	private val values = HashMap<String, Float>()

	/** Records [power] as the wanted multiplier for [id]. */
	fun remember(id: String, power: Float) {
		if (power.isFinite()) values[id] = power
	}

	/** The multiplier to use for [next]: its remembered value, else [current], clamped to its range. */
	fun restore(next: OrdnanceEntry, current: Float): Float {
		val wanted = values[next.id] ?: current
		val base = if (wanted.isFinite()) wanted else 1.0f
		return base.coerceIn(next.minPowerMult, next.maxPowerMult)
	}
}
