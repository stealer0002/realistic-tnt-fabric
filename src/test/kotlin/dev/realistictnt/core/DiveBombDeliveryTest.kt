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

				// Independent integration mirroring Sc500Entity.tickAerial (gravity, then move), not simulateBombImpact.
				var px = plan.releaseX
				var py = plan.releaseY
				var pz = plan.releaseZ
				var vy = plan.releaseVy
				var ix = px
				var iz = pz
				for (i in 0 until 5000) {
					vy -= DiveBombDelivery.BOMB_GRAVITY
					val ny = py + vy
					if (ny <= ty) {
						val f = (py - ty) / (py - ny)
						ix = px + plan.releaseVx * f
						iz = pz + plan.releaseVz * f
						break
					}
					px += plan.releaseVx
					py = ny
					pz += plan.releaseVz
				}
				val miss = hypot(ix - tx, iz - tz)
				assertTrue(miss < 1.0, "miss=$miss at target=($tx,$ty,$tz) maxY=$maxBuildY heading=($hx,$hz)")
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

	@Test
	fun approachAltitudeIs250AndClampedBelowBuildLimit() {
		assertEquals(250.0, DiveBombDelivery.APPROACH_ALTITUDE, 0.0)
		val high = DiveBombDelivery.divePlan(0.5, 64.0, 0.5, 1.0, 0.0, 600.0)
		assertEquals(314.0, high.approachY, 1e-9)
		val clamped = DiveBombDelivery.divePlan(0.5, 64.0, 0.5, 1.0, 0.0, 200.0)
		assertEquals(188.0, clamped.approachY, 1e-9)
	}

	@Test
	fun pullOutKeepsAltitudeAndEndsClimbing() {
		val plan = DiveBombDelivery.divePlan(0.5, 64.0, 0.5, 1.0, 0.0, 320.0)
		val startPitch = DiveBombDelivery.DIVE_ANGLE_DEG
		var y = plan.releaseY
		var minY = y
		var last = DiveBombDelivery.pullOutStep(startPitch, 1)
		for (tick in 1..DiveBombDelivery.PULL_OUT_TICKS) {
			last = DiveBombDelivery.pullOutStep(startPitch, tick)
			y += last.vy
			minY = minOf(minY, y)
		}
		assertTrue(minY >= plan.targetY + 15.0, "minY=$minY target=${plan.targetY}")
		assertTrue(last.vy > 0.0, "should end climbing, vy=${last.vy}")
		assertTrue(last.pitchDeg < 0.0)
	}

	@Test
	fun formationDispersionIsDeterministicWellSpacedAndHitsEachOwnAimPoint() {
		val expectedRadii = mapOf(
			3 to DiveBombDelivery.DISPERSION_RADIUS_KETTE,
			9 to DiveBombDelivery.DISPERSION_RADIUS_STAFFEL,
			27 to DiveBombDelivery.DISPERSION_RADIUS_GRUPPE,
			90 to DiveBombDelivery.DISPERSION_RADIUS_GESCHWADER,
		)
		val targetX = 100.5
		val targetY = 64.0
		val targetZ = -80.5
		val hx = 0.6
		val hz = 0.8

		for ((count, expectedRadius) in expectedRadii) {
			assertEquals(expectedRadius, DiveBombDelivery.formationDispersionRadius(count), 1e-9)

			val offsets = List(count) { i -> DiveBombDelivery.formationAimOffset(i, count) }
			// Deterministic
			val secondRun = List(count) { i -> DiveBombDelivery.formationAimOffset(i, count) }
			assertEquals(offsets, secondRun)

			// Leader aims at (0, 0)
			assertEquals(DiveBombDelivery.AimOffset(0.0, 0.0), offsets[0])

			// Outer radius matches expected tier radius
			val maxDist = offsets.maxOf { hypot(it.fwd, it.right) }
			assertTrue(maxDist <= expectedRadius + 1e-9, "count=$count maxDist=$maxDist > $expectedRadius")
			assertEquals(expectedRadius, hypot(offsets.last().fwd, offsets.last().right), 1e-9)

			// Pairwise spacing >= 3.0 blocks
			var minSpacing = Double.MAX_VALUE
			for (i in offsets.indices) {
				for (j in i + 1 until offsets.size) {
					val d = hypot(offsets[i].fwd - offsets[j].fwd, offsets[i].right - offsets[j].right)
					if (d < minSpacing) minSpacing = d
				}
			}
			assertTrue(
				minSpacing >= DiveBombDelivery.MIN_DISPERSION_SPACING,
				"count=$count minSpacing=$minSpacing < ${DiveBombDelivery.MIN_DISPERSION_SPACING}",
			)

			// Each aircraft's divePlan + ballistic drop impacts within <= 5 blocks of its own aim point
			for (i in 0 until count) {
				val off = offsets[i]
				val aimX = targetX + hx * off.fwd - hz * off.right
				val aimZ = targetZ + hz * off.fwd + hx * off.right
				val plan = DiveBombDelivery.divePlan(aimX, targetY, aimZ, hx, hz, 320.0)
				val impact = DiveBombDelivery.simulateBombImpact(
					startX = plan.releaseX,
					startY = plan.releaseY,
					startZ = plan.releaseZ,
					vx = plan.releaseVx,
					vy = plan.releaseVy,
					vz = plan.releaseVz,
					groundY = targetY,
				)
				val miss = hypot(impact.x - aimX, impact.z - aimZ)
				assertTrue(miss <= 5.0, "count=$count index=$i miss=$miss > 5.0")
			}
		}
	}
}
