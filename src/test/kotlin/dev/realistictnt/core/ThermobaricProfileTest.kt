package dev.realistictnt.core

import org.junit.jupiter.api.Test
import kotlin.math.cbrt
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ThermobaricProfileTest {
	@Test
	fun constantsAndScaleHelpersMatchSpec() {
		assertEquals(1.4, ThermobaricProfile.PUSH_MULTIPLIER)
		assertEquals(1.5f, ThermobaricProfile.FIREBALL_SIZE_MULTIPLIER)
		assertEquals(1.5f, ThermobaricProfile.FIREBALL_DURATION_MULTIPLIER)
		assertEquals(1.3, ThermobaricProfile.FIRE_REACH_MULTIPLIER)
		assertEquals(0.6, ThermobaricProfile.CRATER_MULTIPLIER)
		assertEquals(0.25, ThermobaricProfile.SUCTION_PUSH_RATIO)
		assertEquals(20, ThermobaricProfile.SUCTION_DURATION_TICKS)
		assertEquals(1.5f, ThermobaricProfile.ENCLOSED_DAMAGE_MULTIPLIER)
		assertEquals(6, ThermobaricProfile.ENCLOSED_CHECK_RADIUS)
		assertEquals(3, ThermobaricProfile.ENCLOSED_MIN_WALLS)

		assertEquals(1.0, ThermobaricProfile.craterScale(BlastProfile.STANDARD))
		assertEquals(0.6, ThermobaricProfile.craterScale(BlastProfile.THERMOBARIC))
		assertEquals(1.0, ThermobaricProfile.pushScale(BlastProfile.STANDARD))
		assertEquals(1.4, ThermobaricProfile.pushScale(BlastProfile.THERMOBARIC))
		assertEquals(1.0, ThermobaricProfile.fireReachScale(BlastProfile.STANDARD))
		assertEquals(1.3, ThermobaricProfile.fireReachScale(BlastProfile.THERMOBARIC))
	}

	@Test
	fun craterPushFireAndDebrisApplyThermobaricMultipliers() {
		val tuning = Tuning()
		val yieldTnt = 9_500.0f
		val size = BlastMath.visualSize(yieldTnt, tuning)

		// Crater radius: 0.6x of standard above the floor.
		val stdCrater = BlastMath.craterRadius(yieldTnt, tuning, BlastProfile.STANDARD)
		val thermCrater = BlastMath.craterRadius(yieldTnt, tuning, BlastProfile.THERMOBARIC)
		assertEquals(stdCrater * 0.6, thermCrater, 1e-9)

		// Shockwave push: 1.4x of standard (before 3.9 cap).
		val dist = 120.0
		val stdEffect = assertNotNull(BlastMath.shockEffect(dist, yieldTnt, size, tuning, BlastProfile.STANDARD))
		val thermEffect = assertNotNull(BlastMath.shockEffect(dist, yieldTnt, size, tuning, BlastProfile.THERMOBARIC))
		assertEquals(stdEffect.first, thermEffect.first, 1e-6f)
		assertEquals(stdEffect.second * 1.4, thermEffect.second, 1e-9)

		// Debris throw velocity: 1.4x scale (before maxThrowSpeed clamp).
		val center = doubleArrayOf(0.5, 64.0, 0.5)
		val pos = Int3(3, 64, 0)
		val stdVel = BlastMath.debrisVelocity(center, pos, 20.0, 7uL, 100.0f, maxSpeed = 10.0, profile = BlastProfile.STANDARD)
		val thermVel = BlastMath.debrisVelocity(center, pos, 20.0, 7uL, 100.0f, maxSpeed = 10.0, profile = BlastProfile.THERMOBARIC)
		assertEquals(stdVel[0] * 1.4, thermVel[0], 1e-9)
		assertEquals(stdVel[2] * 1.4, thermVel[2], 1e-9)

		// Fire: only thermobaric blasts set fires, with 1.3x the base reach (capped by DESTRUCTION_MAX_RADIUS).
		assertEquals(0.0, BlastMath.fireReach(yieldTnt, size, tuning, BlastProfile.STANDARD))
		val wood = BlastMath.pushReach(yieldTnt, size, tuning.breaksAt[BlastConstants.WOOD], tuning)
		val base = kotlin.math.max(thermCrater * BlastConstants.FIRE_REACH, wood * 1.3)
		val thermFire = BlastMath.fireReach(yieldTnt, size, tuning, BlastProfile.THERMOBARIC)
		assertEquals(kotlin.math.min(base * 1.3, tuning.destructionMaxRadius.toDouble()), thermFire, 1e-9)
		assertTrue(thermFire > 0.0)
	}

	@Test
	fun shockRangeAndPushReachMatchStandardProfile() {
		val tuning = Tuning()
		val yieldTnt = 9_500.0f
		val size = BlastMath.visualSize(yieldTnt, tuning)
		val expectedShockRange = 18.0 * cbrt(yieldTnt.toDouble())
		assertEquals(expectedShockRange, BlastMath.shockRange(size).toDouble(), 1e-2)
		assertEquals(expectedShockRange, BlastMath.destructionShockRange(yieldTnt, size, ShockProfile.STANDARD, tuning), 1e-2)

		// Shock effect cuts off at the exact same range for STANDARD and THERMOBARIC.
		assertNotNull(BlastMath.shockEffect(expectedShockRange - 0.5, yieldTnt, size, tuning, BlastProfile.STANDARD))
		assertNotNull(BlastMath.shockEffect(expectedShockRange - 0.5, yieldTnt, size, tuning, BlastProfile.THERMOBARIC))
		assertNull(BlastMath.shockEffect(expectedShockRange + 0.5, yieldTnt, size, tuning, BlastProfile.STANDARD))
		assertNull(BlastMath.shockEffect(expectedShockRange + 0.5, yieldTnt, size, tuning, BlastProfile.THERMOBARIC))

		// pushReach for every BREAKS_AT threshold is independent of thermobaric push boost (uses standard shock law).
		for (breaksAt in BlastConstants.DEFAULT_BREAKS_AT) {
			val r = BlastMath.pushReach(yieldTnt, size, breaksAt, tuning)
			assertTrue(r >= 0.0 && r <= tuning.destructionMaxRadius.toDouble())
		}
	}

	@Test
	fun enclosedDamageBonusAppliesOnlyWhenNotCoveredAndSuctionIsTwentyFivePercent() {
		val raw = 20.0f
		// Open-air: 1.0x for both profiles.
		assertEquals(20.0f, ThermobaricProfile.applyDamageModifiers(raw, covered = false, enclosed = false, BlastProfile.STANDARD))
		assertEquals(20.0f, ThermobaricProfile.applyDamageModifiers(raw, covered = false, enclosed = false, BlastProfile.THERMOBARIC))

		// Enclosed & NOT covered: 1.5x ONLY for THERMOBARIC.
		assertEquals(20.0f, ThermobaricProfile.applyDamageModifiers(raw, covered = false, enclosed = true, BlastProfile.STANDARD))
		assertEquals(30.0f, ThermobaricProfile.applyDamageModifiers(raw, covered = false, enclosed = true, BlastProfile.THERMOBARIC))

		// Covered: 0.25x ALWAYS wins over enclosed bonus!
		assertEquals(5.0f, ThermobaricProfile.applyDamageModifiers(raw, covered = true, enclosed = false, BlastProfile.THERMOBARIC))
		assertEquals(5.0f, ThermobaricProfile.applyDamageModifiers(raw, covered = true, enclosed = true, BlastProfile.THERMOBARIC))
		assertEquals(5.0f, ThermobaricProfile.applyDamageModifiers(raw, covered = true, enclosed = true, BlastProfile.STANDARD))

		// Suction strength: 25% of outward push over 20 ticks for THERMOBARIC, 0 for STANDARD.
		assertEquals(0.0, ThermobaricProfile.suctionStrength(2.0, BlastProfile.STANDARD))
		assertEquals(0.5, ThermobaricProfile.suctionStrength(2.0, BlastProfile.THERMOBARIC), 1e-9)
		assertEquals(0.0, ThermobaricProfile.suctionStrength(-1.0, BlastProfile.THERMOBARIC))
		assertEquals(0.0, ThermobaricProfile.suctionStrength(Double.NaN, BlastProfile.THERMOBARIC))

		// Shader meta.z bit 4.0f packs thermobaric flag cleanly alongside grounded (1.0f) and flashCovered (2.0f).
		val slots = ClientEffectMath.slotsRelative(
			listOf(
				ShownBlast(
					origin = doubleArrayOf(0.5, 64.0, 0.5),
					age = 0.5f,
					size = 12.0f,
					seed = 0.3f,
					grounded = true,
					flashCovered = false,
					thermobaric = true,
				)
			),
			0.0,
			0.0,
			0.0,
		)
		assertEquals(5.0f, slots[1][2])
	}

	@Test
	fun suctionStartsAfterDelayAndLastsTwentyTicks() {
		assertEquals(20, ThermobaricProfile.SUCTION_DURATION_TICKS)
		assertTrue(ThermobaricProfile.SUCTION_START_DELAY_TICKS in 6..10)
		assertEquals(
			ThermobaricProfile.SUCTION_START_DELAY_TICKS + ThermobaricProfile.SUCTION_DURATION_TICKS,
			ThermobaricProfile.SUCTION_TOTAL_TICKS,
		)
		val perTick = ThermobaricProfile.suctionPerTick(ThermobaricProfile.suctionStrength(2.0, BlastProfile.THERMOBARIC))
		assertEquals(0.5 / 20.0, perTick, 1e-12)
		assertEquals(0.0, ThermobaricProfile.suctionPerTick(Double.NaN))
		assertEquals(0.0, ThermobaricProfile.suctionPerTick(-1.0))

		// Simulate the per-tick countdown used by tickSuction.
		var ticksLeft = ThermobaricProfile.SUCTION_TOTAL_TICKS
		var firstActive = -1
		var active = 0
		var total = 0.0
		var tick = 0
		while (ticksLeft > 0) {
			val impulse = ThermobaricProfile.suctionImpulseAt(ticksLeft, perTick)
			if (impulse > 0.0) {
				if (firstActive < 0) firstActive = tick
				active++
				total += impulse
			}
			ticksLeft--
			tick++
		}
		assertEquals(ThermobaricProfile.SUCTION_START_DELAY_TICKS, firstActive)
		assertEquals(20, active)
		assertEquals(0.5, total, 1e-9)
		// Nothing applied on the very first tick (same tick as the push) or once expired.
		assertEquals(0.0, ThermobaricProfile.suctionImpulseAt(ThermobaricProfile.SUCTION_TOTAL_TICKS, perTick))
		assertEquals(0.0, ThermobaricProfile.suctionImpulseAt(0, perTick))
	}

	@Test
	fun fallingBlocksOnlyGetSuctionWhenLaunchedOutward() {
		val t = BlastProfile.THERMOBARIC
		assertTrue(ThermobaricProfile.fallingBlockGetsSuction(1.0, 0.8, t))
		assertFalse(ThermobaricProfile.fallingBlockGetsSuction(1.0, 0.0, t))
		assertFalse(ThermobaricProfile.fallingBlockGetsSuction(1.0, -0.5, t))
		assertFalse(ThermobaricProfile.fallingBlockGetsSuction(0.0, 0.8, t))
		assertFalse(ThermobaricProfile.fallingBlockGetsSuction(1.0, Double.NaN, t))
		assertFalse(ThermobaricProfile.fallingBlockGetsSuction(1.0, 0.8, BlastProfile.STANDARD))
	}

	@Test
	fun enclosedDecisionNeedsCeilingAndThreeWalls() {
		// Open field.
		assertFalse(ThermobaricProfile.isEnclosed(false, false, false, false, false))
		// Four walls but no roof (open courtyard).
		assertFalse(ThermobaricProfile.isEnclosed(false, true, true, true, true))
		// Roof only.
		assertFalse(ThermobaricProfile.isEnclosed(true, false, false, false, false))
		// Roof plus two walls (corridor) is not enough.
		assertFalse(ThermobaricProfile.isEnclosed(true, true, true, false, false))
		assertFalse(ThermobaricProfile.isEnclosed(true, false, false, true, true))
		// Roof plus any three walls (dead end) is enclosed.
		assertTrue(ThermobaricProfile.isEnclosed(true, true, true, true, false))
		assertTrue(ThermobaricProfile.isEnclosed(true, true, true, false, true))
		assertTrue(ThermobaricProfile.isEnclosed(true, true, false, true, true))
		assertTrue(ThermobaricProfile.isEnclosed(true, false, true, true, true))
		// Fully roofed room.
		assertTrue(ThermobaricProfile.isEnclosed(true, true, true, true, true))
	}

	@Test
	fun shaderFireballLiteralsMatchKotlinConstants() {
		val shader = java.io.File("src/client/resources/assets/realistic_tnt/shaders/post/shockwave.fsh")
		assertTrue(shader.exists(), "shader not found at ${shader.absolutePath}")
		val text = shader.readText()
		val re = Regex("""float\s+(fireScale|fireDur)\s*=\s*mix\(\s*1\.0\s*,\s*([0-9.]+)\s*,\s*b\.thermobaric\s*\)""")
		val matches = re.findAll(text).toList()
		assertTrue(matches.any { it.groupValues[1] == "fireScale" })
		assertTrue(matches.any { it.groupValues[1] == "fireDur" })
		for (m in matches) {
			val expected = if (m.groupValues[1] == "fireScale") {
				ThermobaricProfile.FIREBALL_SIZE_MULTIPLIER
			} else {
				ThermobaricProfile.FIREBALL_DURATION_MULTIPLIER
			}
			assertEquals(expected, m.groupValues[2].toFloat(), "shader ${m.groupValues[1]} literal")
		}
		// No other hardcoded thermobaric mix may exist outside fireScale/fireDur.
		assertEquals(matches.size, Regex("""mix\(\s*1\.0\s*,\s*[0-9.]+\s*,\s*b\.thermobaric""").findAll(text).count())
	}
}
