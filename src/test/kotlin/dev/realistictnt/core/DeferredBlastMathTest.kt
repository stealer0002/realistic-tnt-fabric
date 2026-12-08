package dev.realistictnt.core

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

class DeferredBlastMathTest {
	@Test
	fun chunkDistanceBoundsAreExactAndConservative() {
		val cx = 5.25
		val cz = -3.75
		val (insideMin, insideMax) = DeferredBlastMath.chunkDistanceBounds(cx, cz, 0, -1)
		assertEquals(0.0, insideMin)
		assertTrue(insideMax > 10.0)

		val (outMin, outMax) = DeferredBlastMath.chunkDistanceBounds(cx, cz, 4, 2)
		assertTrue(outMin > 0.0)
		assertTrue(outMax > outMin)

		for (dx in 0 until 16) {
			for (dz in 0 until 16) {
				val colDist = BlastMath.columnDistance(doubleArrayOf(cx, 64.0, cz), (4 shl 4) + dx, (2 shl 4) + dz)
				assertTrue(colDist >= outMin - 1e-9 && colDist <= outMax + 1e-9)
			}
		}
	}

	@Test
	fun applicableMaskCoversInteriorRimAndOuterZones() {
		// Just under the thermal pulse, so this standard blast sets no fires.
		val yieldTnt = 999_000.0f
		val radius = BlastMath.craterRadius(yieldTnt)
		val size = BlastMath.visualSize(yieldTnt)
		val tuning = Tuning()
		val liftTo = BlastMath.liftsTo(yieldTnt, size, tuning)
		val fireTo = BlastMath.firesTo(yieldTnt, size, tuning)

		// Center chunk inside crater core
		val interior = DeferredBlastMath.applicableMask(0.0, 22.0, radius, yieldTnt, true, true, tuning.liftYield, liftTo, fireTo)
		assertEquals(DeferredBlastMath.PASS_CARVE, interior)

		// Rim & crater edge chunk
		val rimZone = DeferredBlastMath.applicableMask(radius * 1.02, radius * 1.12, radius, yieldTnt, true, true, tuning.liftYield, liftTo, fireTo)
		assertTrue((rimZone and DeferredBlastMath.PASS_CARVE) != 0)
		assertTrue((rimZone and DeferredBlastMath.PASS_SCORCH) != 0)
		assertTrue((rimZone and DeferredBlastMath.PASS_RIM) != 0)
		assertTrue((rimZone and DeferredBlastMath.PASS_LIFT) != 0)
		// Standard blasts set no fires.
		assertEquals(0.0, fireTo)
		assertEquals(0, rimZone and DeferredBlastMath.PASS_IGNITE)

		// Outer scorch + lift only
		val outer = DeferredBlastMath.applicableMask(radius * 1.56, radius * 1.65, radius, yieldTnt, true, true, tuning.liftYield, liftTo, fireTo)
		assertEquals(
			DeferredBlastMath.PASS_SCORCH or DeferredBlastMath.PASS_LIFT,
			outer
		)

		// A thermobaric blast of the same yield does ignite outside its crater.
		val tbRadius = BlastMath.craterRadius(yieldTnt, tuning, BlastProfile.THERMOBARIC)
		val tbFireTo = BlastMath.firesTo(yieldTnt, size, tuning, BlastProfile.THERMOBARIC)
		assertTrue(tbFireTo > tbRadius)
		val tbRim = DeferredBlastMath.applicableMask(tbRadius * 1.02, tbRadius * 1.12, tbRadius, yieldTnt, true, true, tuning.liftYield, liftTo, tbFireTo)
		assertTrue((tbRim and DeferredBlastMath.PASS_IGNITE) != 0)
		// FIRE=false keeps the ignite pass off even for thermobaric blasts.
		val tbNoFire = DeferredBlastMath.applicableMask(tbRadius * 1.02, tbRadius * 1.12, tbRadius, yieldTnt, true, false, tuning.liftYield, liftTo, tbFireTo)
		assertEquals(0, tbNoFire and DeferredBlastMath.PASS_IGNITE)

		// Beyond everything
		val reach = DeferredBlastMath.maxReach(radius, yieldTnt, true, true, tuning.liftYield, liftTo, fireTo)
		val far = DeferredBlastMath.applicableMask(reach + 10.0, reach + 32.0, radius, yieldTnt, true, true, tuning.liftYield, liftTo, fireTo)
		assertEquals(0, far)
	}

