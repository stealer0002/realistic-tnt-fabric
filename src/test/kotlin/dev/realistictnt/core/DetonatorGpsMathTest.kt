package dev.realistictnt.core

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DetonatorGpsMathTest {
	@Test
	fun idleAndOtherDimensionStates() {
		val links = DetonatorLinks()
		assertEquals(
			DetonatorGpsMath.STATE_IDLE,
			DetonatorGpsMath.gpsStateValue(links, "minecraft:overworld", 0.5, 0.5, 0f)
		)

		links.toggle("minecraft:the_nether", Int3(100, 64, 100))
		assertEquals(
			DetonatorGpsMath.STATE_NO_SIGNAL,
			DetonatorGpsMath.gpsStateValue(links, "minecraft:overworld", 0.5, 0.5, 0f)
		)
	}

	@Test
	fun onTargetReturnsHereState() {
		val links = DetonatorLinks()
		links.toggle("minecraft:overworld", Int3(10, 64, 20))
		assertEquals(
			DetonatorGpsMath.STATE_HERE,
			DetonatorGpsMath.gpsStateValue(links, "minecraft:overworld", 10.5, 20.5, 0f)
		)
		assertEquals(
			DetonatorGpsMath.STATE_HERE,
			DetonatorGpsMath.gpsStateValue(links, "minecraft:overworld", 12.0, 21.0, 45f)
		)
	}

	@Test
	fun cardinalAndDiagonalDirectionsMatchPlayerYaw() {
		val links = DetonatorLinks()
		// South (+Z): yaw = 0° (0°=South, 90°=West, 180°=North, 270°=East)
		links.toggle("minecraft:overworld", Int3(0, 64, 50))
		assertEquals(DetonatorGpsMath.STATE_DIR_BASE + 0f, DetonatorGpsMath.gpsStateValue(links, "minecraft:overworld", 0.5, 0.5, 0f))
		assertEquals(DetonatorGpsMath.STATE_DIR_BASE + 12f, DetonatorGpsMath.gpsStateValue(links, "minecraft:overworld", 0.5, 0.5, 90f))
		assertEquals(DetonatorGpsMath.STATE_DIR_BASE + 8f, DetonatorGpsMath.gpsStateValue(links, "minecraft:overworld", 0.5, 0.5, 180f))
		assertEquals(DetonatorGpsMath.STATE_DIR_BASE + 4f, DetonatorGpsMath.gpsStateValue(links, "minecraft:overworld", 0.5, 0.5, 270f))

		// Equivalent negative and wrapped yaw angles (-90° == 270° East, 450° == 90° West)
		assertEquals(DetonatorGpsMath.STATE_DIR_BASE + 4f, DetonatorGpsMath.gpsStateValue(links, "minecraft:overworld", 0.5, 0.5, -90f))
		assertEquals(DetonatorGpsMath.STATE_DIR_BASE + 12f, DetonatorGpsMath.gpsStateValue(links, "minecraft:overworld", 0.5, 0.5, 450f))

		// Diagonals around target at +Z when turning yaw by 45°, 135°, 225°, 315°
		assertEquals(DetonatorGpsMath.STATE_DIR_BASE + 14f, DetonatorGpsMath.gpsStateValue(links, "minecraft:overworld", 0.5, 0.5, 45f))
		assertEquals(DetonatorGpsMath.STATE_DIR_BASE + 10f, DetonatorGpsMath.gpsStateValue(links, "minecraft:overworld", 0.5, 0.5, 135f))
		assertEquals(DetonatorGpsMath.STATE_DIR_BASE + 6f, DetonatorGpsMath.gpsStateValue(links, "minecraft:overworld", 0.5, 0.5, 225f))
		assertEquals(DetonatorGpsMath.STATE_DIR_BASE + 2f, DetonatorGpsMath.gpsStateValue(links, "minecraft:overworld", 0.5, 0.5, 315f))

		// Facing North (yaw=180°), target at East (+X, dx > 0, dz = 0) -> to the player's RIGHT (sector 4)
		val eastLinks = DetonatorLinks()
		eastLinks.toggle("minecraft:overworld", Int3(50, 64, 0))
		assertEquals(DetonatorGpsMath.STATE_DIR_BASE + 4f, DetonatorGpsMath.gpsStateValue(eastLinks, "minecraft:overworld", 0.5, 0.5, 180f))
	}

	@Test
	fun sectorWrapAroundAndNearestSelection() {
		assertEquals(0, DetonatorGpsMath.directionSector(0.0))
		assertEquals(0, DetonatorGpsMath.directionSector(0.9999))
		assertEquals(0, DetonatorGpsMath.directionSector(0.97))
		assertEquals(15, DetonatorGpsMath.directionSector(0.96))

		val links = DetonatorLinks()
		val farTarget = Int3(500, 64, 0)
		val nearTarget = Int3(0, 64, 20)
		links.toggle("minecraft:overworld", farTarget)
		links.toggle("minecraft:overworld", nearTarget)
		links.toggle("minecraft:the_nether", Int3(0, 64, 1))

		assertEquals(nearTarget, DetonatorGpsMath.nearestInDimension(links, "minecraft:overworld", 0.5, 0.5))
		assertNull(DetonatorGpsMath.nearestInDimension(links, "minecraft:the_end", 0.5, 0.5))
		// Facing South (yaw=0°), nearest target is straight ahead (+Z) -> sector 0
		assertEquals(DetonatorGpsMath.STATE_DIR_BASE + 0f, DetonatorGpsMath.gpsStateValue(links, "minecraft:overworld", 0.5, 0.5, 0f))
	}
}
