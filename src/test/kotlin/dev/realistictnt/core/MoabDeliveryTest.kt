package dev.realistictnt.core

import org.junit.jupiter.api.Test
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MoabDeliveryTest {
	private data class Landing(val missX: Double, val missZ: Double, val maxLateral: Double, val ticks: Int)

	/**
	 * Mirrors the per-tick order of MoabEntity: extraction (move, then drag), separation, then the
	 * guided freefall (accelerate, steer, move) until the fuze height is reached.
	 */
	private fun fly(
		altitude: Double,
		drogue: Boolean,
		releaseX: Double,
		releaseZ: Double,
		aimX: Double,
		aimZ: Double,
		heading: Double,
		startLateral: Double = 0.0,
		dropSpeed: Float = 1.0f,
	): Landing {
		val terminal = MoabDelivery.terminalSpeed(drogue, dropSpeed)
		var x = releaseX
		var z = releaseZ + startLateral
		var y = altitude
		val ground = 0.0
		var vx = PLANE_SPEED * heading
		var vz = 0.0
		// Extraction: the same move-then-drag order as MoabEntity.
		repeat(MoabDelivery.EXTRACTION_TICKS) {
			x += vx
			z += vz
			vx *= MoabDelivery.EXTRACTION_DRAG
			vz *= MoabDelivery.EXTRACTION_DRAG
			y -= MoabDelivery.EXTRACTION_SINK
		}
		// Freefall from separation.
		var vDown = MoabDelivery.EXTRACTION_SINK
		var maxLateral = 0.0
		var ticks = 0
		while (y - ground > MOAB_BURST_HEIGHT) {
			vDown = minOf(vDown + MoabDelivery.GRAVITY, terminal)
			val tGo = MoabDelivery.ticksToGround(y - ground - MOAB_BURST_HEIGHT, vDown, terminal)
			val (ax, az) = MoabDelivery.guidanceAccel(x, z, vx, vz, aimX, aimZ, tGo)
			maxLateral = maxOf(maxLateral, hypot(ax, az))
			vx += ax
			vz += az
			x += vx
			z += vz
			y -= vDown
			ticks++
			assertTrue(ticks < 2000, "freefall did not reach the fuze height")
		}
		return Landing(x - aimX, z - aimZ, maxLateral, ticks)
	}

	@Test
	fun extractionDriftMatchesTheTickByTickSum() {
		var v = PLANE_SPEED
		var sum = 0.0
		repeat(MoabDelivery.EXTRACTION_TICKS) {
			sum += v
			v *= MoabDelivery.EXTRACTION_DRAG
		}
		assertEquals(sum, MoabDelivery.extractionDrift(PLANE_SPEED), 1e-9)
		// Bomb leaves the ramp about 46 blocks ahead of the release point, and slows to about 0.36 b/t.
		assertTrue(abs(MoabDelivery.extractionDrift(PLANE_SPEED) - 46.4) < 0.1)
		assertTrue(abs(PLANE_SPEED * Math.pow(MoabDelivery.EXTRACTION_DRAG, MoabDelivery.EXTRACTION_TICKS.toDouble()) - 0.36) < 0.01)
	}

	@Test
	fun terminalSpeedFollowsTheDrogueOption() {
		assertEquals(5.0, MoabDelivery.terminalSpeed(false, 1.0f))
		assertEquals(2.0, MoabDelivery.terminalSpeed(true, 1.0f))
		assertEquals(10.0, MoabDelivery.terminalSpeed(false, 2.0f))
		assertEquals(5.0, MoabDelivery.terminalSpeed(false, Float.NaN))
	}

	@Test
	fun pitchEasesFromHorizontalToNoseDown() {
		assertEquals(0.0, MoabDelivery.pitchFraction(0))
		assertEquals(1.0, MoabDelivery.pitchFraction(MoabDelivery.PITCH_TICKS))
		assertEquals(1.0, MoabDelivery.pitchFraction(500))
		assertTrue(MoabDelivery.pitchFraction(10) in 0.1..0.9)
	}

	@Test
	fun groundTimeMatchesAFreefallFromAHundredBlocks() {
		// Accelerating for 62.5 ticks reaches 5 b/t, so the time from 100 blocks is close to 46 ticks.
		val t = MoabDelivery.ticksToGround(100.0, 0.0, 5.0)
		assertTrue(t in 40.0..50.0, "t=$t")
		assertEquals(0.0, MoabDelivery.ticksToGround(0.0, 0.0, 5.0))
	}

	@Test
	fun guidedBombLandsOnTheAimPointFromEveryDropAltitude() {
		for (altitude in listOf(32.0, 96.0, 160.0)) {
			for (drogue in listOf(false, true)) {
				for (dropSpeed in listOf(0.5f, 1.0f, 2.0f)) {
					// Release point is the aim point minus the extraction drift, plane heading +X.
					val drift = MoabDelivery.extractionDrift(PLANE_SPEED)
					val landing = fly(altitude, drogue, releaseX = -drift, releaseZ = 0.0, aimX = 0.0, aimZ = 0.0, heading = 1.0, dropSpeed = dropSpeed)
					val miss = hypot(landing.missX, landing.missZ)
					assertTrue(miss <= 2.0, "alt=$altitude drogue=$drogue dropSpeed=$dropSpeed miss=$miss")
					assertTrue(landing.maxLateral <= MoabDelivery.MAX_LATERAL_ACCEL + 1e-9, "lateral=${landing.maxLateral}")
				}
			}
		}
	}

	@Test
	fun guidanceRecoversFromAnAlongTrackReleaseError() {
		// The plane releases on the first tick past the release point, so the bomb can start a few blocks long.
		val drift = MoabDelivery.extractionDrift(PLANE_SPEED)
		for (along in listOf(-5.0, -2.5, 2.5, 5.0)) {
			for (dropSpeed in listOf(0.5f, 1.0f)) {
				val landing = fly(96.0, true, releaseX = -drift + along, releaseZ = 0.0, aimX = 0.0, aimZ = 0.0, heading = 1.0, dropSpeed = dropSpeed)
				val miss = hypot(landing.missX, landing.missZ)
				assertTrue(miss <= 2.0, "along=$along dropSpeed=$dropSpeed miss=$miss")
			}
		}
	}

	@Test
	fun guidanceRecoversFromAFourBlockReleaseError() {
		val drift = MoabDelivery.extractionDrift(PLANE_SPEED)
		val landing = fly(96.0, false, releaseX = -drift, releaseZ = 0.0, aimX = 0.0, aimZ = 0.0, heading = 1.0, startLateral = 4.0)
		val miss = hypot(landing.missX, landing.missZ)
		assertTrue(miss <= 2.0, "miss=$miss")
	}

	private companion object {
		const val MOAB_BURST_HEIGHT: Double = OrdnanceSpec.MOAB_BURST_HEIGHT
		const val PLANE_SPEED: Double = 5.0
	}
}
