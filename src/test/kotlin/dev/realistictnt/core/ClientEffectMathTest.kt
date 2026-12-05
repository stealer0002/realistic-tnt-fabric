package dev.realistictnt.core

import com.google.gson.JsonParser
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ClientEffectMathTest {
	@Test
	fun slotsPrioritizeLargerAndYoungerBlasts() {
		val smallOld = ShownBlast(doubleArrayOf(0.0, 64.0, 0.0), age = 8.0f, size = 4.8f, seed = 0.1f, grounded = true)
		val bigYoung = ShownBlast(doubleArrayOf(10.0, 64.0, 0.0), age = 0.5f, size = 48.0f, seed = 0.2f, grounded = true)
		val expired = ShownBlast(doubleArrayOf(20.0, 64.0, 0.0), age = 200.0f, size = 4.8f, seed = 0.3f, grounded = false)
		val med = ShownBlast(doubleArrayOf(30.0, 64.0, 0.0), age = 1.0f, size = 12.0f, seed = 0.4f, grounded = false)
		val fourth = ShownBlast(doubleArrayOf(40.0, 64.0, 0.0), age = 2.0f, size = 6.0f, seed = 0.5f, grounded = true)

		val packed = ClientEffectMath.slots(listOf(smallOld, bigYoung, expired, med, fourth))
		assertEquals(6, packed.size)
		assertEquals(10.0f, packed[0][0]) // bigYoung first
		assertEquals(30.0f, packed[2][0]) // med second
		assertEquals(40.0f, packed[4][0]) // fourth third (higher weight than smallOld)
		// w = 1 + visible front; without a synced front it is derived from age (0.5 s at shockSpeed(48)).
		assertEquals(1.0f + 0.5f * BlastMath.shockSpeed(48.0f), packed[1][3], 1e-4f)
		assertEquals(0.0f, packed[3][2]) // grounded false
	}

	@Test
	fun boomDelaysAndTiersMatchDistances() {
		val hugeSize = BlastMath.visualSize(10_000.0f)
		val nearCues = ClientEffectMath.boom(10.0f, hugeSize)
		val sounds = nearCues.map { it.sound }.toSet()
		assertTrue("realistic_tnt:blast.flash_huge" in sounds)
		assertTrue("realistic_tnt:blast.ground" in sounds)
		assertTrue("realistic_tnt:blast.crack" in sounds)
		assertTrue("realistic_tnt:blast.boom_huge" in sounds)
		assertTrue("realistic_tnt:blast.rumble_huge" in sounds)
		assertTrue("realistic_tnt:blast.wind" in sounds)
		assertTrue("realistic_tnt:blast.debris" in sounds)
		assertTrue("realistic_tnt:blast.ringing" in sounds)
		assertEquals(0, nearCues.first { it.sound.contains("flash") }.delay)
		assertTrue(nearCues.first { it.sound.contains("ringing") }.inside)

		val farCues = ClientEffectMath.boom(500.0f, 4.8f)
		val farSounds = farCues.map { it.sound }.toSet()
		assertFalse("realistic_tnt:blast.boom_small" in farSounds)
		assertTrue("realistic_tnt:blast.boom_far" in farSounds)
		assertFalse("realistic_tnt:blast.wind" in farSounds)
	}

	@Test
	fun shockArrivalCuesStripTravelDelayAndPartitionAllCues() {
		val hugeSize = BlastMath.visualSize(10_000.0f)
		val all = ClientEffectMath.boom(100.0f, hugeSize)
		val flashCount = all.count { ClientEffectMath.soundPhaseOf(it.sound) == SoundPhase.FLASH }
		val groundCount = all.count { ClientEffectMath.soundPhaseOf(it.sound) == SoundPhase.GROUND }
		val shockCount = all.count { ClientEffectMath.soundPhaseOf(it.sound) == SoundPhase.SHOCK }
		assertEquals(all.size, flashCount + groundCount + shockCount)

		val arrival = ClientEffectMath.shockArrivalCues(100.0f, hugeSize)
		assertEquals(shockCount, arrival.size)
		assertEquals(0, arrival.first { it.sound == "realistic_tnt:blast.crack" }.delay)
		assertEquals(0, arrival.first { it.sound.contains("boom") }.delay)
		assertEquals(2, arrival.first { it.sound == "realistic_tnt:blast.ringing" }.delay)
		assertEquals(8, arrival.first { it.sound == "realistic_tnt:blast.rumble_huge" }.delay)
		assertEquals(18, arrival.first { it.sound == "realistic_tnt:blast.debris" }.delay)
		assertEquals(20, arrival.first { it.sound == "realistic_tnt:blast.wind" }.delay)
	}

	@Test
	fun everyCueExistsInSoundsJson() {
		val candidates = listOf(
			Path.of("src/main/resources/assets/realistic_tnt/sounds.json"),
			Path.of("../src/main/resources/assets/realistic_tnt/sounds.json"),
		)
		val soundsPath = candidates.firstOrNull { Files.exists(it) }
			?: error("Could not find sounds.json from ${Path.of("").toAbsolutePath()}")
		val json = JsonParser.parseString(Files.readString(soundsPath)).asJsonObject
		val yields = listOf(1.0f, 8.0f, 128.0f, 10_000.0f)
		val dists = listOf(1.0f, 5.0f, 20.0f, 60.0f, 160.0f, 400.0f, 1500.0f)
		for (y in yields) {
			val size = BlastMath.visualSize(y)
			for (d in dists) {
				for (cue in ClientEffectMath.boom(d, size)) {
					assertTrue(cue.sound.startsWith("realistic_tnt:"), cue.sound)
					val key = cue.sound.removePrefix("realistic_tnt:")
					assertTrue(json.has(key), "Missing sound event in sounds.json: $key")
					assertTrue(cue.volume in 0.1f..500.0f)
					assertTrue(cue.pitch in 0.5f..2.0f)
				}
			}
		}
	}

	@Test
	fun ringingAndMuffledCurvesBehaveAsExpected() {
		assertNotNull(ClientEffectMath.ringing(2.0f, 4.8f))
		assertNull(ClientEffectMath.ringing(100.0f, 4.8f))
		assertEquals(1.0f, ClientEffectMath.muffled(5.0f, 0.7f, -0.1f))
		assertEquals(0.3f, ClientEffectMath.muffled(5.0f, 0.7f, 0.0f), 1e-4f)
		assertEquals(1.0f, ClientEffectMath.muffled(5.0f, 0.7f, 5.0f))
	}

	@Test
	fun shakeAndVanillaSuppression() {
		assertTrue(ClientEffectMath.shakeStrength(4.8f, 3.0f, 0.01f) > 0.1f)
		assertEquals(0.0f, ClientEffectMath.shakeStrength(4.8f, 3.0f, -0.1f))
		assertEquals(0.0f, ClientEffectMath.shakeStrength(4.8f, 3.0f, 50.0f))
		assertTrue(ClientEffectMath.vanillaBoomOf(0.8f, 2.0, 4.8f, 0.1f))
		assertFalse(ClientEffectMath.vanillaBoomOf(0.5f, 2.0, 4.8f, 0.1f))
		assertFalse(ClientEffectMath.vanillaBoomOf(0.8f, 20.0, 4.8f, 0.1f))
	}

	@Test
	fun burstPlumeAndDustCurve() {
		val burst = ClientEffectMath.burst(doubleArrayOf(0.0, 64.0, 0.0), 4.0f, 4.8f)
		assertEquals(4, burst.size)
		val smallPlume = ClientEffectMath.plume(18, doubleArrayOf(0.0, 64.0, 0.0), 4.0f, 4.8f)
		assertFalse(smallPlume.any { it.kind == PuffKind.CAMPFIRE_SIGNAL_SMOKE })
		assertFalse(smallPlume.any { it.kind == PuffKind.WHITE_ASH })
		assertFalse(smallPlume.any { it.kind == PuffKind.ASH })
		assertTrue(smallPlume.any { it.kind == PuffKind.LARGE_SMOKE && it.y == 64.5 })
		val emberTick = ClientEffectMath.plume(5, doubleArrayOf(0.0, 64.0, 0.0), 4.0f, 4.8f)
		assertTrue(emberTick.any { it.kind == PuffKind.LAVA })
		assertTrue(ClientEffectMath.dustRingRadius(4.8f, 1.0) > ClientEffectMath.dustRingRadius(4.8f, 0.0))
	}

	@Test
	fun mushroomStrengthAndPlumeScaling() {
		assertEquals(0.0f, ClientEffectMath.mushroomStrength(BlastMath.visualSize(1.0f)))
		assertEquals(0.0f, ClientEffectMath.mushroomStrength(BlastMath.visualSize(10.0f)))
		assertEquals(0.0f, ClientEffectMath.mushroomStrength(BlastMath.visualSize(100.0f)))
		assertEquals(0.0f, ClientEffectMath.mushroomStrength(BlastMath.visualSize(1000.0f)))

		val mid = ClientEffectMath.mushroomStrength(BlastMath.visualSize(2500.0f))
		assertTrue(mid > 0.2f && mid < 0.8f, "Expected smooth mid mushroom strength, got $mid")

		assertEquals(1.0f, ClientEffectMath.mushroomStrength(BlastMath.visualSize(5000.0f)))
		assertEquals(1.0f, ClientEffectMath.mushroomStrength(BlastMath.visualSize(10_000.0f)))

		val custom = Tuning(mushroomMinYield = 500.0f, mushroomFullYield = 2000.0f)
		assertEquals(0.0f, ClientEffectMath.mushroomStrength(BlastMath.visualSize(400.0f), custom))
		assertEquals(1.0f, ClientEffectMath.mushroomStrength(BlastMath.visualSize(2500.0f), custom))

		// Huge blast emits mushroom stem, cap, white ash, and ash
		val hugeSize = BlastMath.visualSize(10_000.0f)
		val tScale = BlastMath.timeScale(hugeSize)
		val stemPlume = ClientEffectMath.plume((10 * tScale).toInt(), doubleArrayOf(0.0, 64.0, 0.0), 80.0f, hugeSize)
		assertTrue(stemPlume.any { it.kind == PuffKind.CAMPFIRE_SIGNAL_SMOKE })

		val midPlume = ClientEffectMath.plume((20 * tScale).toInt(), doubleArrayOf(0.0, 64.0, 0.0), 55.0f, BlastMath.visualSize(2500.0f))
		val fullPlume = ClientEffectMath.plume((20 * tScale).toInt(), doubleArrayOf(0.0, 64.0, 0.0), 80.0f, hugeSize)
		val midAsh = midPlume.first { it.kind == PuffKind.WHITE_ASH }.count
		val fullAsh = fullPlume.first { it.kind == PuffKind.WHITE_ASH }.count
		assertTrue(midAsh in 1 until fullAsh, "Expected ash count to scale ($midAsh < $fullAsh)")
	}

	@Test
	fun slotsRelativeKeepsPrecisionFarFromOriginAndKeepsDelayedShockAlive() {
		val origin = doubleArrayOf(1_000_000.375, 70.125, -2_000_000.625)
		val blast = ShownBlast(
			origin = origin,
			age = 50.0f, // > lifeSecs(12.0f)
			size = 12.0f,
			seed = 0.25f,
			grounded = true,
			front = 30.0f, // < shockRange(12.0f) = 72.0f
		)
		val packed = ClientEffectMath.slotsRelative(listOf(blast), 1_000_000.0, 70.0, -2_000_000.0)
		assertEquals(0.375f, packed[0][0], 1e-6f)
		assertEquals(0.125f, packed[0][1], 1e-6f)
		assertEquals(-0.625f, packed[0][2], 1e-6f)
		assertEquals(31.0f, packed[1][3], 1e-5f)
	}

	@Test
	fun ivyMikeUsesCappedVisualSizeWithFiniteEffects() {
		val cappedSize = BlastMath.visualSize(OrdnanceSpec.MOAB_BASE_YIELD)
		assertEquals(BlastMath.maxVisualSize(), cappedSize, 1e-4f)
		assertEquals(1500.0f, BlastMath.shockRange(cappedSize), 1e-3f)
		assertEquals(1.0f, ClientEffectMath.mushroomStrength(cappedSize))

		val cues = ClientEffectMath.boom(300.0f, cappedSize)
		assertTrue(cues.isNotEmpty())
		assertTrue(cues.all { it.volume.isFinite() && it.pitch.isFinite() })

		val burst = ClientEffectMath.burst(doubleArrayOf(0.0, 64.0, 0.0), 250.0f, cappedSize)
		assertTrue(burst.all { it.count > 0 && it.speed.isFinite() })

		val plume = ClientEffectMath.plume(40, doubleArrayOf(0.0, 64.0, 0.0), 250.0f, cappedSize)
		assertTrue(plume.any { it.kind == PuffKind.CAMPFIRE_SIGNAL_SMOKE })
	}
}
