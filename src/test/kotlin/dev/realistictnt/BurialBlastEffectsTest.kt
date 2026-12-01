package dev.realistictnt

import kotlin.test.Test
import kotlin.test.assertEquals

class BurialBlastEffectsTest {
	@Test
	fun buriedJetUsesAscendingLayersAndHonorsTheCap() {
		assertEquals(listOf(65, 66, 67), BurialBlastEffects.jetLayerHeights(surfaceY = 64, size = 12.0f))
		assertEquals(listOf(65, 66), BurialBlastEffects.jetLayerHeights(surfaceY = 64, size = 4.0f))
		assertEquals(listOf(65, 66, 67), BurialBlastEffects.jetLayerHeights(surfaceY = 64, size = 100.0f))
	}
}
