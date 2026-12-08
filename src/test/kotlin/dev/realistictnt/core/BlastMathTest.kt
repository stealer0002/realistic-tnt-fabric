package dev.realistictnt.core

import org.junit.jupiter.api.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BlastMathTest {
	private class TestWorld(val blocks: MutableMap<Int3, String> = HashMap()) {
		fun look(): (Int3) -> String = { pos -> blocks[pos] ?: "minecraft:air" }

		companion object {
			fun flat(top: String): TestWorld {
				val w = TestWorld()
				for (x in -20..20) {
					for (z in -20..20) {
						w.blocks[Int3(x, 63, z)] = top
						for (y in 55 until 63) {
							w.blocks[Int3(x, y, z)] = "minecraft:stone"
						}
					}
				}
				return w
			}
		}
	}

	private fun testBlast(
		yieldTnt: Float = 1.0f,
		size: Float = BlastConstants.BASE_SIZE,
		big: Boolean = false,
		ticks: Int = 0,
	) = BlastState(
		id = 1L,
		dimension = "",
		center = doubleArrayOf(0.5, 64.0, 0.5),
		ground = null,
		ticks = ticks,
		power = 4.0f,
		yieldTnt = yieldTnt,
		size = size,
		big = big,
	)

	private fun finishedBlast(yieldTnt: Float, profile: BlastProfile = BlastProfile.STANDARD): BlastState {
		val size = BlastMath.visualSize(yieldTnt)
		val radius = BlastMath.craterRadius(yieldTnt, profile = profile)
		return testBlast(yieldTnt = yieldTnt, size = size, big = true).apply {
			this.profile = profile
			carved = radius * 1.1
			scorched = BlastMath.scorchEnd(yieldTnt, profile = profile)
			lifted = BlastMath.liftsTo(yieldTnt, size)
			rimmed = BlastMath.rimReach(yieldTnt, profile = profile)
			fired = BlastMath.firesTo(yieldTnt, size, profile = profile)
			slumped = BlastMath.slumpTicks(radius)
		}
	}

	@Test
	fun onlyLargeFiniteDebrisImpactsQualifyForSecondaryCraters() {
		assertFalse(BlastMath.isLargeDebrisImpact(Impact(0, 1.0, 64.0, 1.0, 1.99)))
		assertTrue(BlastMath.isLargeDebrisImpact(Impact(0, 1.0, 64.0, 1.0, 2.0)))
		assertTrue(BlastMath.isLargeDebrisImpact(Impact(0, 1.0, 64.0, 1.0, 3.0)))
		assertFalse(BlastMath.isLargeDebrisImpact(Impact(0, 1.0, 64.0, 1.0, 3.01)))
		assertFalse(BlastMath.isLargeDebrisImpact(Impact(0, Double.NaN, 64.0, 1.0, 2.0)))
		assertFalse(BlastMath.isLargeDebrisImpact(Impact(0, 1.0, 64.0, 1.0, Double.POSITIVE_INFINITY)))
	}

	@Test
	fun qualifyingFallingBlockTrajectoriesGetSmallBoundedCraterRadius() {
		val predicted = Impact(Int.MAX_VALUE, 10.5, 64.0, -3.5, 1.7)
		val eligible = BlastMath.impactForLargeFallingBlock(predicted)
		assertNotNull(eligible)
		assertEquals(2.0, eligible.radius)
		assertTrue(BlastMath.isLargeDebrisImpact(eligible))

		val capped = BlastMath.impactForLargeFallingBlock(predicted.copy(radius = 2.8))
		assertEquals(2.8, capped?.radius)
		assertNull(BlastMath.impactForLargeFallingBlock(predicted.copy(x = Double.NaN)))
		assertNull(BlastMath.impactForLargeFallingBlock(predicted.copy(radius = -0.5)))
		assertNull(BlastMath.impactForLargeFallingBlock(predicted.copy(radius = 3.01)))
		assertNull(BlastMath.impactForLargeFallingBlock(null))

		// Realistic 100-TNT lift trajectory loses speed to air drag so predict() returns radius < 2.0
		val center = doubleArrayOf(6000.5, 64.0, 6000.5)
		val simulated = BlastMath.predict(
			at = doubleArrayOf(6025.5, 63.0, 6001.5),
			velocity = doubleArrayOf(0.9, 0.8, 0.05),
			ground = 64.0,
			tick = 2,
			center = center,
			yieldTnt = 100.0f,
		)
		assertNotNull(simulated)
		assertTrue(simulated.radius < BlastConstants.LARGE_DEBRIS_IMPACT_RADIUS)
		val promoted = BlastMath.impactForLargeFallingBlock(simulated)
		assertNotNull(promoted)
		assertEquals(BlastConstants.LARGE_DEBRIS_IMPACT_RADIUS, promoted.radius)
		assertTrue(BlastMath.isLargeDebrisImpact(promoted))
	}

	@Test
	fun debrisLandingTicketCanOnlyBeClaimedOnce() {
		val ticket = DebrisImpactTicket(Impact(Int.MAX_VALUE, 1.0, 64.0, 1.0, 2.0))
		assertTrue(ticket.claim())
		assertFalse(ticket.claim())
	}

	@Test
	fun shockwaveSparesDropsAndExperience() {
		assertFalse(BlastMath.feelsShockwave("minecraft:item"))
		assertFalse(BlastMath.feelsShockwave("minecraft:experience_orb"))
		assertFalse(BlastMath.feelsShockwave("minecraft:falling_block"))
		for (kind in listOf("minecraft:zombie", "minecraft:player", "minecraft:tnt", null)) {
			assertTrue(BlastMath.feelsShockwave(kind), "$kind")
		}
	}

	@Test
	fun joinedExplosionBreaksOwnBlocksUnlessCraterTakesItIn() {
		val small = testBlast(yieldTnt = 0.84f)
		assertFalse(BlastMath.digsOver(small, small.center))
		val big = testBlast(yieldTnt = 64.0f, big = true)
		val radius = BlastMath.craterRadius(64.0f)
		val (x, y, z) = Triple(big.center[0], big.center[1], big.center[2])
		assertTrue(BlastMath.digsOver(big, doubleArrayOf(x + radius * 0.5, y, z)))
		assertFalse(BlastMath.digsOver(big, doubleArrayOf(x + radius + 3.0, y, z)))
	}

	@Test
	fun landIsHeldUntilBlastHasDoneAllItDoes() {
		assertNull(BlastMath.stillDigging(finishedBlast(512.0f)))
		val fresh = testBlast(yieldTnt = 512.0f, size = BlastMath.visualSize(512.0f), big = true)
		val (_, reach) = assertNotNull(BlastMath.stillDigging(fresh))
		assertTrue(reach >= BlastMath.craterRadius(512.0f) * BlastConstants.RIM_REACH)
		assertTrue(reach >= BlastMath.liftsTo(512.0f, BlastMath.visualSize(512.0f)))
		val slumping = finishedBlast(512.0f).apply { slumped = 0 }
		assertNotNull(BlastMath.stillDigging(slumping))
		// Standard blasts set no fires, so an unlit standard blast is already done...
		val unlitStandard = finishedBlast(512.0f).apply { fired = 0.0 }
		assertNull(BlastMath.stillDigging(unlitStandard))
		// ...but a thermobaric blast holds the land until its fires are lit.
		assertNull(BlastMath.stillDigging(finishedBlast(512.0f, BlastProfile.THERMOBARIC)))
		val unlitThermobaric = finishedBlast(512.0f, BlastProfile.THERMOBARIC).apply { fired = 0.0 }
		assertNotNull(BlastMath.stillDigging(unlitThermobaric))
		val landing = finishedBlast(512.0f).apply {
			impacts.add(Impact(due = 50, x = 300.5, y = 64.0, z = 0.5, radius = 2.0))
		}
		val (_, impReach) = assertNotNull(BlastMath.stillDigging(landing))
		assertTrue(impReach >= 302.0)
	}

	@Test
	fun onlyPlainTerrainAndWoodFlies() {
		for (name in listOf(
			"minecraft:dirt", "minecraft:grass_block", "minecraft:stone", "minecraft:oak_log",
			"minecraft:spruce_planks", "minecraft:oak_leaves", "minecraft:white_terracotta", "minecraft:cobbled_deepslate"
		)) {
			assertTrue(BlastMath.isDebris(name), "$name should fly")
		}
		for (name in listOf(
			"minecraft:chest", "minecraft:diamond_ore", "minecraft:deepslate_iron_ore", "minecraft:furnace",
			"minecraft:obsidian", "minecraft:bedrock", "minecraft:air", "minecraft:tnt", "somemod:stone"
		)) {
			assertFalse(BlastMath.isDebris(name), "$name should not fly")
		}
	}

	@Test
	fun launchVelocityIsFiniteUpwardAndWithinSpeedLimit() {
		val center = doubleArrayOf(10.5, 64.0, 10.5)
		for (x in -6..6) {
			for (y in -4..4) {
				for (z in -6..6) {
					val pos = Int3(10 + x, 64 + y, 10 + z)
					val v = BlastMath.launchVelocity(center, pos, 4.0, BlastMath.mix(pos, 0uL))
					assertTrue(v.all { it.isFinite() && abs(it) <= 3.9 })
					assertTrue(v[1] >= 0.15)
				}
			}
		}
		val c0 = doubleArrayOf(0.5, 0.0, 0.5)
		val near = BlastMath.launchVelocity(c0, Int3(1, 0, 0), 4.0, 7uL)
		val far = BlastMath.launchVelocity(c0, Int3(4, 0, 0), 4.0, 7uL)
		assertTrue(near[0] > 0.0 && far[0] > 0.0 && near[0] > far[0])
		val up = BlastMath.launchVelocity(c0, Int3(0, 3, 0), 4.0, 11uL)
		assertTrue(up.all { it.isFinite() } && up[1] > 0.0)
	}

	@Test
	fun unitStaysInRangeAndPositionsMix() {
		for (k in 0uL until 1000uL) {
			val u = BlastMath.unit(k, k * 3uL)
			assertTrue(u >= 0.0 && u < 1.0)
		}
		assertNotEquals(BlastMath.mix(Int3(1, 2, 3), 0uL), BlastMath.mix(Int3(1, 2, 4), 0uL))
		assertNotEquals(BlastMath.mix(Int3(1, 2, 3), 0uL), BlastMath.mix(Int3(3, 2, 1), 0uL))
	}

	@Test
	fun reachAndCubeRootScaling() {
		assertEquals(2.0f, BlastMath.reach(doubleArrayOf(0.5, 0.5, 0.5), emptyList()))
		val r = BlastMath.reach(doubleArrayOf(0.5, 0.5, 0.5), listOf(Int3(0, 0, 0), Int3(3, 0, 0)))
		assertTrue(abs(r - 3.0f) < 1e-5f)

		assertEquals(1.0f, BlastMath.yieldOf(4.0f))
		assertTrue(abs(BlastMath.visualSize(1.0f) - BlastConstants.BASE_SIZE) < 1e-6f)
		assertTrue(BlastMath.yieldOf(3.0f) < 0.5f)
		assertTrue(BlastMath.yieldOf(6.0f) > 3.0f)
		assertTrue(BlastMath.yieldOf(5.0f) > 1.5f)
		assertTrue(abs(BlastMath.visualSize(1000.0f) - BlastConstants.BASE_SIZE * 10.0f) < 1e-3f)
		assertTrue(abs(BlastMath.craterRadius(1000.0f) - BlastConstants.CRATER * 10.0) < 1e-6)
		assertTrue(BlastMath.rawVisualSize(1.0e9f) > 4000.0f)
		assertEquals(BlastMath.maxVisualSize(), BlastMath.visualSize(1.0e9f), 1e-4f)
		assertEquals(1.0f, BlastMath.timeScale(BlastConstants.BASE_SIZE))
		assertEquals(1.0f, BlastMath.timeScale(1.0f))
		assertTrue(abs(BlastMath.timeScale(BlastMath.visualSize(1000.0f)) - sqrt(10.0f)) < 1e-4f)
		assertTrue(BlastMath.shockSpeed(BlastMath.visualSize(1000.0f)) > BlastConstants.SHOCK_SPEED * 3.0f)
		assertTrue(BlastMath.lifeTicks(BlastMath.visualSize(1000.0f)) > 700)
		assertEquals(240, BlastMath.lifeTicks(BlastConstants.BASE_SIZE))
	}

	@Test
	fun tntClusterAndValuedWorth() {
		val world = TestWorld()
		for (x in 1..3) {
			for (y in 64..66) {
				for (z in 0..2) {
					world.blocks[Int3(x, y, z)] = "minecraft:tnt"
					world.blocks[Int3(x + 6, y, z)] = "minecraft:tnt"
				}
			}
		}
		val found = BlastMath.tntCluster(Int3(0, 64, 0), 1000, world.look())
		assertEquals(27, found.first.size)
		assertTrue(found.first.all { it.x <= 3 })
		assertEquals(27, found.first.toSet().size)
		assertEquals(10, BlastMath.tntCluster(Int3(0, 64, 0), 10, world.look()).first.size)

		val grid = TestWorld()
		for (x in 0..4) {
			for (z in 0..4) {
				grid.blocks[Int3(2 + x * 2, 64, z * 2)] = "minecraft:tnt"
			}
		}
		assertEquals(25, BlastMath.tntCluster(Int3(0, 64, 0), 1000, grid.look()).first.size)
		assertTrue(BlastMath.tntCluster(Int3(100, 64, 100), 1000, world.look()).first.isEmpty())

		assertEquals(1L, BlastMath.tntWorth("minecraft:tnt"))
		assertEquals(2L, BlastMath.tntWorth("realistic_tnt:tnt_x2"))
		assertEquals(1_000_000L, BlastMath.tntWorth("realistic_tnt:tnt_x1000000"))
		assertNull(BlastMath.tntWorth("minecraft:stone"))

		val mixed = TestWorld(hashMapOf(
			Int3(0, 64, 0) to "minecraft:tnt",
			Int3(1, 64, 0) to "realistic_tnt:tnt_x10",
			Int3(2, 64, 0) to "realistic_tnt:tnt_x1000",
		))
		val (cells, worth) = BlastMath.tntCluster(Int3(0, 64, 0), 1000, mixed.look())
		assertEquals(3, cells.size)
		assertEquals(1011L, worth)
		assertEquals(101_011L, BlastMath.massOf(cells, worth, Int3(5, 64, 0), 100_000L))
		assertEquals(1011L, BlastMath.massOf(cells, worth, Int3(1, 64, 0), 10L))
	}

	@Test
	fun fuseTicksHoldAreaCountdownAndRings() {
		val mass = 1_000L * 1_000_000L
		assertTrue(BlastMath.fuseTicks(mass.toFloat()) <= Short.MAX_VALUE.toInt())
		assertEquals(BlastMath.fuseTicks(BlastConstants.MAX_YIELD), BlastMath.fuseTicks(mass.toFloat()))
		assertTrue(BlastMath.countdownText(mass, 30).startsWith("1 Mt: explodes"))
		assertEquals(BlastConstants.FUSE_TICKS, BlastMath.fuseTicks(1.0f))
		assertEquals(BlastConstants.FUSE_TICKS, BlastMath.fuseTicks(0.4f))

		assertEquals(40, BlastMath.countdownSecs(800, 20.0f))
		assertEquals(41, BlastMath.countdownSecs(801, 20.0f))
		assertEquals(0, BlastMath.countdownSecs(-5, 20.0f))
		assertEquals(80, BlastMath.countdownSecs(800, 10.0f))
		assertEquals(40, BlastMath.countdownSecs(800, Float.NaN))
		assertEquals(20.0f, BlastMath.keptRate(20.0f, 12.0))
		assertEquals(10.0f, BlastMath.keptRate(20.0f, 100.0))
		assertEquals("9.3 t went off! The shockwave reaches you in 2 s", BlastMath.wentOffText(9261, 300.0))
		assertEquals("9.3 t went off!", BlastMath.wentOffText(9261, 0.0))
		assertEquals("9.3 t went off! You are out of its reach (378 blocks)", BlastMath.wentOffText(9261, 500.0))
		assertEquals("512 kg: explodes in 14 s, reach 144 blocks", BlastMath.countdownText(512, 14))
		assertEquals("25.1 t: explodes in 51 s, reach 512 blocks", BlastMath.countdownText(25_087, 51))
		assertEquals("1 kt: explodes in 180 s, reach 512 blocks", BlastMath.countdownText(1_000_000, 180))

		val center = doubleArrayOf(10.3, 70.0, -4.6)
		val radius = 23.0
		val dug = HashSet<Int2>()
		var from = 0.0
		var rings = 0
		while (from < radius) {
			val to = BlastMath.cappedRing(from, radius, 300.0)
			assertTrue(to > from)
			for (col in BlastMath.ringColumns(center, from, to)) {
				assertTrue(dug.add(col), "$col dug twice")
			}
			from = to
			rings++
		}
		assertTrue(rings > 3)
		assertEquals(BlastMath.ringColumns(center, 0.0, radius).toSet(), dug)
	}

	@Test
	fun craterRimHeatCoverAndScorch() {
		val (low, high) = assertNotNull(BlastMath.craterSpan(0.0, 40.0, 64.0, 0.5, -59))
		assertEquals(44, low)
		assertTrue(high >= 98)
		assertNull(BlastMath.craterSpan(50.0, 40.0, 64.0, 0.5, -59))
		assertEquals(-59, BlastMath.craterSpan(0.0, 1000.0, 64.0, 0.5, -59)!!.first)
		assertEquals(-59, BlastMath.craterFloor("minecraft:overworld"))

		assertEquals(0.0, BlastMath.rimPeak(8.0))
		assertTrue(BlastMath.rimPeak(9.0) < 0.5)
		assertEquals(0.0, BlastMath.rimHeight(35.0, 40.0, 44.0, 56.0, 4.0))
		assertTrue(abs(BlastMath.rimHeight(44.0, 40.0, 44.0, 56.0, 4.0) - 4.0) < 1e-12)

		assertEquals("minecraft:glass", BlastMath.baked("minecraft:sand"))
		assertEquals("minecraft:blackstone", BlastMath.baked("minecraft:stone"))
		assertEquals("minecraft:coarse_dirt", BlastMath.baked("minecraft:grass_block"))
		assertEquals("minecraft:terracotta", BlastMath.baked("minecraft:clay"))
		assertNull(BlastMath.baked("minecraft:oak_leaves"))
		assertEquals("minecraft:oak_log", BlastMath.baked("minecraft:oak_log"))

		assertEquals(60, BlastMath.slumpTicks(0.0))
		assertEquals(600, BlastMath.slumpTicks(10_000.0))

		assertEquals(Cover.breaks(BlastConstants.FRAGILE), BlastMath.coverOf("minecraft:oak_leaves"))
		assertEquals(Cover.breaks(BlastConstants.WOOD), BlastMath.coverOf("minecraft:oak_planks"))
		assertEquals(Cover.breaks(BlastConstants.SOIL), BlastMath.coverOf("minecraft:grass_block"))
		assertEquals(Cover.breaks(BlastConstants.MASONRY), BlastMath.coverOf("minecraft:cobblestone"))
		assertEquals(Cover.HARD, BlastMath.coverOf("minecraft:chest"))
		assertEquals(Cover.FLUID, BlastMath.coverOf("minecraft:water"))
		assertEquals(Cover.AIR, BlastMath.coverOf("minecraft:cave_air"))
		assertFalse(BlastMath.mayFly("minecraft:oak_door"))
		assertTrue(BlastMath.mayFly("minecraft:oak_log"))

		val world = TestWorld.flat("minecraft:grass_block")
		world.blocks[Int3(1, 64, 0)] = "minecraft:tall_grass"
		world.blocks[Int3(1, 65, 0)] = "minecraft:tall_grass"
		val grown = BlastMath.scorchTarget(1, 0, 68, 58, world.look())
		assertEquals(listOf(Int3(1, 65, 0), Int3(1, 64, 0)), grown.plants)
		assertEquals(Int3(1, 63, 0) to "minecraft:coarse_dirt", grown.soil)
	}

	@Test
	fun trailAndSameMassAndHoldArea() {
		val trail = Trail(0.0, 70.0, 0.0, 0.5, 0.6, 0.0, 0)
		trail.advance()
		assertEquals(1, trail.age)
		assertTrue(abs(trail.x - 0.5) < 1e-12 && abs(trail.y - 70.56) < 1e-12)
		assertTrue(abs(trail.vx - 0.49) < 1e-12 && abs(trail.vy - 0.5488) < 1e-12)

		val cells = (0..4).map { Int3(it, 64, 0) }.toSet()
		assertTrue(BlastMath.sameMass(cells, Int3(4, 64, 0), Int3(-1, 64, 0)))
		assertTrue(BlastMath.sameMass(cells, Int3(0, 64, 0), Int3(6, 64, 0)))
		assertFalse(BlastMath.sameMass(cells, Int3(0, 64, 0), Int3(7, 64, 0)))

		val cube = buildList {
			for (x in 990..1010) for (y in 64..84) for (z in -1010..-990) add(Int3(x, y, z))
		}
		val chunks = BlastMath.holdArea(Int3(1000, 85, -1000), cube, cube.size.toLong())
		val own = Int2(1000 shr 4, -1000 shr 4)
		assertTrue(chunks.contains(own))
		assertEquals(chunks.toSet().size, chunks.size)
		assertTrue(chunks.contains(Int2(own.x + BlastConstants.DEFAULT_HOLD_CHUNKS, own.z)))
		assertFalse(chunks.contains(Int2(own.x + BlastConstants.DEFAULT_HOLD_CHUNKS + 1, own.z)))
	}

	@Test
	fun debrisFilterAndVelocityScaling() {
		// Non-big explosions (yield <= BIG_YIELD) never throw falling debris
		for (roll in 0uL until 100uL) {
			assertFalse(BlastMath.shouldThrowDebris(1.0f, roll, 15))
			assertFalse(BlastMath.shouldThrowDebris(BlastConstants.BIG_YIELD, roll, 100))
		}
		// Big explosions respect debrisPercent and default 5%
		var passes = 0
		for (roll in 0uL until 100uL) {
			if (BlastMath.shouldThrowDebris(10.0f, roll)) passes++
		}
		assertEquals(5, passes)
		assertFalse(BlastMath.shouldThrowDebris(10.0f, 0uL, 0))

		// debrisVelocity scales with cbrt(yield), saturates, and stays within maxThrowSpeed
		val center = doubleArrayOf(0.5, 64.0, 0.5)
		val pos = Int3(3, 64, 0)
		val v4 = BlastMath.debrisVelocity(center, pos, 6.0, 7uL, 4.0f)
		val v100 = BlastMath.debrisVelocity(center, pos, 20.0, 7uL, 100.0f)
		val v1m = BlastMath.debrisVelocity(center, pos, 200.0, 7uL, 1_000_000.0f)
		val v10m = BlastMath.debrisVelocity(center, pos, 200.0, 7uL, 10_000_000.0f)
		assertTrue(v100[0] > v4[0])
		assertTrue(v1m[0] <= 1.6 && abs(v1m[0] - v10m[0]) < 1e-6)
		for (v in listOf(v4, v100, v1m)) {
			assertTrue(v.all { it.isFinite() && abs(it) <= 1.6 + 1e-9 })
		}
	}

	@Test
	fun shockwaveTerrainLiftReachAndFrontTracking() {
		assertEquals(4.0f, BlastConstants.LIFT_YIELD)
		assertEquals(0.0, BlastMath.liftsTo(1.0f, BlastMath.visualSize(1.0f)))
		assertEquals(0.0, BlastMath.liftsTo(3.9f, BlastMath.visualSize(3.9f)))

		val expectations = listOf(
			4.0f to (14.0 to 10.2),
			8.0f to (19.0 to 14.5),
			16.0f to (25.3 to 20.0),
			64.0f to (43.5 to 36.0),
		)
		for ((y, expected) in expectations) {
			val size = BlastMath.visualSize(y)
			val fragile = BlastMath.pushReach(y, size, BlastConstants.DEFAULT_BREAKS_AT[BlastConstants.FRAGILE])
			val wood = BlastMath.pushReach(y, size, BlastConstants.DEFAULT_BREAKS_AT[BlastConstants.WOOD])
			assertTrue(abs(fragile - expected.first) < 0.5, "yield=$y fragile=$fragile vs ${expected.first}")
			assertTrue(abs(wood - expected.second) < 0.5, "yield=$y wood=$wood vs ${expected.second}")
			assertEquals(fragile, BlastMath.liftsTo(y, size), 1e-6)

			// Verify lift wave keeps up cleanly with shockwave front at small yields without lagging
			val radius = BlastMath.craterRadius(y)
			val speed = BlastMath.shockSpeed(size).toDouble()
			var lifted = 0.0
			var ticks = 0
			while (lifted < fragile && ticks < 40) {
				ticks++
				val front = speed * ticks / 20.0
				val from = max(lifted, radius * 0.9)
				val to = BlastMath.cappedRing(from, min(front, fragile), BlastConstants.LIFT_PER_TICK)
				lifted = to
			}
			assertTrue(ticks <= 12, "yield=$y should finish lift swiftly, took $ticks ticks")
		}
	}

	@Test
	fun foliageIsShreddedNotThrown() {
		for (plant in listOf(
			"minecraft:oak_leaves", "minecraft:cherry_leaves", "minecraft:short_grass", "minecraft:tall_grass",
			"minecraft:fern", "minecraft:poppy", "minecraft:red_tulip", "minecraft:oak_sapling", "minecraft:vine",
		)) {
			assertTrue(BlastMath.isFoliage(plant), "$plant should be foliage")
		}
		for (solid in listOf(
			"minecraft:grass_block", "minecraft:dirt", "minecraft:oak_planks", "minecraft:oak_log",
			"minecraft:glass", "minecraft:hay_block", "minecraft:snow_block",
		)) {
			assertFalse(BlastMath.isFoliage(solid), "$solid should not be foliage")
		}
	}

	@Test
	fun buriedDetectionLightBlocksAndGroundIntegrity() {
		// Light blocks vs heavy blocks
		for (light in listOf(
			"minecraft:oak_leaves", "minecraft:glass", "minecraft:white_wool",
			"minecraft:hay_block", "minecraft:oak_planks", "minecraft:spruce_stairs", "minecraft:snow_block"
		)) {
			assertTrue(BlastMath.isLightBlock(light), "$light should be light")
		}
		for (heavy in listOf(
			"minecraft:dirt", "minecraft:grass_block", "minecraft:sand", "minecraft:stone",
			"minecraft:cobblestone", "minecraft:oak_log", "minecraft:bricks", "minecraft:tnt"
		)) {
			assertFalse(BlastMath.isLightBlock(heavy), "$heavy should NOT be light")
		}

		// Surface vs buried detection
		val openSky = TestWorld.flat("minecraft:grass_block")
		assertFalse(BlastMath.isBuriedBlast(Int3(0, 64, 0), 64, openSky.look()))

		val underLeaves = TestWorld.flat("minecraft:grass_block")
		for (dx in -1..1) for (dz in -1..1) {
			underLeaves.blocks[Int3(dx, 65, dz)] = "minecraft:oak_leaves"
		}
		assertFalse(BlastMath.isBuriedBlast(Int3(0, 64, 0), 64, underLeaves.look()))

		val buriedPit = TestWorld.flat("minecraft:grass_block")
		for (dx in -1..1) for (dz in -1..1) {
			buriedPit.blocks[Int3(dx, 63, dz)] = "minecraft:dirt"
		}
		assertTrue(BlastMath.isBuriedBlast(Int3(0, 62, 0), 62, buriedPit.look()))

		// tornOff preserves soil on surface blasts, tears soil on buried blasts
		val stack = listOf(
			Cover.breaks(BlastConstants.SOIL),
			Cover.breaks(BlastConstants.WOOD),
			Cover.breaks(BlastConstants.FRAGILE),
		)
		val surf = BlastMath.tornOff(stack, base = 65, push = 20.0, buried = false)
		assertEquals(63 to 64, surf)
		val underground = BlastMath.tornOff(stack, base = 65, push = 20.0, buried = true)
		assertEquals(62 to 64, underground)
	}

	@Test
	fun ringColumnsMatchesBruteForceExactly() {
		fun bruteForce(center: DoubleArray, from: Double, to: Double): List<Int2> {
			val out = mutableListOf<Int2>()
			if (to <= from) return out
			val cx = center[0]
			val cz = center[2]
			val x0 = kotlin.math.floor(cx - to).toInt()
			val x1 = kotlin.math.ceil(cx + to).toInt()
			for (x in x0..x1) {
				val dx = x.toDouble() + 0.5 - cx
				val outer = to * to - dx * dx
				if (outer < 0.0) continue
				val root = kotlin.math.sqrt(outer)
				val z0 = kotlin.math.floor(cz - root - 1.0).toInt()
				val z1 = kotlin.math.ceil(cz + root + 1.0).toInt()
				for (z in z0..z1) {
					val dz = z.toDouble() + 0.5 - cz
					val r2 = dx * dx + dz * dz
					if (r2 <= to * to && (r2 > from * from || (from == 0.0 && r2 == 0.0))) {
						out.add(Int2(x, z))
					}
				}
			}
			return out
		}

		val centers = listOf(
			doubleArrayOf(0.5, 64.0, 0.5),
			doubleArrayOf(-12.37, 80.0, 41.89),
		)
		val rings = listOf(0.0 to 10.0, 5.5 to 12.3, 80.0 to 85.0, 180.0 to 183.5)
		for (c in centers) {
			for ((f, t) in rings) {
				assertEquals(bruteForce(c, f, t), BlastMath.ringColumns(c, f, t), "Mismatch for ring $f..$t")
			}
		}
	}

	@Test
	fun windowsShatterOutToTheEndOfTheShockRange() {
		val range = BlastMath.shockRange(BlastMath.visualSize(1000.0f)).toDouble()
		assertEquals(1.0, BlastMath.glassShatterChance(0.0, range))
		assertEquals(1.0, BlastMath.glassShatterChance(range * 0.6, range))
		assertEquals(BlastConstants.GLASS_EDGE_CHANCE, BlastMath.glassShatterChance(range, range), 1e-9)
		assertEquals(0.0, BlastMath.glassShatterChance(range + 0.01, range))
		val mid = BlastMath.glassShatterChance(range * 0.8, range)
		assertTrue(mid < 1.0 && mid > BlastConstants.GLASS_EDGE_CHANCE)

		// Near the edge roughly the edge chance of windows break, and the roll is fixed per block and blast.
		var broke = 0
		for (i in 0 until 4000) {
			val pos = Int3(i * 7, 64 + i % 13, -i * 3)
			val a = BlastMath.glassShatters(pos, 0.37f, range, range)
			assertEquals(a, BlastMath.glassShatters(pos, 0.37f, range, range))
			if (a) broke++
		}
		assertTrue(abs(broke / 4000.0 - BlastConstants.GLASS_EDGE_CHANCE) < 0.04, "edge share was ${broke / 4000.0}")
		assertTrue(BlastMath.glassShatters(Int3(1, 2, 3), 0.37f, range * 0.5, range))
		assertFalse(BlastMath.glassShatters(Int3(1, 2, 3), 0.37f, range * 1.01, range))
	}

	@Test
	fun windowGlassMatchesGlassBlocksAndPanes() {
		for (p in listOf("glass", "glass_pane", "tinted_glass", "red_stained_glass", "light_blue_stained_glass_pane")) {
			assertTrue(BlastMath.isWindowGlass(p), p)
		}
		for (p in listOf("glass_bottle", "glassware_block", "stone", "spyglass_stand")) {
			assertFalse(BlastMath.isWindowGlass(p), p)
		}
	}

	@Test
	fun craterRadiusMatchesPreRealisticFormulaWithCap() {
		val t = Tuning()
		// Same as 0.1.3 / pre-427b1cd: radius = 4.5 * cbrt(Y), no floor; capped by CRATER_MAX_RADIUS (250).
		assertEquals(4.5, BlastConstants.CRATER)
		assertEquals(0.0, BlastMath.craterRadius(0.0f, t))
		assertEquals(4.5 * kotlin.math.cbrt(0.4), BlastMath.craterRadius(0.4f, t), 1e-6)
		for (y in listOf(1.0f, 4.0f, 1_000.0f, 11_000.0f)) {
			assertEquals(4.5 * kotlin.math.cbrt(y.toDouble()), BlastMath.craterRadius(y, t), 1e-9, "Y=$y")
		}
		assertEquals(4.5, BlastMath.craterRadius(1.0f, t), 1e-9)
		assertEquals(45.0, BlastMath.craterRadius(1_000.0f, t), 1e-9)
		assertTrue(BlastMath.craterRadius(11_000.0f, t) in 100.0..100.2, "11k crater=${BlastMath.craterRadius(11_000.0f, t)}")
		// Thermobaric keeps its 0.6x crater relative to standard.
		assertEquals(0.6 * 45.0, BlastMath.craterRadius(1_000.0f, t, BlastProfile.THERMOBARIC), 1e-9)
	}

	@Test
	fun ivyMikeCraterHitsTheCapAndOtherReachesStayCapped() {
		val t = Tuning()
		val ivy = OrdnanceSpec.MOAB_BASE_YIELD
		val size = BlastMath.visualSize(ivy, t)
		assertEquals(BlastConstants.DEFAULT_CRATER_MAX_RADIUS.toDouble(), BlastMath.craterRadius(ivy, t), 1e-6)
		assertEquals(250.0, BlastMath.craterRadius(ivy, t, BlastProfile.THERMOBARIC), 1e-6)
		assertEquals(512.0, BlastMath.destructionShockRange(ivy, size, OrdnanceSpec.MOAB_SHOCK, t), 1e-6)
		assertEquals(250.0 * BlastConstants.RIM_REACH, BlastMath.rimReach(ivy, t), 1e-6)
		assertEquals(250.0 * 1.7, BlastMath.scorchEnd(ivy, t), 1e-6)
		assertEquals(512.0, BlastMath.liftsTo(ivy, size, t), 1e-6)
		// The thermal pulse of a nuke sets fires out to the destruction cap.
		assertEquals(512.0, BlastMath.firesTo(ivy, size, t), 1e-6)
		assertEquals(512.0, BlastMath.glassRange(ivy, size, OrdnanceSpec.MOAB_SHOCK, t), 1e-6)
		assertEquals(1500.0f, BlastMath.shockRange(size), 1e-3f)
		assertEquals(0.0, BlastMath.rimPeak(1.0))
	}

	@Test
	fun fireReachIsZeroForStandardAndPositiveForThermobaric() {
		val t = Tuning()
		for (y in listOf(16.0f, 1_000.0f, 9_500.0f, 999_000.0f)) {
			val size = BlastMath.visualSize(y, t)
			assertEquals(0.0, BlastMath.fireReach(y, size, t, BlastProfile.STANDARD), "Y=$y")
			assertEquals(0.0, BlastMath.firesTo(y, size, t, BlastProfile.STANDARD), "Y=$y")
			assertTrue(BlastMath.fireReach(y, size, t, BlastProfile.THERMOBARIC) > 0.0, "Y=$y")
			assertTrue(BlastMath.firesTo(y, size, t, BlastProfile.THERMOBARIC) > 0.0, "Y=$y")
		}
		// FIRE=false turns the Trocano fires off too.
		val noFire = t.copy(fire = false)
		val size = BlastMath.visualSize(9_500.0f, noFire)
		assertEquals(0.0, BlastMath.firesTo(9_500.0f, size, noFire, BlastProfile.THERMOBARIC))
		assertFalse(ThermobaricProfile.setsFire(BlastProfile.STANDARD))
		assertTrue(ThermobaricProfile.setsFire(BlastProfile.THERMOBARIC))
	}

	@Test
	fun thermalPulseSetsFiresFromOneKiloton() {
		val t = Tuning()
		assertFalse(BlastMath.setsFire(t.thermalPulseYield * 0.99f, t))
		for (y in listOf(t.thermalPulseYield, OrdnanceSpec.MOAB_BASE_YIELD)) {
			val size = BlastMath.visualSize(y, t)
			assertTrue(BlastMath.firesTo(y, size, t, BlastProfile.STANDARD) > 0.0, "Y=$y")
		}
		val off = t.copy(fire = false)
		assertEquals(0.0, BlastMath.firesTo(OrdnanceSpec.MOAB_BASE_YIELD, BlastMath.visualSize(OrdnanceSpec.MOAB_BASE_YIELD, off), off))
	}

	@Test
	fun hopkinsonCranzShockDamageCurveAndZeroOverflowAtMaxYield() {
		val y = 1000.0f
		val cbrtY = 10.0
		val size = BlastMath.visualSize(y)
		val range = BlastMath.destructionShockRange(y, size)
		assertEquals(20.0f, BlastMath.shockDamage(2.9 * cbrtY, y, range), 1e-3f)
		assertEquals(0.5f, BlastMath.shockDamage(16.0 * cbrtY, y, range), 0.05f)
		assertEquals(0.0f, BlastMath.shockDamage(range + 0.1, y, range))
		assertEquals(1000.0f, BlastMath.shockDamage(0.0, y, range))

		assertEquals(20.0f, BlastMath.shockEffect(2.9 * cbrtY, y, size)!!.first, 1e-3f)
		assertEquals(1000.0f, BlastMath.shockEffect(0.0, y, size)!!.first)
		assertNull(BlastMath.shockEffect(range + 0.1, y, size))

		// No overflow at MAX_YIELD across fuseTicks, DetonatorGpsMath, and /tnt radius math
		val fuse = BlastMath.fuseTicks(BlastConstants.MAX_YIELD)
		assertTrue(fuse in BlastConstants.FUSE_TICKS..Short.MAX_VALUE.toInt())

		val links = DetonatorLinks()
		links.toggle("minecraft:overworld", Int3(0, 64, 0), BlastConstants.COMMAND_MAX_YIELD)
		val assessment = DetonatorGpsMath.assessDanger(links, "minecraft:overworld", 400.5, 64.5, 0.5)
		// Float yields carry MAX_YIELD (5.0e10f) as 49,999,998,976 kg, so allow 1 Mt of slack here.
		assertTrue(kotlin.math.abs(BlastConstants.COMMAND_MAX_YIELD - assessment.combinedYield) <= 1_000_000L)
		assertTrue(assessment.estimatedDamage.isFinite() && assessment.estimatedDamage >= 1000.0f)
		assertTrue(assessment.extraDistForCaution.isFinite() && assessment.extraDistForSafe.isFinite())

		val tntRadius = 4.0f * kotlin.math.cbrt(BlastConstants.COMMAND_MAX_YIELD.toDouble()).toFloat()
		assertTrue(tntRadius.isFinite() && tntRadius > 10_000.0f)
	}

	@Test
	fun legacyTsunamiCraterKeepsZeroPointOneThreeGeometry() {
		// The tsunami uses the uncapped crater scale (4.5 * cbrt(Y)), unaffected by CRATER_MAX_RADIUS.
		assertEquals(0.0, BlastMath.legacyTsunamiCraterRadius(0.0f))
		for (y in listOf(1.0f, 64.0f, 1_000.0f, 1_000_000.0f)) {
			assertEquals(4.5 * kotlin.math.cbrt(y.toDouble()), BlastMath.legacyTsunamiCraterRadius(y), 1e-9)
		}
		assertEquals(45.0, BlastMath.legacyTsunamiCraterRadius(1000.0f), 1e-9)
		// Megaton nukes are capped, or the wave ring sits ~11 km out and stalls the server.
		assertEquals(512.0, BlastMath.legacyTsunamiCraterRadius(1.5e10f), 1e-9)
		// The client's absolute visual cap is VISUAL_MAX_RADIUS 4000 converted to a shock size.
		assertEquals(4000.0f / BlastMath.SHOCK_RANGE_FACTOR, BlastMath.absoluteMaxVisualSize(), 1e-4f)
	}

	@Test
	fun fuseTicksCapAtDestructionRadius() {
		// Reach is capped by DESTRUCTION_MAX_RADIUS (512), so every yield above the Ivy Mike gets the same fuse.
		val capped = BlastConstants.FUSE_TICKS +
			(BlastConstants.DEFAULT_DESTRUCTION_MAX_RADIUS - BlastMath.shockRange(BlastConstants.BASE_SIZE).toDouble()) /
			BlastConstants.DEFAULT_ESCAPE_SPEED.toDouble() * 20.0
		assertEquals(capped, BlastMath.fuseTicks(1.04e10f).toDouble(), 1.0)
		assertEquals(BlastMath.fuseTicks(1.04e10f), BlastMath.fuseTicks(5.0e10f))
	}

	@Test
	fun formatYieldScalesAcrossUnits() {
		assertEquals("0 kg", BlastMath.formatYield(0.0))
		assertEquals("850 kg", BlastMath.formatYield(850L))
		assertEquals("11 t", BlastMath.formatYield(11_000L))
		assertEquals("15 kt", BlastMath.formatYield(15_000_000L))
		assertEquals("10.4 Mt", BlastMath.formatYield(1.04e10f))
	}

	@Test
	fun `modded blocks get a tier from their blast resistance`() {
		assertEquals(Cover.breaks(BlastConstants.FRAGILE), BlastMath.coverByResistance(0.3f))
		assertEquals(Cover.breaks(BlastConstants.WOOD), BlastMath.coverByResistance(3.0f))
		assertEquals(Cover.breaks(BlastConstants.MASONRY), BlastMath.coverByResistance(6.0f))
		assertEquals(Cover.HARD, BlastMath.coverByResistance(1200.0f))
		assertEquals(Cover.HARD, BlastMath.coverByResistance(Float.NaN))
	}
}
