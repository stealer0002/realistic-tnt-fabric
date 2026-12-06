package dev.realistictnt.core

import org.junit.jupiter.api.Test
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BlastRimCapTest {
	@Test
	fun maxSingleRimHeightMatchesRimPeakCeiling() {
		assertEquals(0, BlastMath.maxSingleRimHeight(0.0))
		assertEquals(0, BlastMath.maxSingleRimHeight(BlastConstants.RIM_MIN_RADIUS))
		val sc500Radius = BlastMath.craterRadius(OrdnanceRegistry.SC500.baseYield)
		val expected = ceil(BlastMath.rimPeak(sc500Radius) * 1.4).toInt()
		assertEquals(expected, BlastMath.maxSingleRimHeight(sc500Radius))
		assertTrue(expected in 2..4, "SC-500 maxSingleRimHeight=$expected")
	}

	@Test
	fun cappedRimDepositPreventsStackingAndInsideCraterTowers() {
		assertEquals(2, BlastMath.cappedRimDeposit(currentGroundY = 64, originalBaselineY = 64, wantedHeight = 2, maxSingleRim = 3))
		assertEquals(3, BlastMath.cappedRimDeposit(currentGroundY = 64, originalBaselineY = 64, wantedHeight = 5, maxSingleRim = 3))
		assertEquals(2, BlastMath.cappedRimDeposit(currentGroundY = 65, originalBaselineY = 64, wantedHeight = 3, maxSingleRim = 3))
		assertEquals(0, BlastMath.cappedRimDeposit(currentGroundY = 67, originalBaselineY = 64, wantedHeight = 3, maxSingleRim = 3))
		assertEquals(0, BlastMath.cappedRimDeposit(currentGroundY = 70, originalBaselineY = 64, wantedHeight = 3, maxSingleRim = 3))
		// Inside a previous crater: never shoots a pillar above wantedHeight/maxSingleRim
		assertEquals(2, BlastMath.cappedRimDeposit(currentGroundY = 50, originalBaselineY = 64, wantedHeight = 2, maxSingleRim = 3))
		assertEquals(0, BlastMath.cappedRimDeposit(currentGroundY = 64, originalBaselineY = 64, wantedHeight = 0, maxSingleRim = 3))
	}

	@Test
	fun rimMaterialDetectionAndFallbackBaselineWorkSafely() {
		assertTrue(BlastMath.isRimDepositMaterial("minecraft:coarse_dirt"))
		assertTrue(BlastMath.isRimDepositMaterial("minecraft:dirt"))
		assertTrue(BlastMath.isRimDepositMaterial("minecraft:gravel"))
		assertTrue(BlastMath.isRimDepositMaterial("minecraft:cobblestone"))
		assertFalse(BlastMath.isRimDepositMaterial("minecraft:grass_block"))
		assertFalse(BlastMath.isRimDepositMaterial("minecraft:stone"))

		// Rim deposit buried a grass_block at y=64 under 3 rim blocks (65..67)
		val piledCol = mapOf(
			67 to "minecraft:coarse_dirt",
			66 to "minecraft:dirt",
			65 to "minecraft:gravel",
			64 to "minecraft:grass_block",
			63 to "minecraft:dirt",
			62 to "minecraft:stone",
		)
		assertEquals(64, BlastMath.fallbackRimBaseline(67) { y -> piledCol[y] ?: "minecraft:stone" })

		// Natural dirt hill over stone (no buried topsoil) keeps groundY
		val naturalHill = mapOf(
			67 to "minecraft:dirt",
			66 to "minecraft:dirt",
			65 to "minecraft:dirt",
			64 to "minecraft:stone",
		)
		assertEquals(67, BlastMath.fallbackRimBaseline(67) { y -> naturalHill[y] ?: "minecraft:stone" })
	}

	@Test
	fun rimBaselineTrackerRecordsFirstTouchAndRespectsCapacity() {
		val tracker = RimBaselineTracker(maxEntries = 3)
		assertEquals(64, tracker.recordIfAbsent(10, 20, 64))
		assertEquals(64, tracker.recordIfAbsent(10, 20, 70))
		assertEquals(64, tracker.get(10, 20))

		tracker.recordIfAbsent(1, 1, 60)
		tracker.recordIfAbsent(2, 2, 61)
		tracker.recordIfAbsent(3, 3, 62) // evicts oldest (10, 20)
		assertEquals(3, tracker.size())
		assertNull(tracker.get(10, 20))
		tracker.clear()
		assertEquals(0, tracker.size())
	}

	private fun simulateRimStep(
		heights: MutableMap<Int2, Int>,
		tracker: RimBaselineTracker,
		cx: Double,
		cy: Double,
		cz: Double,
		radius: Double,
		blastId: ULong,
		carveCrater: Boolean,
	) {
		val rimReach = radius * BlastConstants.RIM_REACH
		val maxRim = BlastMath.maxSingleRimHeight(radius)
		val minX = floor(cx - rimReach).toInt()
		val maxX = ceil(cx + rimReach).toInt()
		val minZ = floor(cz - rimReach).toInt()
		val maxZ = ceil(cz + rimReach).toInt()

		if (carveCrater) {
			for (x in minX..maxX) {
				for (z in minZ..maxZ) {
					val r = BlastMath.columnDistance(doubleArrayOf(cx, cy, cz), x, z)
					val rough = BlastMath.unit(BlastMath.mix(Int3(x, 7, z), blastId), 0uL)
					val span = BlastMath.craterSpan(r, radius, cy, rough, -59) ?: continue
					val col = Int2(x, z)
					val cur = heights.getValue(col)
					tracker.recordIfAbsent(x, z, cur)
					if (cur >= span.first) {
						heights[col] = min(cur, span.first - 1)
					}
				}
			}
		}

		for (x in minX..maxX) {
			for (z in minZ..maxZ) {
				val dx = x.toDouble() + 0.5 - cx
				val dz = z.toDouble() + 0.5 - cz
				val r = kotlin.math.sqrt(dx * dx + dz * dz)
				if (r < radius * BlastConstants.RIM_START || r > rimReach) continue
				val raw = BlastMath.rimColumnRaw(dx, dz, radius, blastId)
				if (raw < 0.10) continue
				val seed = BlastMath.mix(Int3(x, 21, z), blastId)
				val frac = raw - floor(raw)
				val height = floor(raw).toInt() + if (BlastMath.unit(seed, 3uL) < frac) 1 else 0
				if (height <= 0) continue

				val col = Int2(x, z)
				val ground = heights.getValue(col)
				val baselineY = tracker.recordIfAbsent(x, z, ground)
				val deposit = BlastMath.cappedRimDeposit(ground, baselineY, height, maxRim)
				if (deposit > 0) {
					heights[col] = ground + deposit
				}
			}
		}
	}

	@Test
	fun twentyConsecutiveSamePointExplosionsNeverAccumulateWalls() {
		val baseY = 64
		val radius = BlastMath.craterRadius(OrdnanceRegistry.SC500.baseYield)
		val maxSingle = BlastMath.maxSingleRimHeight(radius)
		val gridRadius = ceil(radius * BlastConstants.RIM_REACH).toInt() + 4
		val heights = HashMap<Int2, Int>()
		for (x in -gridRadius..gridRadius) {
			for (z in -gridRadius..gridRadius) {
				heights[Int2(x, z)] = baseY
			}
		}
		val tracker = RimBaselineTracker()

		simulateRimStep(heights, tracker, 0.5, baseY.toDouble(), 0.5, radius, 1uL, carveCrater = true)
		val maxRimAfter1 = heights.values.max() - baseY
		assertTrue(maxRimAfter1 in 1..maxSingle, "maxRimAfter1=$maxRimAfter1 expected 1..$maxSingle")

		for (i in 2..20) {
			simulateRimStep(heights, tracker, 0.5, baseY.toDouble(), 0.5, radius, i.toULong(), carveCrater = true)
		}
		val maxRimAfter20 = heights.values.max() - baseY
		assertTrue(
			maxRimAfter20 <= maxRimAfter1 + 1 && maxRimAfter20 <= maxSingle,
			"maxRimAfter20=$maxRimAfter20 maxRimAfter1=$maxRimAfter1 maxSingle=$maxSingle",
		)
	}

	@Test
	fun twentySevenStaggeredGruppeExplosionsNeverAccumulateWalls() {
		val baseY = 64
		val radius = BlastMath.craterRadius(OrdnanceRegistry.SC500.baseYield)
		val maxSingle = BlastMath.maxSingleRimHeight(radius)
		val gridExtent = ceil(DiveBombDelivery.DISPERSION_RADIUS_GRUPPE + radius * BlastConstants.RIM_REACH).toInt() + 4
		val heights = HashMap<Int2, Int>()
		for (x in -gridExtent..gridExtent) {
			for (z in -gridExtent..gridExtent) {
				heights[Int2(x, z)] = baseY
			}
		}
		val tracker = RimBaselineTracker()

		for (i in 0 until 27) {
			val off = DiveBombDelivery.formationAimOffset(i, 27)
			simulateRimStep(
				heights = heights,
				tracker = tracker,
				cx = 0.5 + off.fwd,
				cy = baseY.toDouble(),
				cz = 0.5 + off.right,
				radius = radius,
				blastId = (i + 1).toULong(),
				carveCrater = true,
			)
		}

		val maxHeightAboveBase = heights.values.max() - baseY
		assertTrue(
			maxHeightAboveBase <= maxSingle,
			"Gruppe maxHeightAboveBase=$maxHeightAboveBase exceeded maxSingle=$maxSingle",
		)
	}
}
