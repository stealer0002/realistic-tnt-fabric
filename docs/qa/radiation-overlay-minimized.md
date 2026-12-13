# QA: RadiationOverlay survives minimized/zero-size HUD viewport

- **Symptom:** Standing in a high radiation field (`>= 50 R/h`) and minimizing the Minecraft window can throw `IllegalArgumentException: bound must be positive` from `random.nextInt(w)` inside `RadiationOverlay.extractRenderState`.
- **Cause:** `RadiationOverlay` passed `gui.guiWidth()` and `gui.guiHeight()` directly to `random.nextInt(...)` without guarding `w <= 0 || h <= 0` (unlike `CinematicOverlayHud`).
- **File:line:** `src/client/kotlin/dev/realistictnt/client/FalloutClient.kt:462-464`
- **Fix:** Return early when `w <= 0 || h <= 0`.
- **Commit:** `0863b7a`

## Steps
1. Run `/tnt fallout test 5` and stand at ground zero (dose rate >= 50 R/h so white retina flashes trigger).
2. Minimize the Minecraft window for a few seconds, then restore it.

## Pass
- No `IllegalArgumentException` in `latest.log`; HUD resumes rendering cleanly after restoring the window.
