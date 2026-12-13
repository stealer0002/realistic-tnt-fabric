package dev.realistictnt.port.client

import dev.realistictnt.core.OrdnanceRegistry
import dev.realistictnt.port.client.holo.HoloPanel
import dev.realistictnt.port.client.holo.HoloUi
import dev.realistictnt.port.client.holo.StrikeMapView
import net.minecraft.world.phys.Vec3
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class HoloAndMapTest {
	@Test
	fun abgrArgbConversionPreservesChannelsAndBlendsCorrectly() {
		// ARGB pure red (FF, R=AA, G=55, B=11) <-> ABGR (FF, B=11, G=55, R=AA)
		val argb = 0xFFAA5511.toInt()
		val abgr = 0xFF1155AA.toInt()
		assertEquals(abgr, StrikeMapView.argbToAbgr(argb))
		assertEquals(argb, StrikeMapView.abgrToArgb(abgr))
		assertEquals(argb, StrikeMapView.abgrToArgb(StrikeMapView.argbToAbgr(argb)))

		// 50% white over black produces mid-grey in ARGB
		val mid = StrikeMapView.blendArgb(0xFF000000.toInt(), 0x80FFFFFF.toInt())
		assertEquals(0xFF808080.toInt(), mid)
	}

	@Test
	fun strikeMapDebouncesBackgroundDataUpdatesButRedrawsImmediatelyOnViewChange() {
		// Background LOD/Fallout/ExploredMap updates within the debounce window must not upload every tick.
		assertEquals(false, StrikeMapView.shouldRedraw(viewChanged = false, dataChanged = true, tick = 101L, drawnTick = 100L))
		assertEquals(false, StrikeMapView.shouldRedraw(viewChanged = false, dataChanged = true, tick = 109L, drawnTick = 100L))
		assertEquals(true, StrikeMapView.shouldRedraw(viewChanged = false, dataChanged = true, tick = 110L, drawnTick = 100L))
		// Interactive pan/zoom or initial texture creation redraws immediately regardless of tick delta.
		assertEquals(true, StrikeMapView.shouldRedraw(viewChanged = true, dataChanged = false, tick = 100L, drawnTick = 100L))
		// No changes -> never redraws.
		assertEquals(false, StrikeMapView.shouldRedraw(viewChanged = false, dataChanged = false, tick = 500L, drawnTick = 100L))
	}

	@Test
	fun holoPanelRayHitResolvesCenterAndRejectsBackface() {
		val panel = object : HoloPanel("TEST", Vec3(0.0, 70.0, 2.0), Vec3(0.0, 0.0, -1.0)) {
			override fun build(ui: HoloUi) = Unit
		}
		val eye = Vec3(0.0, 70.0, 0.0)
		// Looking straight at the front face (+Z towards panel at z=2 whose normal is -Z)
		val hit = panel.hit(eye, Vec3(0.0, 0.0, 1.0), eye)
		assertNotNull(hit)
		assertEquals(panel.widthPx / 2f, hit.x, 1e-3f)
		assertEquals(panel.heightPx / 2f, hit.y, 1e-3f)
		assertEquals(2.0f, hit.distance, 1e-3f)

		// Looking from behind the panel must not hit
		val backHit = panel.hit(Vec3(0.0, 70.0, 4.0), Vec3(0.0, 0.0, -1.0), Vec3(0.0, 70.0, 4.0))
		assertNull(backHit)
	}

	@Test
	fun holoWhiteAndAllOrdnanceGuiTexturesExistInResources() {
		assertNotNull(
			HoloUi::class.java.getResourceAsStream("/assets/realistic_tnt/textures/misc/holo_white.png"),
			"holo_white.png must be packaged in client resources"
		)
		for (entry in OrdnanceRegistry.ALL) {
			assertNotNull(
				HoloUi::class.java.getResourceAsStream("/assets/realistic_tnt/${entry.cardTexture}"),
				"Missing card texture ${entry.cardTexture}"
			)
			val flag = entry.flagTexture
			if (flag != null) {
				assertNotNull(
					HoloUi::class.java.getResourceAsStream("/assets/realistic_tnt/$flag"),
					"Missing flag texture $flag"
				)
			}
		}
	}
}
