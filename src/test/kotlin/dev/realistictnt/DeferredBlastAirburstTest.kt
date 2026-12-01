package dev.realistictnt

import com.mojang.serialization.JsonOps
import dev.realistictnt.core.BlastConstants
import org.junit.jupiter.api.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DeferredBlastAirburstTest {
	@Test
	fun airburstModeSurvivesDeferredStorageAndOldRecordsDefaultToNormal() {
		val record = DeferredBlastRecord(
			uid = 1L,
			blastId = 1L,
			cx = 0.5,
			cy = 67.0,
			cz = 0.5,
		yieldTnt = 2.0f,
		size = 6.0f,
		scorch = true,
		fire = true,
		liftYield = 4.0f,
		breaksAt = BlastConstants.DEFAULT_BREAKS_AT,
		airburst = true,
	)
		val encoded = DeferredBlastRecord.CODEC.encodeStart(JsonOps.INSTANCE, record).result().orElseThrow()
		val decoded = DeferredBlastRecord.CODEC.parse(JsonOps.INSTANCE, encoded).result().orElseThrow()
		assertTrue(decoded.airburst)

		encoded.asJsonObject.remove("airburst")
		val legacy = DeferredBlastRecord.CODEC.parse(JsonOps.INSTANCE, encoded).result().orElseThrow()
		assertFalse(legacy.airburst)
	}
}
