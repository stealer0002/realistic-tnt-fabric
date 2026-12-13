# QA: airborne cradle canopy matches its own bomb (26.4)

- **Symptom:** When two different cargo-dropped bombs (e.g. MOAB and Trocano, or Castle Bravo and GBU-43) have separated cradles in the air at the same time, earlier cradles render with the last extracted cradle's canopy texture/model.
- **Cause:** In Minecraft 26.4's extract-then-submit entity rendering pipeline, `extractRenderState` runs for all visible entities before `submit` runs. `MoabCradleRenderer` stored `metal` and `canopy` `BlockModelRenderState` fields on the shared renderer instance (`MoabDeliveryParts`) instead of per-entity `MoabCradleRenderState`.
- **File:line:** `src/client/kotlin/dev/realistictnt/client/MoabCradleRenderer.kt:20-94`
- **Fix:** Move `metalModel` and `canopyModel` (`BlockModelRenderState`) onto `MoabCradleRenderState`, update them in `extractRenderState`, and submit from `state` in `submit`.
- **Commit:** `c58e7ff`

## Steps
1. From the Tactical Notebook, call a MOAB strike and a Trocano strike back-to-back in the same area so both cradles separate and float down at the same time.
2. Watch both falling cradles until they land.

## Pass
- Each cradle keeps its own bomb's parachute canopy throughout descent without swapping textures.
