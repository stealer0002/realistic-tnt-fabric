package dev.realistictnt.core

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BlastConfigTest {
	@Test
	fun configAcceptsAllOverrides() {
		val config = BlastConfig.parse(
			"ESCAPE_SPEED = 20 # blocks/s\nMAX_FOLD = 900\nHOLD_CHUNKS = 8\n" +
				"LIFT_YIELD = 32\nBREAKS_AT = 1, 2, 3, 4\nSCORCH = false\nFIRE = false\n" +
				"KNOCKBACK = 0\nMAX_FALLING = 512\nTNT_FLASH = 0\nTNT_DISTORTION = 1.5\nTNT_DETAIL = 2\n" +
				"DEFERRED_CHUNKS = false\nDEBRIS_PERCENT = 25\nLIFT_THROWS = 48\n" +
				"MAX_THROW_SPEED = 1.25\nMUSHROOM_MIN_YIELD = 500\nMUSHROOM_FULL_YIELD = 2000\n" +
				"CLOUD_PUSH_MIN_YIELD = 1500\n" +
				"TSUNAMI = false\nTSUNAMI_MIN_YIELD = 25\nTSUNAMI_MAX_HEIGHT = 12\nTSUNAMI_FLOOD = false\n" +
				"TSUNAMI_SHADER = false\nVOLUMETRIC_CLOUDS = false"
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
		assertEquals(25, config.debrisPercent)
		assertEquals(48, config.liftThrows)
		assertEquals(1.25, config.maxThrowSpeed)
		assertEquals(500.0f, config.mushroomMinYield)
		assertEquals(2000.0f, config.mushroomFullYield)
		assertEquals(1500.0f, config.cloudPushMinYield)
		assertFalse(config.tsunami)
		assertEquals(25.0f, config.tsunamiMinYield)
		assertEquals(12, config.tsunamiMaxHeight)
		assertFalse(config.tsunamiFlood)
		assertFalse(config.tsunamiShader)
		assertFalse(config.volumetricClouds)
	}

	@Test
	fun invalidOrMissingEntriesUseDefaults() {
		val config = BlastConfig.parse(
			"ESCAPE_SPEED=NaN\nHOLD_CHUNKS=0\nBREAKS_AT=4,3,2,1\nSCORCH=off\nMAX_FALLING=-1\n" +
				"TNT_FLASH=-0.1\nTNT_DISTORTION=5.0\nTNT_DETAIL=9\nDEFERRED_CHUNKS=maybe\n" +
				"DEBRIS_PERCENT=150\nLIFT_THROWS=-5\nMAX_THROW_SPEED=5.0\n" +
				"MUSHROOM_MIN_YIELD=0\nMUSHROOM_FULL_YIELD=-10\nCLOUD_PUSH_MIN_YIELD=-2\n" +
				"TSUNAMI=nope\nTSUNAMI_MIN_YIELD=0\nTSUNAMI_MAX_HEIGHT=200\nTSUNAMI_FLOOD=sometimes\n" +
				"TSUNAMI_SHADER=invalid\nVOLUMETRIC_CLOUDS=invalid"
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
		assertEquals(5, config.debrisPercent)
		assertEquals(20, config.liftThrows)
		assertEquals(1.6, config.maxThrowSpeed)
		assertEquals(1000.0f, config.mushroomMinYield)
		assertEquals(5000.0f, config.mushroomFullYield)
		assertEquals(1000.0f, config.cloudPushMinYield)
		assertTrue(config.tsunami)
		assertEquals(10.0f, config.tsunamiMinYield)
		assertEquals(18, config.tsunamiMaxHeight)
		assertTrue(config.tsunamiFlood)
		assertTrue(config.tsunamiShader)
		assertTrue(config.volumetricClouds)
		assertTrue(BlastConfig.DEFAULTS.fire)
	}
}
