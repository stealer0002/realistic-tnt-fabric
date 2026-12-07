package dev.realistictnt.core

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CinematicCameraTest {
	private val target = V3(1000.0, 64.0, -2000.0)

	private fun plan(id: String, formation: Int = 3, size: Double = 300.0, burst: Double = 150.0, view: Int = 12) =
		CinematicPlanner.plan(id, target, 1.0, 0.0, size, burst, formation, view)

	// --- keyframe interpolation & math ---

	@Test
	fun trackPassesThroughItsKeysAndHoldsTheEnds() {
		val t = KeyTrack(0.0 to 1.0, 10.0 to 5.0, 30.0 to 2.0)
		assertEquals(1.0, t.at(-5.0), 1e-9)
		assertEquals(1.0, t.at(0.0), 1e-9)
		assertEquals(5.0, t.at(10.0), 1e-9)
		assertEquals(2.0, t.at(30.0), 1e-9)
		assertEquals(2.0, t.at(99.0), 1e-9)
	}

	@Test
	fun trackNeverOvershootsBetweenKeys() {
		val t = KeyTrack(0.0 to 0.0, 10.0 to 10.0, 20.0 to 10.5, 40.0 to 0.0)
		var x = 0.0
		while (x <= 40.0) {
			val v = t.at(x)
			assertTrue(v >= -1e-9 && v <= 10.5 + 1e-9, "value $v at $x leaves the key range")
			x += 0.25
		}
	}

	@Test
	fun trackRejectsUnsortedKeys() {
		assertTrue(runCatching { KeyTrack(0.0 to 1.0, 0.0 to 2.0) }.isFailure)
	}

	@Test
	fun yawPitchAndAngleBetweenWorkCorrectly() {
		val eye = V3(0.0, 0.0, 0.0)
		assertEquals(0.0, CineMath.yawTo(eye, V3(0.0, 0.0, 10.0)), 1e-9) // +Z is yaw 0
		assertEquals(-90.0, CineMath.yawTo(eye, V3(10.0, 0.0, 0.0)), 1e-9) // +X is yaw -90
		assertEquals(-45.0, CineMath.pitchTo(eye, V3(0.0, 10.0, 10.0)), 1e-9) // up is negative
		assertEquals(170.0, CineMath.lerpAngle(170.0, 190.0, 0.0), 1e-9)
		assertEquals(180.0, CineMath.lerpAngle(170.0, -170.0, 0.5), 1e-9) // short way round
		assertEquals(90.0, CineMath.angleBetweenDeg(0.0, 0.0, -90.0, 0.0), 1e-6)
		assertEquals(45.0, CineMath.angleBetweenDeg(0.0, 0.0, 0.0, -45.0), 1e-6)
	}

	@Test
	fun clearanceLiftsOnlyWhenTooLow() {
		assertEquals(0.0, CameraClearance.lift(80.0, 70.0, 2.0), 1e-9)
		assertEquals(4.0, CameraClearance.lift(68.0, 70.0, 2.0), 1e-9)
	}

	// --- CatmullRom3 spline ---

	@Test
	fun catmullRomPassesThroughControlPointsAndIsSmooth() {
		val pts = listOf(
			V3(0.0, 0.0, 0.0),
			V3(10.0, 5.0, 2.0),
			V3(22.0, 3.0, -4.0),
			V3(35.0, 8.0, 0.0),
		)
		val spline = CatmullRom3(pts)
		assertEquals(0.0, spline.at(0.0).distance(pts[0]), 1e-6)
		assertEquals(0.0, spline.at(1.0 / 3.0).distance(pts[1]), 1e-6)
		assertEquals(0.0, spline.at(2.0 / 3.0).distance(pts[2]), 1e-6)
		assertEquals(0.0, spline.at(1.0).distance(pts[3]), 1e-6)

		// C1 tangent continuity across interior knot u = 1/3
		val uKnot = 1.0 / 3.0
		val h = 1.0e-5
		val left = (spline.at(uKnot) - spline.at(uKnot - h)) * (1.0 / h)
		val right = (spline.at(uKnot + h) - spline.at(uKnot)) * (1.0 / h)
		assertTrue(left.normalized().dot(right.normalized()) > 0.999, "tangent discontinuity: $left vs $right")

		// Edge cases: 1 point, 2 points, NaN
		assertEquals(pts[0], CatmullRom3(pts[0]).at(0.5))
		assertEquals(pts[0].lerp(pts[1], 0.5), CatmullRom3(pts[0], pts[1]).at(0.5))
		assertEquals(pts[0], spline.at(Double.NaN))
	}

	// --- critically damped springs ---

	@Test
	fun dampedDoubleIsFrameRateIndependentAndOvershootFree() {
		val coarse = DampedDouble(initial = 0.0, omega = 8.0)
		coarse.step(10.0, 0.1)

		val fine = DampedDouble(initial = 0.0, omega = 8.0)
		repeat(10) { fine.step(10.0, 0.01) }

		assertEquals(coarse.value, fine.value, 1e-6)
		assertEquals(coarse.velocity, fine.velocity, 1e-6)

		// No overshoot from rest toward stationary target
		val s = DampedDouble(initial = 0.0, omega = 10.0)
		var prev = s.value
		repeat(200) {
			val cur = s.step(10.0, 0.01)
			assertTrue(cur >= prev - 1e-9 && cur <= 10.0 + 1e-9, "overshoot or backtrack: $cur")
			prev = cur
		}
		assertEquals(10.0, s.value, 1e-4)
	}

	@Test
	fun spring3StepsAndResetsCleanly() {
		val sp = Spring3(V3(0.0, 0.0, 0.0), omega = 10.0)
		repeat(30) { sp.step(V3(10.0, -5.0, 20.0), 1.0 / 60.0) }
		assertTrue(sp.value.x > 5.0 && sp.velocity.length() > 0.0)
		sp.reset(V3(1.0, 2.0, 3.0))
		assertEquals(V3(1.0, 2.0, 3.0), sp.value)
		assertEquals(V3.ZERO, sp.velocity)
	}

	// --- ticket ref-counting ---

	@Test
	fun ticketRefCounterSharesSameKeyAndIsolatesDistinctKeys() {
		data class Key(val level: String, val cx: Int, val cz: Int, val radius: Int)
		val counter = TicketRefCounter<Key>()
		val k1 = Key("overworld", 10, -20, 12)
		val k1DiffRadius = Key("overworld", 10, -20, 8)
		val k1OtherDim = Key("nether", 10, -20, 12)

		assertTrue(counter.acquire(k1))
		assertFalse(counter.acquire(k1), "second viewer in same chunk should share ticket")
		assertEquals(2, counter.count(k1))

		assertTrue(counter.acquire(k1DiffRadius))
		assertTrue(counter.acquire(k1OtherDim))

		assertFalse(counter.release(k1), "first viewer leaving must keep ticket for second viewer")
		assertEquals(1, counter.count(k1))
		assertTrue(counter.release(k1), "last viewer leaving removes ticket")
		assertEquals(0, counter.count(k1))
		assertFalse(counter.release(k1), "releasing unknown key is a no-op")

		counter.clearWhere { it.level == "overworld" }
		assertEquals(0, counter.count(k1DiffRadius))
		assertEquals(1, counter.count(k1OtherDim))
	}

	// --- planner, phases, and anchors ---

	@Test
	fun unknownIdShootsLikeMoabAndKnownIdsMatch() {
		assertEquals("moab", plan("nope").id)
		assertEquals("moab", CinematicShots.known(""))
		for (id in listOf("moab", "rds37", "sc500", "trocano")) assertEquals(id, plan(id).id)
	}

	@Test
	fun phaseFollowsReleaseAndDetonationIncludingFormationLine() {
		val moab = plan("moab")
		assertEquals(CinePhase.FLIGHT, CinematicShots.phase(moab, SceneSample()))
		assertEquals(CinePhase.DESCENT, CinematicShots.phase(moab, SceneSample(released = true)))
		assertEquals(CinePhase.EFFECT, CinematicShots.phase(moab, SceneSample(released = true, detonated = true)))
		assertEquals(CinePhase.DESCENT, CinematicShots.phase(moab, SceneSample(released = true, pending = 2)))

		val formation = plan("sc500", formation = 9, size = 29.0)
		assertEquals(CinePhase.FLIGHT, CinematicShots.phase(formation, SceneSample(pending = 9)))
		assertEquals(CinePhase.LINE, CinematicShots.phase(formation, SceneSample(released = true, pending = 4)))
		assertEquals(CinePhase.LINE, CinematicShots.phase(formation, SceneSample(released = true, detonated = true, pending = 1)))
		assertEquals(CinePhase.LINE, CinematicShots.phase(formation, SceneSample(released = true, detonated = true, pending = 0, payload = target)))
		assertEquals(CinePhase.EFFECT, CinematicShots.phase(formation, SceneSample(released = true, detonated = true, pending = 0)))

		val single = plan("sc500", formation = 1, size = 29.0)
		assertEquals(CinePhase.DESCENT, CinematicShots.phase(single, SceneSample(released = true, pending = 0)))
	}

	@Test
	fun effectDistanceScalesWithBlastSizeAndStaysInsideViewSpan() {
		val trocano = plan("trocano", size = 101.66, view = 12)
		val trocanoDist = CinematicShots.effectDistance(trocano)
		assertTrue(trocanoDist >= trocano.size * 1.85 - 1e-6 && trocanoDist <= trocano.viewSpan * 0.9 + 1e-6, "trocanoDist=$trocanoDist")

		val sc500 = plan("sc500", formation = 1, size = 28.97, view = 12)
		val sc500Dist = CinematicShots.effectDistance(sc500)
		assertTrue(sc500Dist >= max(sc500.size * 0.9, 26.0) - 1e-6, "sc500Dist=$sc500Dist")
		assertTrue(sc500Dist <= max(sc500.size * 1.2, 40.0) + 1e-6)

		val cramped = plan("moab", size = 400.0, view = 5)
		assertTrue(CinematicShots.effectDistance(cramped) <= cramped.viewSpan * 0.9 + 1e-6)
		assertTrue(cramped.base.horizontalDistance(cramped.target) <= cramped.viewSpan * 0.9 + 1e-6)
	}

	@Test
	fun ivyCameraStaysOutsideTheCloudWithShortAndLongViewDistances() {
		for (view in listOf(2, 8, 12, 32)) {
			val p = plan("moab", size = 400.0, view = view)
			val director = CinematicDirector(p)
			repeat(400) { tick ->
				val age = tick / 20.0
				val pose = director.step(SceneSample(effect = target, detonated = true), 0.05, age)
				val bounds = CinematicShots.effectVisualBounds(p.size, age, false)
				assertTrue(pose.eye.horizontalDistance(target) > bounds.radius || pose.eye.y > target.y + bounds.maxYOffset,
					"view=$view age=$age eye=${pose.eye}")
			}
		}
	}

	@Test
	fun formationKeepsFallingPayloadAndImpactInViewDuringPullout() {
		val p = plan("sc500", formation = 9, size = 29.0)
		val dir = CinematicDirector(p)
		val departing = target + V3(180.0, 200.0, 0.0)
		val bomb = target + V3(2.0, 12.0, 4.0)
		val impact = target + V3(-4.0, 2.0, -2.0)
		assertEquals(bomb, dir.step(SceneSample(lead = departing, payload = bomb, released = true, pending = 4), 0.05).subjectPos)
		assertEquals(impact, dir.step(SceneSample(lead = departing, effect = impact, released = true, detonated = true, pending = 3), 0.05).subjectPos)
		val last = dir.step(SceneSample(effect = impact, released = true, detonated = true), 0.05)
		assertTrue(last.eye.y > impact.y + 60.0)
	}

	@Test
	fun plannerSurvivesBadInput() {
		val p = CinematicPlanner.plan("moab", target, 0.0, 0.0, Double.NaN, -5.0, 3, 0)
		assertTrue(p.base.x.isFinite() && p.base.z.isFinite())
		assertEquals(0.0, p.effectHeight)
		assertEquals(1.0, p.fwdX)
	}

	@Test
	fun anchorsKeepCameraAndSubjectsLoaded() {
		val moab = plan("moab")
		val aircraft = V3(0.0, 200.0, 0.0)
		assertEquals(aircraft, CinematicShots.anchor(moab, CinePhase.FLIGHT, SceneSample(lead = aircraft)))
		assertTrue(CinematicDirector(moab).step(SceneSample(lead = aircraft), 0.05).eye.distance(aircraft) in 25.0..40.0)
		val chute = V3(980.0, 140.0, -2000.0)
		assertEquals(chute, CinematicShots.anchor(moab, CinePhase.DESCENT, SceneSample(payload = chute)))

		val trocano = plan("trocano", size = 101.66)
		val plane = V3(600.0, 160.0, -2000.0)
		assertEquals(plane, CinematicShots.anchor(trocano, CinePhase.FLIGHT, SceneSample(lead = plane)))
		assertEquals(trocano.base.lerp(target, 0.5), CinematicShots.anchor(trocano, CinePhase.EFFECT, SceneSample(effect = target)))

		val scFormation = plan("sc500", formation = 3, size = 29.0)
		val farLead = V3(650.0, 314.0, -2000.0)
		assertEquals(farLead, CinematicShots.anchor(scFormation, CinePhase.FLIGHT, SceneSample(lead = farLead)))
		val nearDiveLead = V3(940.0, 250.0, -2000.0)
		assertEquals(nearDiveLead, CinematicShots.anchor(scFormation, CinePhase.FLIGHT, SceneSample(lead = nearDiveLead)))
		assertEquals(scFormation.base.lerp(target, 0.5), CinematicShots.anchor(scFormation, CinePhase.LINE, SceneSample(lead = nearDiveLead)))
	}

	// --- director: cuts, fades, FOV punch, shockwave shake, framing & angular velocity ---

	@Test
	fun cutsHappenOnlyAtReleaseAndDetonationWithFiveFrameFadeAndFovPunch() {
		val p = plan("trocano", size = 101.66, burst = 1.8)
		val dir = CinematicDirector(p)
		val dt = 1.0 / 60.0

		// Flight phase (no cuts)
		for (i in 0 until 20) {
			val lead = V3(700.0 + i * 1.6, 160.0, -2000.0)
			val pose = dir.step(SceneSample(lead = lead), dt)
			assertFalse(pose.isCutFrame, "unexpected cut on flight frame $i")
			assertEquals(0.0, pose.cutFadeAlpha, 1e-9)
		}

		// Release cut!
		val chuteStart = V3(950.0, 155.0, -2000.0)
		val cutRelease = dir.step(SceneSample(lead = V3(740.0, 160.0, -2000.0), payload = chuteStart, released = true), dt)
		assertTrue(cutRelease.isCutFrame)
		assertEquals(CinePhase.DESCENT, cutRelease.phase)
		assertEquals(1.0, cutRelease.cutFadeAlpha, 1e-6)

		// Fade lasts 5 frames total (1.0, 0.8, 0.6, 0.4, 0.2, then 0.0)
		var prevAlpha = cutRelease.cutFadeAlpha
		for (f in 1 until CinematicShots.CUT_FADE_FRAMES) {
			val pose = dir.step(SceneSample(payload = chuteStart + V3(0.0, -f * 0.2, 0.0), released = true), dt)
			assertFalse(pose.isCutFrame)
			assertTrue(pose.cutFadeAlpha > 0.0 && pose.cutFadeAlpha < prevAlpha, "fade frame $f: ${pose.cutFadeAlpha}")
			prevAlpha = pose.cutFadeAlpha
		}
		val afterFade = dir.step(SceneSample(payload = chuteStart + V3(0.0, -2.0, 0.0), released = true), dt)
		assertEquals(0.0, afterFade.cutFadeAlpha, 1e-9)

		// Detonation cut + FOV punch!
		val cutDet = dir.step(SceneSample(released = true, detonated = true, effect = target), dt)
		assertTrue(cutDet.isCutFrame)
		assertEquals(CinePhase.EFFECT, cutDet.phase)
		assertEquals(1.0, cutDet.cutFadeAlpha, 1e-6)
		assertTrue(cutDet.detonationFlashAlpha > 0.9)
		assertTrue(cutDet.fov > 70.0, "expected FOV punch on detonation, got ${cutDet.fov}")

		// FOV punch recovers smoothly over ~1.5s
		var recovered = cutDet.fov
		repeat(90) {
			recovered = dir.step(SceneSample(released = true, detonated = true, effect = target), dt).fov
		}
		assertTrue(recovered < cutDet.fov - 5.0, "FOV should recover from ${cutDet.fov} to $recovered")
	}

	@Test
	fun shockwaveShakeArrivesAtDistOverShockSpeed() {
		val size = 101.66
		val p = plan("trocano", size = size, burst = 1.8)
		val dir = CinematicDirector(p)
		val dt = 1.0 / 60.0
		// Advance through a descent frame so detonation triggers a proper cut
		dir.step(SceneSample(payload = target + V3(0.0, 20.0, 0.0), released = true), dt)

		val detPose = dir.step(SceneSample(released = true, detonated = true, effect = target), dt)
		val dist = detPose.eye.distance(target)
		val speed = BlastMath.shockSpeed(size.toFloat()).toDouble()
		val arrival = dist / speed
		assertTrue(arrival > 0.25, "arrival should be positive delay, got $arrival")
		assertEquals(0.0, detPose.shake, 1e-9, "no shock shake at t=0 before wave arrives")

		// Step up to just before arrival
		var elapsed = 0.0
		while (elapsed + dt < arrival - 0.02) {
			val pose = dir.step(SceneSample(released = true, detonated = true, effect = target), dt)
			elapsed += dt
			assertEquals(0.0, pose.shake, 1e-9, "shock shake started early at $elapsed < $arrival")
		}

		// Step past arrival
		var peakShake = 0.0
		repeat(30) {
			val pose = dir.step(SceneSample(released = true, detonated = true, effect = target), dt)
			peakShake = max(peakShake, pose.shake)
		}
		assertTrue(peakShake > 0.3, "expected shockwave shake after arrival, peak=$peakShake")
	}

	@Test
	fun escortAndEffectFramingDistancesMatchSpec() {
		val dt = 1.0 / 60.0

		// RDS-37: side escort 25-40 blocks from Tu-16, descent 25-40 blocks from chute, effect 0.6..1.2 * size
		run {
			val p = plan("rds37", size = 400.0, burst = 150.0, view = 12)
			val dir = CinematicDirector(p)
			val bomber = V3(800.0, 280.0, -2000.0)
			val p1 = dir.step(SceneSample(lead = bomber), dt)
			val d1 = p1.eye.distance(bomber)
			assertTrue(d1 in 25.0..40.0, "rds37 escort dist=$d1")

			val chute = V3(1000.0, 200.0, -2000.0)
			val p2 = dir.step(SceneSample(lead = bomber, payload = chute, released = true), dt)
			val d2 = p2.eye.distance(chute)
			assertTrue(d2 in 25.0..40.0, "rds37 descent dist=$d2")

			val burstPos = target + V3(0.0, 150.0, 0.0)
			val p3 = dir.step(SceneSample(released = true, detonated = true, effect = burstPos), dt)
			val d3 = p3.eye.distance(burstPos)
			assertTrue(d3 <= p.viewSpan + 20.0 && d3 >= 200.0, "rds37 effect dist=$d3")
		}

		// Trocano: C-130 escort 25-40, descent 25-40, effect outside thermobaric 1.8*size fireball within viewSpan
		run {
			val p = plan("trocano", size = 101.66, burst = 1.8, view = 12)
			val dir = CinematicDirector(p)
			val plane = V3(800.0, 160.0, -2000.0)
			val p1 = dir.step(SceneSample(lead = plane), dt)
			assertTrue(p1.eye.distance(plane) in 25.0..40.0, "trocano escort=${p1.eye.distance(plane)}")

			val chute = V3(995.0, 140.0, -2000.0)
			val p2 = dir.step(SceneSample(payload = chute, released = true), dt)
			assertTrue(p2.eye.distance(chute) in 25.0..40.0, "trocano descent=${p2.eye.distance(chute)}")

			val p3 = dir.step(SceneSample(released = true, detonated = true, effect = target), dt)
			val d3 = p3.eye.horizontalDistance(target)
			assertTrue(d3 >= p.size * 2.1 - 1e-6 && d3 <= p.viewSpan * 0.9 + 1e-6, "trocano effect horiz dist=$d3")
		}

		// SC-500 single: tight chase 12-20 behind Stuka, effect >= 26
		run {
			val p = plan("sc500", formation = 1, size = 28.97, burst = 0.0, view = 12)
			val dir = CinematicDirector(p)
			val stuka = V3(900.0, 220.0, -2000.0)
			val p1 = dir.step(SceneSample(lead = stuka), dt)
			val d1 = p1.eye.distance(stuka)
			assertTrue(d1 in 12.0..20.0, "sc500 single chase dist=$d1")

			val p3 = dir.step(SceneSample(released = true, detonated = true, effect = target), dt)
			assertTrue(p3.eye.horizontalDistance(target) >= 26.0, "sc500 effect dist=${p3.eye.horizontalDistance(target)}")
		}
	}

	@Test
	fun moabTiltsUpWithMushroomAndRds37TiltsDownToGround() {
		val dt = 1.0 / 60.0

		// MOAB: lookAt.y rises with cloud over 10 seconds
		val moabDir = CinematicDirector(plan("moab", size = 400.0, burst = 1.8))
		moabDir.step(SceneSample(payload = target + V3(0.0, 20.0, 0.0), released = true), dt)
		val mStart = moabDir.step(SceneSample(released = true, detonated = true, effect = target), dt)
		var mEnd = mStart
		repeat(600) {
			mEnd = moabDir.step(SceneSample(released = true, detonated = true, effect = target), dt)
		}
		assertTrue(mEnd.lookAt.y > mStart.lookAt.y + 100.0, "moab should tilt up: ${mStart.lookAt.y} -> ${mEnd.lookAt.y}")
		assertTrue(mEnd.eye.distance(mStart.eye) > 5.0, "moab should slowly travel/orbit during effect")

		// RDS-37: starts at high airburst then tilts down toward ground
		val rdsDir = CinematicDirector(plan("rds37", size = 400.0, burst = 150.0))
		rdsDir.step(SceneSample(payload = target + V3(0.0, 170.0, 0.0), released = true), dt)
		val burstPos = target + V3(0.0, 150.0, 0.0)
		val rStart = rdsDir.step(SceneSample(released = true, detonated = true, effect = burstPos), dt)
		var rEnd = rStart
		repeat(600) {
			rEnd = rdsDir.step(SceneSample(released = true, detonated = true, effect = burstPos), dt)
		}
		assertTrue(rEnd.lookAt.y < rStart.lookAt.y - 60.0, "rds37 should tilt down: ${rStart.lookAt.y} -> ${rEnd.lookAt.y}")
	}

	@Test
	fun allSequencesMaintainAngularVelocityBelow120DegPerSecOutsideCuts() {
		val dt = 1.0 / 60.0

		fun simulateAndVerify(label: String, p: CinePlan, samples: List<Pair<Double, SceneSample>>) {
			val dir = CinematicDirector(p)
			var prev: CameraPose? = null
			var worstAngVel = 0.0
			for ((t, s) in samples) {
				val pose = dir.step(s, dt)
				assertTrue(pose.eye.isFinite() && pose.lookAt.isFinite() && pose.subjectPos.isFinite(), "$label finite pos at $t")
				assertTrue(pose.yaw.isFinite() && pose.pitch.isFinite() && pose.fov in 25.0..110.0, "$label finite angles at $t")
				val p0 = prev
				if (p0 != null && !pose.isCutFrame) {
					val ang = CineMath.angleBetweenDeg(p0.yaw, p0.pitch, pose.yaw, pose.pitch)
					val vel = ang / dt
					worstAngVel = max(worstAngVel, vel)
					assertTrue(vel < 120.0, "$label angular velocity $vel deg/s >= 120 at t=$t (phase=${pose.phase})")
				}
				prev = pose
			}
			assertTrue(worstAngVel >= 0.0)
		}

		// 1) MOAB: approach -> parachute descent -> mushroom cloud (with temporary subject dropout fallback)
		run {
			val samples = ArrayList<Pair<Double, SceneSample>>()
			for (f in 0 until 480) {
				val t = f * dt
				val sample = when {
					f < 150 -> {
						val lead = if (f in 120..125) null else V3(700.0 + f * 2.0, 160.0, -2000.0)
						SceneSample(lead = lead)
					}
					f < 300 -> {
						val chute = V3(1000.0, 155.0 - (f - 150) * 0.6, -2000.0)
						SceneSample(payload = chute, released = true)
					}
					else -> SceneSample(released = true, detonated = true, effect = target, effectAge = (f - 300) / 3)
				}
				samples.add(t to sample)
			}
			simulateAndVerify("moab", plan("moab", size = 400.0, burst = 1.8), samples)
		}

		// 2) RDS-37
		run {
			val samples = ArrayList<Pair<Double, SceneSample>>()
			val burst = target + V3(0.0, 150.0, 0.0)
			for (f in 0 until 480) {
				val t = f * dt
				val sample = when {
					f < 150 -> SceneSample(lead = V3(700.0 + f * 2.5, 290.0, -2000.0))
					f < 300 -> SceneSample(payload = V3(950.0 + (f - 150) * 0.3, 285.0 - (f - 150) * 0.9, -2000.0), released = true)
					else -> SceneSample(released = true, detonated = true, effect = burst)
				}
				samples.add(t to sample)
			}
			simulateAndVerify("rds37", plan("rds37", size = 400.0, burst = 150.0), samples)
		}

		// 3) Trocano
		run {
			val samples = ArrayList<Pair<Double, SceneSample>>()
			for (f in 0 until 480) {
				val t = f * dt
				val sample = when {
					f < 150 -> SceneSample(lead = V3(700.0 + f * 2.0, 160.0, -2000.0))
					f < 300 -> SceneSample(payload = V3(990.0, 155.0 - (f - 150) * 0.6, -2000.0), released = true)
					else -> SceneSample(released = true, detonated = true, effect = target)
				}
				samples.add(t to sample)
			}
			simulateAndVerify("trocano", plan("trocano", size = 101.66, burst = 1.8), samples)
		}

		// 4) SC-500 single
		run {
			val samples = ArrayList<Pair<Double, SceneSample>>()
			for (f in 0 until 420) {
				val t = f * dt
				val sample = when {
					f < 150 -> {
						val u = f / 150.0
						val pos = V3(700.0 + u * 284.0, 314.0 - max(0.0, u - 0.5) * 380.0, -2000.0)
						SceneSample(lead = pos)
					}
					f < 210 -> SceneSample(payload = V3(984.0 + (f - 150) * 0.25, 124.0 - (f - 150) * 1.0, -2000.0), released = true)
					else -> SceneSample(released = true, detonated = true, effect = target)
				}
				samples.add(t to sample)
			}
			simulateAndVerify("sc500-single", plan("sc500", formation = 1, size = 28.97, burst = 0.0), samples)
		}

		// 5) SC-500 3-Stuka formation including pull-out -> next diving Stuka handoff!
		run {
			val samples = ArrayList<Pair<Double, SceneSample>>()
			for (f in 0 until 600) {
				val t = f * dt
				val sample = when {
					f < 180 -> {
						val u = f / 180.0
						val pos = if (u < 0.6) {
							V3(673.0 + (u / 0.6) * 260.0, 314.0, -2000.0)
						} else {
							val d = (u - 0.6) / 0.4
							V3(933.0 + d * 51.0, 314.0 - d * 190.0, -2000.0)
						}
						SceneSample(lead = pos, pending = 3)
					}
					f < 270 -> {
						// Stuka 0 pulling out, then handoff at f=230 to Stuka 1 mid-dive
						val pos = if (f < 230) {
							val p = (f - 180) / 50.0
							V3(984.0 + p * 90.0, 124.0 + p * 20.0, -2000.0)
						} else {
							val d = (f - 230) / 40.0
							V3(957.0 + d * 27.0, 234.0 - d * 110.0, -2000.0)
						}
						SceneSample(lead = pos, released = true, detonated = f >= 200, pending = 2)
					}
					f < 360 -> {
						val pos = if (f < 320) {
							val p = (f - 270) / 50.0
							V3(984.0 + p * 90.0, 124.0 + p * 20.0, -2000.0)
						} else {
							val d = (f - 320) / 40.0
							V3(957.0 + d * 27.0, 234.0 - d * 110.0, -2000.0)
						}
						SceneSample(lead = pos, released = true, detonated = true, pending = 1)
					}
					f < 390 -> {
						// 3rd bomb falling after 3rd release
						SceneSample(lead = V3(1010.0, 130.0, -2000.0), payload = V3(990.0, 110.0 - (f - 360) * 1.5, -2000.0), released = true, detonated = true, pending = 0)
					}
					else -> SceneSample(released = true, detonated = true, effect = target, pending = 0)
				}
				samples.add(t to sample)
			}
			simulateAndVerify("sc500-formation", plan("sc500", formation = 3, size = 28.97, burst = 0.0), samples)
		}
	}

	/** Projects [worldPt] to vertical NDC [-1..1] using camera pose (null if behind camera). */
	private fun projectNdcY(pose: CameraPose, worldPt: V3): Double? {
		val forward = CineMath.directionOf(pose.yaw, pose.pitch)
		val worldUp = V3(0.0, 1.0, 0.0)
		val right = forward.cross(worldUp).normalized()
		val up = right.cross(forward).normalized()
		val delta = worldPt - pose.eye
		val zCam = delta.dot(forward)
		if (zCam <= 0.1) return null
		val yCam = delta.dot(up)
		val halfTan = kotlin.math.tan(Math.toRadians(pose.fov * 0.5))
		return yCam / (zCam * halfTan)
	}

	@Test
	fun sc500FlightChaseKeeps12To20BlocksAndStukaAtLeast8PercentScreenHeight() {
		val dt = 1.0 / 60.0
		for (formation in listOf(1, 3)) {
			val p = plan("sc500", formation = formation, size = 28.97, burst = 0.0)
			val dir = CinematicDirector(p)
			// Simulate realistic approach (70 b/s) and 75 deg dive (110 b/s)
			for (f in 0 until 240) {
				val t = f * dt
				val diving = t >= 2.2
				val stuka = if (!diving) {
					V3(779.0 + t * 70.0, 314.0, -2000.0)
				} else {
					val td = t - 2.2
					V3(933.0 + td * 28.4, 314.0 - td * 106.2, -2000.0)
				}
				val pose = dir.step(SceneSample(lead = stuka, pending = formation), dt)
				val dist = pose.eye.distance(stuka)
				assertTrue(dist in 12.0..20.0, "formation=$formation f=$f dist=$dist")

				// Project 14m x 4m x 11m Stuka bounding box (rotated by 0 deg approach or 75 deg nose-down dive)
				val pitchRad = Math.toRadians(if (diving) 75.0 else 0.0)
				val cp = cos(pitchRad)
				val sp = sin(pitchRad)
				var minNdcY = Double.POSITIVE_INFINITY
				var maxNdcY = Double.NEGATIVE_INFINITY
				for (lf in doubleArrayOf(-5.5, 5.5)) {
					for (lu in doubleArrayOf(-2.0, 2.0)) {
						for (lr in doubleArrayOf(-7.0, 7.0)) {
							val wx = stuka.x + lf * cp + lu * sp
							val wy = stuka.y - lf * sp + lu * cp
							val wz = stuka.z + lr
							val ny = projectNdcY(pose, V3(wx, wy, wz))
							assertNotNull(ny, "Stuka corner behind camera at f=$f")
							minNdcY = kotlin.math.min(minNdcY, ny)
							maxNdcY = max(maxNdcY, ny)
						}
					}
				}
				val screenFrac = (maxNdcY - minNdcY) * 0.5
				assertTrue(screenFrac >= 0.08, "formation=$formation f=$f screenFrac=$screenFrac < 0.08")
			}

			if (formation > 1) {
				// Release transitions to LINE side sweep on a cut frame
				val linePose = dir.step(SceneSample(lead = V3(984.0, 124.0, -2000.0), released = true, pending = 2), dt)
				assertTrue(linePose.isCutFrame)
				assertEquals(CinePhase.LINE, linePose.phase)
				val sideOffset = abs(linePose.eye.z - target.z)
				assertTrue(sideOffset in 35.0..55.0, "LINE side sweep=$sideOffset")
			}
		}
	}

	@Test
	fun trocanoEffectFramesEntireVisualEnvelopeWithin70PercentScreenHeight() {
		val dt = 1.0 / 60.0
		val p = plan("trocano", size = 101.66, burst = 1.8, view = 12)
		val dir = CinematicDirector(p)
		dir.step(SceneSample(payload = target + V3(0.0, 20.0, 0.0), released = true), dt)

		var maxFrac = 0.0
		for (f in 0 until 750) {
			val age = f * dt
			val pose = dir.step(SceneSample(released = true, detonated = true, effect = target), dt, effectAgeSecsOverride = age)
			if (age >= 0.5) {
				val bounds = CinematicShots.effectVisualBounds(p.size, age, thermobaric = true)
				val botY = projectNdcY(pose, target + V3(0.0, bounds.minYOffset, 0.0))
				val topY = projectNdcY(pose, target + V3(0.0, bounds.maxYOffset, 0.0))
				assertNotNull(botY, "bottom behind camera at age=$age")
				assertNotNull(topY, "top behind camera at age=$age")
				assertTrue(botY >= -1.0 && topY <= 1.0, "effect clipped vertically at age=$age: [$botY, $topY]")
				val frac = (topY - botY) * 0.5
				maxFrac = max(maxFrac, frac)
				assertTrue(frac <= 0.70, "trocano effect height fraction $frac > 0.70 at age=$age (fov=${pose.fov})")
			}
		}
		assertTrue(maxFrac > 0.25, "sanity check: maxFrac=$maxFrac")
	}

	// --- anchor / cleanup state machine ---

	private fun tracker(): CinematicTracker<String> = CinematicTracker()

	@Test
	fun noSessionMeansNoAnchor() {
		val t = tracker()
		assertNull(t.anchorOf("a"))
		assertFalse(t.isActive("a"))
		assertNull(t.update("a", null, null, null, 0, false))
		assertFalse(t.end("a", CineEndReason.PLAYER_KEY), "ending nothing changes nothing")
	}

	@Test
	fun sessionHasAnAnchorUntilItEnds() {
		val t = tracker()
		val p = plan("moab")
		assertFalse(t.start("a", p))
		assertEquals(p.base.lerp(p.target, 0.5), t.anchorOf("a"))
		assertTrue(t.end("a", CineEndReason.HURT))
		assertNull(t.anchorOf("a"))
		assertFalse(t.end("a", CineEndReason.HURT), "a second end is a no-op")
	}

	@Test
	fun otherPlayersAreUnaffected() {
		val t = tracker()
		t.start("a", plan("moab"))
		assertNull(t.anchorOf("b"))
		t.start("b", plan("sc500"))
		t.end("a", CineEndReason.DEATH)
		assertTrue(t.isActive("b"))
		assertEquals(listOf("b"), t.keys())
	}

	@Test
	fun startingAgainReplacesTheSession() {
		val t = tracker()
		assertFalse(t.start("a", plan("moab")))
		assertTrue(t.start("a", plan("sc500")))
		assertEquals("sc500", t.planOf("a")?.id)
	}

	@Test
	fun endAllClearsEverySession() {
		val t = tracker()
		t.start("a", plan("moab"))
		t.start("b", plan("rds37"))
		assertEquals(listOf("a", "b"), t.endAll())
		assertTrue(t.keys().isEmpty())
	}

	@Test
	fun releaseAndBlastStickAfterTheirObjectsAreGone() {
		val t = tracker()
		t.start("a", plan("moab"))
		val bomb = V3(1000.0, 400.0, -2000.0)
		val s1 = t.update("a", V3(0.0, 150.0, 0.0), null, null, 0, false, leadId = 7)!!
		assertFalse(s1.sample.released)
		assertEquals(7, s1.sample.leadId)
		val s2 = t.update("a", null, bomb, null, 0, false, payloadId = 19)!!
		assertTrue(s2.sample.released && !s2.sample.detonated)
		assertEquals(19, s2.sample.payloadId)
		val blast = V3(1000.0, 214.0, -2000.0)
		val s3 = t.update("a", null, null, blast, 0, false, blastId = 42L)!!
		assertTrue(s3.sample.detonated)
		assertEquals(0, s3.sample.effectAge)
		assertEquals(42L, s3.sample.blastId)
		val s4 = t.update("a", null, null, blast, 0, false, blastId = 42L)!!
		assertEquals(1, s4.sample.effectAge)
		val s5 = t.update("a", null, null, null, 0, false)!!
		assertTrue(s5.sample.released && s5.sample.detonated)
		assertEquals(blast, s5.sample.effect)
		assertEquals(2, s5.sample.effectAge)
	}

	@Test
	fun sessionHoldsAtLeast50TicksAfterLastDetonationAndTail() {
		assertTrue(CinematicPlanner.TAIL_TICKS >= 50)
		val t = tracker()
		t.start("a", plan("sc500", formation = 3))
		// First detonation at tick 1
		t.update("a", null, null, V3(1.0, 1.0, 1.0), 1, false, blastId = 1L)
		// Second detonation at tick 10 resets post-detonation hold even if over=true starts soon after
		for (tick in 2..9) t.update("a", null, null, V3(1.0, 1.0, 1.0), 1, false, blastId = 1L)
		t.update("a", null, null, V3(2.0, 1.0, 2.0), 0, true, blastId = 2L)
		for (i in 1 until CinematicPlanner.TAIL_TICKS) {
			assertFalse(t.update("a", null, null, null, 0, true)!!.finished, "tick $i")
		}
		assertTrue(t.update("a", null, null, null, 0, true)!!.finished)
	}

	@Test
	fun tailRestartsIfSomethingNewShowsUp() {
		val t = tracker()
		t.start("a", plan("sc500", formation = 3))
		repeat(CinematicPlanner.TAIL_TICKS - 5) { t.update("a", null, null, null, 0, true) }
		t.update("a", null, null, null, 0, false)
		repeat(CinematicPlanner.TAIL_TICKS - 5) {
			assertFalse(t.update("a", null, null, null, 0, true)!!.finished)
		}
	}

	@Test
	fun stuckEventTimesOut() {
		val t = tracker()
		t.start("a", plan("moab"))
		var finished = false
		var n = 0
		while (!finished && n <= CinematicPlanner.MAX_TICKS + 1) {
			finished = t.update("a", null, null, null, 0, false)!!.finished
			n++
		}
		assertTrue(finished)
		assertEquals(CinematicPlanner.MAX_TICKS, n)
	}

	@Test
	fun anchorChunkChangeIsReportedOnlyWhenTheChunkChanges() {
		val t = tracker()
		val p = plan("sc500", formation = 1, size = 29.0)
		t.start("a", p)
		val first = t.update("a", V3(0.0, 100.0, 0.0), null, null, 1, false)!!
		assertTrue(first.anchorChunkChanged)
		val same = t.update("a", V3(5.0, 100.0, 5.0), null, null, 1, false)!!
		assertFalse(same.anchorChunkChanged, "moving inside one chunk")
		assertEquals(V3(5.0, 100.0, 5.0), same.anchor)
		val moved = t.update("a", V3(40.0, 100.0, 5.0), null, null, 1, false)!!
		assertTrue(moved.anchorChunkChanged)
		assertEquals(Pair(2, 0), CinematicTracker.chunkOf(moved.anchor))
		assertEquals(Pair(-1, -1), CinematicTracker.chunkOf(V3(-0.5, 0.0, -16.0)))
		assertNotNull(t.anchorOf("a"))
	}
}
