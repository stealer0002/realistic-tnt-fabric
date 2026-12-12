package dev.realistictnt.core

import org.junit.jupiter.api.Test
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BlastConfigTest {
	@Test
	fun dronePayloadUsesOnlyRegisteredTiers() {
		val defaults = BlastConfig.DEFAULTS
		assertFalse(defaults.kamikazeDrone)
		assertEquals(2, defaults.dronePayloadTier)
		for (tier in DroneMath.payloadTiers) {
			val tuning = BlastConfig.parse("KAMIKAZE_DRONE = true\nDRONE_PAYLOAD_TIER = $tier")
			assertTrue(tuning.kamikazeDrone)
			assertEquals(tier, tuning.dronePayloadTier)
		}
		assertEquals(defaults, BlastConfig.parse("KAMIKAZE_DRONE = invalid\nDRONE_PAYLOAD_TIER = 7"))
	}

	@Test
	fun configAcceptsAllOverrides() {
		val config = BlastConfig.parse(
			"ESCAPE_SPEED = 20 # blocks/s\nMAX_FOLD = 900\nHOLD_CHUNKS = 8\n" +
				"LIFT_YIELD = 32\nBREAKS_AT = 1, 2, 3, 4\nSCORCH = false\nFIRE = false\n" +
				"KNOCKBACK = 0\nMAX_FALLING = 512\nTNT_FLASH = 0\nTNT_DISTORTION = 1.5\nTNT_DETAIL = 2\n" +
				"DEFERRED_CHUNKS = false\nTICK_BUDGET_MS = 25\nDEBRIS_PERCENT = 25\nLIFT_THROWS = 48\n" +
				"MAX_THROW_SPEED = 1.25\nMUSHROOM_MIN_YIELD = 500\nMUSHROOM_FULL_YIELD = 2000\n" +
				"TSUNAMI = false\nTSUNAMI_MIN_YIELD = 25\nTSUNAMI_MAX_HEIGHT = 12\nTSUNAMI_FLOOD = false\n" +
				"TSUNAMI_SHADER = false\nVOLUMETRIC_CLOUDS = false\nCLOUD_PUSH_MIN_YIELD = 1500\nANTHEM = false\n" +
				"CRATER_MAX_RADIUS = 300\nDESTRUCTION_MAX_RADIUS = 768\nVISUAL_MAX_RADIUS = 2500\n" +
				"FALLOUT = false\nRADIATION_SICKNESS = false"
		)
		assertEquals(20.0f, config.escapeSpeed)
		assertEquals(900, config.maxFold)
		assertEquals(8, config.holdChunks)
		assertEquals(32.0f, config.liftYield)
		assertEquals(listOf(1.0, 2.0, 3.0, 4.0), config.breaksAt)
		assertFalse(config.scorch)
		assertFalse(config.fire)
		assertEquals(0.0, config.knockback)
		assertEquals(512, config.maxFalling)
		assertEquals(0.0f, config.tntFlash)
		assertEquals(1.5f, config.tntDistortion)
		assertEquals(2, config.tntDetail)
		assertFalse(config.deferredChunks)
		assertEquals(25, config.tickBudgetMs)
		assertEquals(25, config.debrisPercent)
		assertEquals(48, config.liftThrows)
		assertEquals(1.25, config.maxThrowSpeed)
		assertEquals(500.0f, config.mushroomMinYield)
		assertEquals(2000.0f, config.mushroomFullYield)
		assertFalse(config.tsunami)
		assertEquals(25.0f, config.tsunamiMinYield)
		assertEquals(12, config.tsunamiMaxHeight)
		assertFalse(config.tsunamiFlood)
		assertFalse(config.tsunamiShader)
		assertFalse(config.anthem)
		assertEquals(300, config.craterMaxRadius)
		assertEquals(768, config.destructionMaxRadius)
		assertEquals(2500, config.visualMaxRadius)
		assertFalse(config.fallout)
		assertFalse(config.radiationSickness)
	}

	@Test
	fun invalidOrMissingEntriesUseDefaults() {
		val config = BlastConfig.parse(
			"ESCAPE_SPEED=NaN\nHOLD_CHUNKS=0\nBREAKS_AT=4,3,2,1\nSCORCH=off\nMAX_FALLING=-1\n" +
				"TNT_FLASH=-0.1\nTNT_DISTORTION=5.0\nTNT_DETAIL=9\nDEFERRED_CHUNKS=maybe\nTICK_BUDGET_MS=1\n" +
				"DEBRIS_PERCENT=150\nLIFT_THROWS=-5\nMAX_THROW_SPEED=5.0\n" +
				"MUSHROOM_MIN_YIELD=0\nMUSHROOM_FULL_YIELD=-10\nCLOUD_PUSH_MIN_YIELD=-2\n" +
				"TSUNAMI=nope\nTSUNAMI_MIN_YIELD=0\nTSUNAMI_MAX_HEIGHT=200\nTSUNAMI_FLOOD=sometimes\n" +
				"TSUNAMI_SHADER=invalid\nVOLUMETRIC_CLOUDS=invalid\nANTHEM=maybe\n" +
				"CRATER_MAX_RADIUS=15\nDESTRUCTION_MAX_RADIUS=1025\nVISUAL_MAX_RADIUS=255"
		)
		assertEquals(BlastConfig.DEFAULTS.escapeSpeed, config.escapeSpeed)
		assertEquals(BlastConfig.DEFAULTS.holdChunks, config.holdChunks)
		assertEquals(4.0f, BlastConfig.DEFAULTS.liftYield)
		assertEquals(BlastConfig.DEFAULTS.liftYield, config.liftYield)
		assertEquals(BlastConfig.DEFAULTS.breaksAt, config.breaksAt)
		assertEquals(BlastConfig.DEFAULTS.scorch, config.scorch)
		assertEquals(BlastConfig.DEFAULTS.maxFold, config.maxFold)
		assertEquals(BlastConfig.DEFAULTS.maxFalling, config.maxFalling)
		assertEquals(BlastConfig.DEFAULTS.tntFlash, config.tntFlash)
		assertEquals(BlastConfig.DEFAULTS.tntDistortion, config.tntDistortion)
		assertEquals(BlastConfig.DEFAULTS.tntDetail, config.tntDetail)
		assertTrue(BlastConfig.DEFAULTS.deferredChunks)
		assertTrue(config.deferredChunks)
		assertEquals(BlastConstants.DEFAULT_TICK_BUDGET_MS, config.tickBudgetMs)
		assertEquals(5, config.debrisPercent)
		assertEquals(20, config.liftThrows)
		assertEquals(1.6, config.maxThrowSpeed)
		assertEquals(1000.0f, config.mushroomMinYield)
		assertEquals(5000.0f, config.mushroomFullYield)
		assertTrue(config.tsunami)
		assertEquals(10.0f, config.tsunamiMinYield)
		assertEquals(18, config.tsunamiMaxHeight)
		assertTrue(config.tsunamiFlood)
		assertTrue(config.tsunamiShader)
		assertTrue(BlastConfig.DEFAULTS.anthem)
		assertTrue(config.anthem)
		assertTrue(BlastConfig.DEFAULTS.fire)
		assertEquals(16, BlastConfig.DEFAULTS.holdChunks)
		assertEquals(250, BlastConfig.DEFAULTS.craterMaxRadius)
		assertEquals(512, BlastConfig.DEFAULTS.destructionMaxRadius)
		assertEquals(1500, BlastConfig.DEFAULTS.visualMaxRadius)
		assertEquals(250, config.craterMaxRadius)
		assertEquals(512, config.destructionMaxRadius)
		assertEquals(1500, config.visualMaxRadius)
	}

	@Test
	fun radiusCapKeysEnforceExactBounds() {
		val low = BlastConfig.parse("CRATER_MAX_RADIUS=16\nDESTRUCTION_MAX_RADIUS=64\nVISUAL_MAX_RADIUS=256")
		assertEquals(16, low.craterMaxRadius)
		assertEquals(64, low.destructionMaxRadius)
		assertEquals(256, low.visualMaxRadius)

		val high = BlastConfig.parse("CRATER_MAX_RADIUS=512\nDESTRUCTION_MAX_RADIUS=1024\nVISUAL_MAX_RADIUS=4000")
		assertEquals(512, high.craterMaxRadius)
		assertEquals(1024, high.destructionMaxRadius)
		assertEquals(4000, high.visualMaxRadius)

		val outOfRange = BlastConfig.parse(
			"CRATER_MAX_RADIUS=513\nDESTRUCTION_MAX_RADIUS=63\nVISUAL_MAX_RADIUS=4001"
		)
		assertEquals(250, outOfRange.craterMaxRadius)
		assertEquals(512, outOfRange.destructionMaxRadius)
		assertEquals(1500, outOfRange.visualMaxRadius)
	}

	// Every key apply() accepts. Keep in sync with BlastConfig.apply (legacy keys are excluded on purpose).
	private val ACCEPTED_KEYS = listOf(
		"ESCAPE_SPEED", "MAX_FOLD", "HOLD_CHUNKS", "LIFT_YIELD", "BREAKS_AT", "SCORCH", "FIRE",
		"KNOCKBACK", "MAX_FALLING", "TNT_FLASH", "TNT_DISTORTION", "TNT_DETAIL", "DEFERRED_CHUNKS", "TICK_BUDGET_MS",
		"DEBRIS_PERCENT", "LIFT_THROWS", "MAX_THROW_SPEED", "MUSHROOM_MIN_YIELD", "MUSHROOM_FULL_YIELD",
		"TSUNAMI", "TSUNAMI_MIN_YIELD", "TSUNAMI_MAX_HEIGHT", "TSUNAMI_FLOOD", "TSUNAMI_SHADER", "ANTHEM",
		"CRATER_MAX_RADIUS", "DESTRUCTION_MAX_RADIUS", "VISUAL_MAX_RADIUS", "SHOCK_SHADOW", "COLLAPSE",
		"CLOUD_LINGER_SECS", "NUCLEAR_WINTER", "WINTER_SOOT_BLOCKS", "THERMAL_PULSE_YIELD", "WINTER_HALF_LIFE_DAYS", "WINTER_FREEZE",
		"FALLOUT", "RADIATION_SICKNESS", "REALISTIC_FIRE", "STRIKE_OPS_ONLY", "STRIKE_COOLDOWN_SECS",
		"DRONE_SPEED", "DRONE_ACCEL", "DRONE_INERTIA", "DRONE_WIND", "DRONE_RAIN", "DRONE_RECHARGE",
		"DRONE_FOV", "DRONE_SENSITIVITY", "DRONE_DAMPING", "DRONE_BRIGHTNESS", "DRONE_CONTRAST", "DRONE_PALETTE",
		"DRONE_SCALE", "DRONE_MARGIN", "DRONE_OPACITY", "DRONE_INK", "DRONE_HORIZON", "DRONE_TELEMETRY",
		"DRONE_LEDS", "DRONE_PARTICLES", "DRONE_ANIMATION", "DRONE_DETAIL", "DRONE_DRAW", "DRONE_EFFECTS",
		"DRONE_MOTORS", "DRONE_ALERTS", "DRONE_STATIC", "DRONE_ECHO", "DRONE_WEATHER", "DRONE_HINTS",
		"DRONE_LIMIT", "DRONE_ACCESS", "DRONE_SHARING", "DRONE_TOTAL", "DRONE_DAMAGE", "DRONE_RACES",
		"KAMIKAZE_DRONE", "DRONE_PAYLOAD_TIER", "DRONES", "DRONE_BATTERY_SECONDS", "DRONE_RANGE", "DRONE_NOISE",
	)

	@Test
	fun defaultFileParsesBackToDefaultsWithoutWarnings() {
		val warnings = mutableListOf<String>()
		val parsed = BlastConfig.parse(BlastConfig.defaultFileText()) { warnings += it }
		assertEquals(BlastConfig.DEFAULTS, parsed)
		assertEquals(emptyList(), warnings)
	}

	@Test
	fun defaultFileDocumentsEveryAcceptedKey() {
		val text = BlastConfig.defaultFileText()
		val documented = text.lines()
			.filter { !it.startsWith("#") && it.contains('=') }
			.map { it.substringBefore('=').trim() }
		assertEquals(ACCEPTED_KEYS.sorted(), documented.sorted())
		ACCEPTED_KEYS.forEach { key -> assertTrue(text.lines().any { it.startsWith("$key =") }, key) }
	}

	@Test
	fun loadCreatesDefaultFileWhenMissing() {
		val dir = Files.createTempDirectory("realistic-tnt-config").resolve("config")
		val warnings = mutableListOf<String>()
		try {
			val loaded = BlastConfig.load(dir) { warnings += it }
			val file = dir.resolve("realistic_tnt.conf")
			assertTrue(Files.exists(file))
			assertEquals(BlastConfig.defaultFileText(), Files.readString(file, StandardCharsets.UTF_8))
			assertEquals(BlastConfig.DEFAULTS, loaded)
			assertEquals(emptyList(), warnings)
		} finally {
			BlastConfig.setForTest(BlastConfig.DEFAULTS)
		}
	}

	@Test
	fun loadNeverOverwritesExistingFile() {
		val dir = Files.createTempDirectory("realistic-tnt-config")
		val file = dir.resolve("realistic_tnt.conf")
		Files.writeString(file, "ANTHEM = false\n")
		try {
			val loaded = BlastConfig.load(dir)
			assertFalse(loaded.anthem)
			assertEquals("ANTHEM = false\n", Files.readString(file))
		} finally {
			BlastConfig.setForTest(BlastConfig.DEFAULTS)
		}
	}

	@Test
	fun savedFileParsesBackToTheSameTuning() {
		val dir = Files.createTempDirectory("rtnt-save")
		try {
			val tuning = BlastConfig.DEFAULTS.copy(
				tntFlash = 0.35f, tntDetail = 2, scorch = false, debrisPercent = 40,
				tsunamiMaxHeight = 30, anthem = false, craterMaxRadius = 128, breaksAt = listOf(0.5, 1.5, 2.5, 3.5),
			)
			assertTrue(BlastConfig.save(dir, tuning))
			assertEquals(tuning, BlastConfig.get())
			val text = Files.readString(dir.resolve(BlastConfig.FILE_NAME), StandardCharsets.UTF_8)
			val warnings = mutableListOf<String>()
			assertEquals(tuning, BlastConfig.parse(text) { warnings += it })
			assertTrue(warnings.isEmpty(), warnings.toString())
			assertFalse(Files.exists(dir.resolve(BlastConfig.FILE_NAME + ".tmp")))
		} finally {
			BlastConfig.setForTest(BlastConfig.DEFAULTS)
			dir.toFile().deleteRecursively()
		}
	}
}
