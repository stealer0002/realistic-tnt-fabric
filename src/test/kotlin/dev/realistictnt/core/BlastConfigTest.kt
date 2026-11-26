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
				"LIFT_YIELD = 32\nBREAKS_AT = 1, 2, 3, 4\nSCORCH = false\nFIRE = false\nKNOCKBACK = 0\nMAX_FALLING = 512"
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
	}

	@Test
	fun invalidOrMissingEntriesUseDefaults() {
		val config = BlastConfig.parse("ESCAPE_SPEED=NaN\nHOLD_CHUNKS=0\nBREAKS_AT=4,3,2,1\nSCORCH=off\nMAX_FALLING=-1")
		assertEquals(BlastConfig.DEFAULTS.escapeSpeed, config.escapeSpeed)
		assertEquals(BlastConfig.DEFAULTS.holdChunks, config.holdChunks)
		assertEquals(BlastConfig.DEFAULTS.breaksAt, config.breaksAt)
		assertEquals(BlastConfig.DEFAULTS.scorch, config.scorch)
		assertEquals(BlastConfig.DEFAULTS.maxFold, config.maxFold)
		assertEquals(BlastConfig.DEFAULTS.maxFalling, config.maxFalling)
		assertTrue(BlastConfig.DEFAULTS.fire)
	}
}
