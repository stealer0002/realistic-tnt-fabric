# 1.21.1 MapColor and NativeImage.setPixelRGBA use ABGR instead of ARGB

## Symptom
Porting `StrikeMapView` directly from 26.3 (`NativeImage.setPixel(x, y, argb)`) to 1.21.1 (`NativeImage.setPixelRGBA(x, y, abgr)`) without channel conversion swaps the red and blue channels on the unexplored dark-blue fill (`UNEXPLORED`), LOD dimming, and fallout radiation heatmap overlays.

## Cause
In Minecraft 1.21.1, both `MapColor.getColorFromPackedId(int)` (`MapColor.calculateRGBColor`) and `NativeImage.setPixelRGBA(int, int, int)` pack channels in ABGR order (`0xAABBGGRR`), whereas `UNEXPLORED`, `LOD_DIM`, and `FalloutMapClient.tint(band)` are defined in ARGB (`0xAARRGGBB`).

## Fix
Added `StrikeMapView.abgrToArgb` and `StrikeMapView.argbToAbgr` in `src/port/kotlin/dev/realistictnt/port/client/holo/StrikeMapView.kt`: terrain colors from `MapColor.getColorFromPackedId` are converted to ARGB before alpha-blending with `LOD_DIM` and `FalloutMapClient.tint`, then converted back to ABGR for `NativeImage.setPixelRGBA`.

## Verification
- Automated: `HoloAndMapTest.abgrArgbConversionPreservesChannelsAndBlendsCorrectly` in `src/portTest/kotlin/dev/realistictnt/port/client/HoloAndMapTest.kt`.
- Live client QA (pending GUI session): open Tactical Notebook on 1.21.1 over water, grass, and a fallout zone and verify blue water, green terrain, and yellow/orange/red/violet fallout bands render with accurate colors.
