package dev.realistictnt.core

import org.junit.jupiter.api.Test
import kotlin.math.hypot
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DiveBombDeliveryTest {
	@Test
	fun divePlanAndBallisticSimulationHitWithinOneBlockAcrossHeadingsAndAltitudes() {
		val headings = listOf(
			1.0 to 0.0,
			-1.0 to 0.0,
			0.0 to 1.0,
			0.0 to -1.0,
			1.0 to 1.0,
			-0.6 to 0.8,
		)
		val targets = listOf(
			Triple(120.5, 64.0, -45.5) to 320.0,
			Triple(-300.5, 110.0, 210.5) to 320.0,
			Triple(0.5, 64.0, 0.5) to 200.0,
			Triple(40.5, 130.0, -80.5) to 160.0,
		)

		for ((txyz, maxBuildY) in targets) {
			val (tx, ty, tz) = txyz
			for ((hx, hz) in headings) {
				val plan = DiveBombDelivery.divePlan(tx, ty, tz, hx, hz, maxBuildY)
				assertTrue(plan.approachY <= maxBuildY - 12.0 + 1e-9)
				assertTrue(plan.releaseY > ty)

				val impact = DiveBombDelivery.simulateBombImpact(
					startX = plan.releaseX,
					startY = plan.releaseY,
					startZ = plan.releaseZ,
					vx = plan.releaseVx,
					vy = plan.releaseVy,
					vz = plan.releaseVz,
					groundY = ty,
					drag = 1.0,
				)
				val miss = hypot(impact.x - tx, impact.z - tz)
				assertTrue(miss < 1.0, "miss=$miss at target=($tx,$ty,$tz) maxY=$maxBuildY heading=($hx,$hz)")
				assertEquals(ty, impact.y, 1e-6)
			}
		}
	}

	@Test
	fun jerichoPitchAndVolumeRiseInDiveAndFallInPullOut() {
		val startSpeed = DiveBombDelivery.DIVE_START_SPEED
		val midSpeed = (DiveBombDelivery.DIVE_START_SPEED + DiveBombDelivery.DIVE_MAX_SPEED) * 0.5
		val maxSpeed = DiveBombDelivery.DIVE_MAX_SPEED

		val pStart = DiveBombDelivery.jerichoPitch(startSpeed)
		val pMid = DiveBombDelivery.jerichoPitch(midSpeed)
		val pMax = DiveBombDelivery.jerichoPitch(maxSpeed)
		assertTrue(pStart < pMid && pMid < pMax, "Expected pitch to rise in dive: $pStart < $pMid < $pMax")

		val vDiveStart = DiveBombDelivery.jerichoVolume(startSpeed, inDive = true)
		val vDiveMax = DiveBombDelivery.jerichoVolume(maxSpeed, inDive = true)
		assertTrue(vDiveStart < vDiveMax, "Expected dive volume to rise with speed")

		// During pull-out, aircraft transitions out of dive and decelerates -> both volume and pitch drop.
		val vPullOutStart = DiveBombDelivery.jerichoVolume(maxSpeed, inDive = false)
		val vPullOutSlow = DiveBombDelivery.jerichoVolume(startSpeed, inDive = false)
		assertTrue(vDiveMax > vPullOutStart, "Pull-out volume should drop below active dive peak")
		assertTrue(vPullOutStart > vPullOutSlow, "Volume should continue falling as speed drops in pull-out")
		assertTrue(DiveBombDelivery.jerichoPitch(startSpeed) < pMax)

		assertTrue(DiveBombDelivery.jerichoPitch(Double.NaN).isFinite())
		assertTrue(DiveBombDelivery.jerichoVolume(Double.NaN, inDive = true).isFinite())
	}
}
