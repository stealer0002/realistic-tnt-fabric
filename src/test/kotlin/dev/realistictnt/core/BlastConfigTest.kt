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
				"DEFERRED_CHUNKS = false"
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
	}

	@Test
	fun invalidOrMissingEntriesUseDefaults() {
		val config = BlastConfig.parse(
			"ESCAPE_SPEED=NaN\nHOLD_CHUNKS=0\nBREAKS_AT=4,3,2,1\nSCORCH=off\nMAX_FALLING=-1\n" +
				"TNT_FLASH=-0.1\nTNT_DISTORTION=5.0\nTNT_DETAIL=9\nDEFERRED_CHUNKS=maybe"
		)
		assertEquals(BlastConfig.DEFAULTS.escapeSpeed, config.escapeSpeed)
		assertEquals(BlastConfig.DEFAULTS.holdChunks, config.holdChunks)
		assertEquals(BlastConfig.DEFAULTS.breaksAt, config.breaksAt)
		assertEquals(BlastConfig.DEFAULTS.scorch, config.scorch)
		assertEquals(BlastConfig.DEFAULTS.maxFold, config.maxFold)
		assertEquals(BlastConfig.DEFAULTS.maxFalling, config.maxFalling)
		assertEquals(BlastConfig.DEFAULTS.tntFlash, config.tntFlash)
		assertEquals(BlastConfig.DEFAULTS.tntDistortion, config.tntDistortion)
		assertEquals(BlastConfig.DEFAULTS.tntDetail, config.tntDetail)
		assertTrue(BlastConfig.DEFAULTS.deferredChunks)
		assertTrue(config.deferredChunks)
		assertTrue(BlastConfig.DEFAULTS.fire)
	}
}
