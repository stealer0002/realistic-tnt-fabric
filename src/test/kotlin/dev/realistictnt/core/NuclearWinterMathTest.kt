package dev.realistictnt.core

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import kotlin.math.hypot
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NuclearWinterMathTest {
	@AfterEach
	fun reset() {
		BlastConfig.setForTest(BlastConfig.DEFAULTS)
	}

	@Test
	fun smallBlastsDoNotLinger() {
		assertEquals(0.0f, NuclearWinterMath.lingerSecs(BlastMath.visualSize(10.0f)))
		assertEquals(BlastMath.lifeSecs(10.0f), NuclearWinterMath.cloudLifeSecs(10.0f))
	}

	@Test
	fun mushroomCloudsLastMinutesAndBiggerOnesLonger() {
		val full = BlastMath.visualSize(BlastConstants.MUSHROOM_FULL_YIELD)
		val huge = BlastMath.visualSize(1.0e8f)
		val fullLife = NuclearWinterMath.cloudLifeSecs(full)
		val hugeLife = NuclearWinterMath.cloudLifeSecs(huge)
		assertTrue(fullLife >= 120.0f, "a full mushroom should stay for minutes, got $fullLife s")
		assertTrue(hugeLife > fullLife, "bigger clouds linger longer ($hugeLife vs $fullLife)")
		assertTrue(hugeLife <= BlastMath.lifeSecs(huge) + BlastConstants.CLOUD_LINGER_SECS * 1.6f + 1e-3f)
	}

	@Test
	fun lingerCanBeTurnedOff() {
		BlastConfig.setForTest(BlastConfig.DEFAULTS.copy(cloudLingerSecs = 0.0f))
		val full = BlastMath.visualSize(BlastConstants.MUSHROOM_FULL_YIELD)
		assertEquals(0.0f, NuclearWinterMath.lingerSecs(full))
	}

	@Test
	fun windStaysInRangeAndTurns() {
		var minSpeed = Double.MAX_VALUE
		var maxSpeed = 0.0
		val angles = HashSet<Int>()
		for (tick in 0 until 24000 * 4 step 600) {
			val w = NuclearWinterMath.windAt(tick.toDouble())
			val speed = hypot(w[0], w[1])
			minSpeed = minOf(minSpeed, speed)
			maxSpeed = maxOf(maxSpeed, speed)
			angles.add(((Math.toDegrees(kotlin.math.atan2(w[1], w[0])) + 360.0) / 45.0).toInt() % 8)
		}
		assertTrue(minSpeed >= NuclearWinterMath.WIND_MIN_SPEED - 1e-9)
		assertTrue(maxSpeed <= NuclearWinterMath.WIND_MAX_SPEED + 1e-9)
		assertTrue(angles.size >= 4, "the wind should turn over a few days, saw ${angles.size} octants")
		val calm = hypot(NuclearWinterMath.windAt(1000.0)[0], NuclearWinterMath.windAt(1000.0)[1])
		val storm = NuclearWinterMath.windAt(1000.0, rain = 1.0f, thunder = 1.0f)
		assertTrue(hypot(storm[0], storm[1]) > calm * 2.0)
	}

	@Test
	fun windOnlyPushesTheRisenCap() {
		assertEquals(0.0f, NuclearWinterMath.windExposure(0.5f))
		assertEquals(1.0f, NuclearWinterMath.windExposure(12.0f))
		assertTrue(NuclearWinterMath.windExposure(5.0f) in 0.1f..0.9f)
	}

	@Test
	fun sootComesFromBurntBlocksNotYield() {
		assertEquals(0.0f, NuclearWinterMath.sootDose(0))
		val village = NuclearWinterMath.sootDose(500)
		val forest = NuclearWinterMath.sootDose(BlastConstants.WINTER_SOOT_BLOCKS.toInt())
		assertTrue(village < NuclearWinterMath.VISIBLE, "a burnt village barely shows ($village)")
		assertEquals(0.632f, forest, 0.01f)
		assertTrue(NuclearWinterMath.sootDose(1_000_000) in forest..1.0f)
		// Burning in steps adds up to the same sky as burning all at once.
		val half = NuclearWinterMath.sootDose(BlastConstants.WINTER_SOOT_BLOCKS.toInt() / 2)
		assertEquals(forest, NuclearWinterMath.combine(half, half), 1e-4f)
		BlastConfig.setForTest(BlastConfig.DEFAULTS.copy(nuclearWinter = false))
		assertEquals(0.0f, NuclearWinterMath.sootDose(1_000_000))
	}

	@Test
	fun sootRisesOverMinutesThenFadesOverDays() {
		var state = floatArrayOf(0.0f, 0.8f)
		state = NuclearWinterMath.step(state[0], state[1], 20, 3.0f)
		assertTrue(state[0] < 0.05f, "one second in, the sky is still clear (${state[0]})")
		repeat(6000 / 20) { state = NuclearWinterMath.step(state[0], state[1], 20, 3.0f) }
		assertTrue(state[0] > 0.6f, "five minutes in, most of the soot is up (${state[0]})")
		val peak = state[0] + state[1]
		repeat((24000 * 3) / 200) { state = NuclearWinterMath.step(state[0], state[1], 200, 3.0f) }
		assertEquals(peak * 0.5f, state[0], 0.05f)
	}

	@Test
	fun combineSaturates() {
		assertEquals(0.75f, NuclearWinterMath.combine(0.5f, 0.5f), 1e-6f)
		assertTrue(NuclearWinterMath.combine(0.99f, 0.99f) <= 1.0f)
	}

	@Test
	fun effectsScaleWithIntensity() {
		assertEquals(0, NuclearWinterMath.frostColumns(0.05f))
		assertTrue(NuclearWinterMath.frostColumns(0.9f) > NuclearWinterMath.frostColumns(0.2f))
		assertEquals(0.0f, NuclearWinterMath.chillPerTick(0.1f))
		assertEquals(8.0f, NuclearWinterMath.chillPerTick(1.0f), 1e-6f)
		assertEquals(8, NuclearWinterMath.maxSnowLayers(1.0f))
		assertEquals(0.0f, NuclearWinterMath.diebackChance(0.1f))
		assertEquals(1.0f, NuclearWinterMath.diebackChance(1.0f), 1e-6f)
		assertTrue(NuclearWinterMath.sunlight(1.0f) < NuclearWinterMath.sunlight(0.0f))
	}

	@Test
	fun darkestWinterKillsTheUnprepared() {
		val bare = NuclearWinterMath.frostbitePerSecond(1.0f, 0, warm = false)
		assertTrue(20.0f / bare < 60.0f, "a bare player dies in under a minute (${20.0f / bare} s)")
		assertTrue(NuclearWinterMath.frostbitePerSecond(1.0f, 4, warm = false) in 0.01f..bare * 0.3f)
		assertEquals(0.0f, NuclearWinterMath.frostbitePerSecond(1.0f, 0, warm = true))
		assertEquals(0.0f, NuclearWinterMath.frostbitePerSecond(0.1f, 0, warm = false))
		assertTrue(NuclearWinterMath.hungerPerSecond(1.0f) > NuclearWinterMath.hungerPerSecond(0.3f))
		assertTrue(NuclearWinterMath.sunlight(1.0f) < 0.1f)
	}

	@Test
	fun configParsesWinterKeys() {
		val warnings = mutableListOf<String>()
		val config = BlastConfig.parse(
			"CLOUD_LINGER_SECS = 600\nNUCLEAR_WINTER = false\nWINTER_SOOT_BLOCKS = 5000\n" +
				"WINTER_HALF_LIFE_DAYS = 10\nWINTER_FREEZE = false\nCLOUD_LINGER_SECS = 5000\n"
		) { warnings += it }
		assertEquals(600.0f, config.cloudLingerSecs)
		assertFalse(config.nuclearWinter)
		assertEquals(5000.0f, config.winterSootBlocks)
		assertEquals(10.0f, config.winterHalfLifeDays)
		assertFalse(config.winterFreeze)
		assertEquals(1, warnings.size)
	}
}
