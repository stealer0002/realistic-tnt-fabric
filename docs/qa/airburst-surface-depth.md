# QA: airburst skims only two terrain layers (not three)

- **Symptom:** After lowering the crater floor to `minY + 1` (`39151c5`), an airburst on superflat (top block `y = -61`) could carve three layers (`-61`, `-62`, `-63`) instead of the intended two surface layers (`AIRBURST_TERRAIN_DEPTH = 2`).
- **Cause:** `BlastDestruction.kt:406`, `BlastDestruction.kt:1052`, and `BlastEngine.kt:138-141` pass `chunk.getHeight(Heightmap.Types.WORLD_SURFACE, ...)` into `BlastMath.airburstSurfaceFloor` and `BlastMath.keepsAirburstSurfaceBlock`. In Minecraft 26.4 (and 26.3), `ChunkAccess.getHeight` returns `Heightmap.getFirstAvailable - 1` (the Y of the top solid block), not one above it, so `surfaceHeight - AIRBURST_TERRAIN_DEPTH` was off by 1.
- **File:line:** `src/main/kotlin/dev/realistictnt/core/BlastMath.kt:240-250`, `src/test/kotlin/dev/realistictnt/core/AirburstMathTest.kt:29-48`
- **Fix:** Compute `topY + 1 - AIRBURST_TERRAIN_DEPTH` in both `airburstSurfaceFloor` and `keepsAirburstSurfaceBlock` and update `AirburstMathTest` to cover superflat (`topY = -61` -> floor `-62`). (Matches PR #22's fix on 26.3.)
- **Commit:** `16d40ae`

## Steps
1. Open a classic superflat world (bedrock `-64`, dirt `-63..-62`, grass `-61`).
2. Run `/tnt air 100` aimed at the ground.
3. Measure the depth of blocks removed in the airburst footprint.

## Pass
- Only grass (`-61`) and the top dirt layer (`-62`) are disturbed; the bottom dirt layer (`-63`) remains intact.
- Normal ground blast (`/tnt 1000`) still carves down to `-63` (leaving bedrock at `-64`).
