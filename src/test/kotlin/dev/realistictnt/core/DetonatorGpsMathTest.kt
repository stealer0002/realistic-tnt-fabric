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

	@Test
	fun dangerTiersMatchLethalCautionAndSeismicZones() {
		val links = DetonatorLinks()
		assertEquals(
			DetonatorGpsMath.DANGER_IDLE,
			DetonatorGpsMath.dangerStateValue(links, "minecraft:overworld", 0.5, 64.5, 0.5)
		)

		links.toggle("minecraft:the_nether", Int3(0, 64, 0), 1_000_000L)
		assertEquals(
			DetonatorGpsMath.DANGER_NO_SIGNAL,
			DetonatorGpsMath.dangerStateValue(links, "minecraft:overworld", 0.5, 64.5, 0.5)
		)

		// 1,000,000 TNT: size = 480.0, shockRange = 1800.0, crater*1.1 = 495.0, shockDamage >= 20 up to ~1646m
		links.toggle("minecraft:overworld", Int3(0, 64, 0), 1_000_000L)
		assertEquals(
			DetonatorGpsMath.DANGER_LETHAL,
			DetonatorGpsMath.dangerStateValue(links, "minecraft:overworld", 1000.5, 64.5, 0.5)
		)
		assertEquals(
			DetonatorGpsMath.DANGER_CAUTION,
			DetonatorGpsMath.dangerStateValue(links, "minecraft:overworld", 1700.5, 64.5, 0.5)
		)
		assertEquals(
			DetonatorGpsMath.DANGER_SAFE_SEISMIC,
			DetonatorGpsMath.dangerStateValue(links, "minecraft:overworld", 1850.5, 64.5, 0.5)
		)
		// 3D vertical distance also shifts into safe seismic zone
		assertEquals(
			DetonatorGpsMath.DANGER_SAFE_SEISMIC,
			DetonatorGpsMath.dangerStateValue(links, "minecraft:overworld", 0.5, 1950.5, 0.5)
		)

		// 1,000 TNT (size = 48.0, shockRange = 180.0): crater/lethal -> caution -> safe
		assertEquals(DetonatorGpsMath.DANGER_LETHAL, DetonatorGpsMath.dangerForTarget(80.0, 1_000L))
		assertEquals(DetonatorGpsMath.DANGER_CAUTION, DetonatorGpsMath.dangerForTarget(155.0, 1_000L))
		assertEquals(DetonatorGpsMath.DANGER_SAFE_SEISMIC, DetonatorGpsMath.dangerForTarget(185.0, 1_000L))

		// Vanilla TNT (yield = 1)
		assertEquals(DetonatorGpsMath.DANGER_LETHAL, DetonatorGpsMath.dangerForTarget(3.0, 1L))
		assertEquals(DetonatorGpsMath.DANGER_CAUTION, DetonatorGpsMath.dangerForTarget(7.0, 1L))
		assertEquals(DetonatorGpsMath.DANGER_SAFE_SEISMIC, DetonatorGpsMath.dangerForTarget(20.0, 1L))
	}

	@Test
	fun dangerPicksWorstTierAcrossMultipleLinkedTntsAndRoundTripsWorth() {
		val links = DetonatorLinks()
		links.toggle("minecraft:overworld", Int3(0, 64, 0), 10L)
		links.toggle("minecraft:overworld", Int3(1680, 64, 0), 1_000_000L)

		// At (0, 64, 0): 10 TNT is near -> LETHAL even though 1M TNT is 1680m away -> CAUTION
		assertEquals(
			DetonatorGpsMath.DANGER_LETHAL,
			DetonatorGpsMath.dangerStateValue(links, "minecraft:overworld", 0.5, 64.5, 0.5)
		)
		// At (500, 64, 0): 10 TNT is 500m away (SAFE), 1M TNT is 1180m away -> LETHAL
		assertEquals(
			DetonatorGpsMath.DANGER_LETHAL,
			DetonatorGpsMath.dangerStateValue(links, "minecraft:overworld", 500.5, 64.5, 0.5)
		)
		// Round-trip via raw maps preserves yields
		val decoded = DetonatorLinks.fromRawMap(links.byDimension(), links.worthsByDimension())
		assertEquals(10L, decoded.worthOf("minecraft:overworld", Int3(0, 64, 0)))
		assertEquals(1_000_000L, decoded.worthOf("minecraft:overworld", Int3(1680, 64, 0)))
		// Missing worths defaults cleanly to 1L
		val fallbackDecoded = DetonatorLinks.fromRawMap(links.byDimension(), null)
		assertEquals(1L, fallbackDecoded.worthOf("minecraft:overworld", Int3(1680, 64, 0)))
	}
}