	@Test
	fun bitmaskPackingAndMergingAreIdempotent() {
		val packed = DeferredBlastMath.packAppliedEntry(42L, DeferredBlastMath.PASS_CARVE or DeferredBlastMath.PASS_RIM)
		assertEquals(42L, DeferredBlastMath.unpackUid(packed))
		assertEquals(DeferredBlastMath.PASS_CARVE or DeferredBlastMath.PASS_RIM, DeferredBlastMath.unpackMask(packed))

		val initial = emptyList<Long>()
		assertSame(initial, DeferredBlastMath.mergeAppliedEntries(initial, 1L, 0))

		val withFirst = DeferredBlastMath.mergeAppliedEntries(initial, 7L, DeferredBlastMath.PASS_CARVE)
		assertEquals(DeferredBlastMath.PASS_CARVE, DeferredBlastMath.getAppliedMask(withFirst, 7L))
		assertSame(withFirst, DeferredBlastMath.mergeAppliedEntries(withFirst, 7L, DeferredBlastMath.PASS_CARVE))

		val withMore = DeferredBlastMath.mergeAppliedEntries(
			withFirst,
			7L,
			DeferredBlastMath.PASS_RIM or DeferredBlastMath.PASS_LIFT
		)
		assertEquals(
			DeferredBlastMath.PASS_CARVE or DeferredBlastMath.PASS_RIM or DeferredBlastMath.PASS_LIFT,
			DeferredBlastMath.getAppliedMask(withMore, 7L)
		)

		val withSecondBlast = DeferredBlastMath.mergeAppliedEntries(withMore, 99L, DeferredBlastMath.PASS_ALL)
		assertEquals(2, withSecondBlast.size)
		assertEquals(DeferredBlastMath.PASS_ALL, DeferredBlastMath.getAppliedMask(withSecondBlast, 99L))
	}

	@Test
	fun smallBigBlastHasDeferredLiftWithNewThreshold() {
		val yieldTnt = 10.0f
		val radius = BlastMath.craterRadius(yieldTnt)
		val size = BlastMath.visualSize(yieldTnt)
		val tuning = Tuning()
		val liftTo = BlastMath.liftsTo(yieldTnt, size, tuning)
		val fireTo = BlastMath.firesTo(yieldTnt, size, tuning)
		assertTrue(liftTo > 20.0)
		val mask = DeferredBlastMath.applicableMask(radius * 1.1, radius * 1.3, radius, yieldTnt, true, true, tuning.liftYield, liftTo, fireTo)
		assertTrue((mask and DeferredBlastMath.PASS_LIFT) != 0)
	}

	@Test
	fun deferredReachRespectsRadiusCapsAtIvyMikeYield() {
		val yieldTnt = OrdnanceSpec.MOAB_BASE_YIELD
		val tuning = Tuning()
		val radius = BlastMath.craterRadius(yieldTnt, tuning)
		val size = BlastMath.visualSize(yieldTnt, tuning)
		val liftTo = BlastMath.liftsTo(yieldTnt, size, tuning)
		val fireTo = BlastMath.firesTo(yieldTnt, size, tuning)
		assertEquals(250.0, radius)
		assertEquals(512.0, DeferredBlastMath.maxReach(radius, yieldTnt, true, true, tuning.liftYield, liftTo, fireTo, tuning))
		assertEquals(
			0,
			DeferredBlastMath.applicableMask(520.0, 540.0, radius, yieldTnt, true, true, tuning.liftYield, liftTo, fireTo, tuning)
		)
	}

	@Test
	fun noCraterAirburstFlattensFromGroundZero() {
		val radius = 250.0
		assertEquals(225.0, BlastMath.surfacePassStart(radius, noCrater = false), 1e-9)
		assertEquals(0.0, BlastMath.surfacePassStart(radius, noCrater = true), 1e-9)
		// Ordinary airbursts skim; the no-crater high airburst levels down to the soil.
		assertEquals(BlastMath.AIRBURST_TERRAIN_DEPTH, BlastMath.liftDepth(airburst = true, noCrater = false))
		assertEquals(BlastConstants.LIFT_DEPTH, BlastMath.liftDepth(airburst = true, noCrater = true))
		assertEquals(BlastConstants.LIFT_DEPTH, BlastMath.liftDepth(airburst = false, noCrater = false))

		val yieldTnt = 1.6e9f
		val tuning = Tuning()
		val liftTo = BlastMath.liftsTo(yieldTnt, BlastMath.visualSize(yieldTnt, tuning), tuning)
		val centre = DeferredBlastMath.applicableMask(0.0, 22.0, radius, yieldTnt, true, false, tuning.liftYield, liftTo, 0.0, tuning, noCrater = true)
		assertTrue(centre and DeferredBlastMath.PASS_LIFT != 0, "ground zero is levelled")
		assertTrue(centre and DeferredBlastMath.PASS_SCORCH != 0, "ground zero is scorched")
		val cratering = DeferredBlastMath.applicableMask(0.0, 22.0, radius, yieldTnt, true, false, tuning.liftYield, liftTo, 0.0, tuning)
		assertEquals(0, cratering and DeferredBlastMath.PASS_LIFT, "a cratering blast leaves its centre to the carve")
	}
}
