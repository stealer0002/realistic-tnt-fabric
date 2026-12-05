package dev.realistictnt.core

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

class PowerMemoryTest {
	private val dive = OrdnanceRegistry.ALL.first { it.deliveryType == DeliveryType.DIVE }
	private val moab = OrdnanceRegistry.MOAB

	@Test
	fun clampsOnlyForTheCurrentBombAndRestoresTheWideValue() {
		val memory = PowerMemory()
		val wide = moab.maxPowerMult
		memory.remember(moab.id, wide)
		val clamped = memory.restore(dive, wide)
		assertEquals(wide.coerceIn(dive.minPowerMult, dive.maxPowerMult), clamped)
		memory.remember(dive.id, clamped)
		assertEquals(wide, memory.restore(moab, clamped))
	}

	@Test
	fun unknownBombUsesCurrentValueClamped() {
		assertEquals(moab.maxPowerMult, PowerMemory().restore(moab, 1000.0f))
		assertEquals(1.0f.coerceIn(moab.minPowerMult, moab.maxPowerMult), PowerMemory().restore(moab, Float.NaN))
	}
}
