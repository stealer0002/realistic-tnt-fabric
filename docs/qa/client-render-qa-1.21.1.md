# Pending Live-Client GUI QA Checklist (Minecraft 1.21.1, PR #23)

Automated headless checks (`./gradlew --no-daemon --no-configuration-cache build runGameTest`) verify compilation, mixin syntax, unit tests, shader resource packaging, UBO/depth math, and dedicated-server GameTests. The following visual/interactive checks still require a live 1.21.1 Fabric client session:

1. **Shockwave post-process shader (vanilla Fancy & Fabulous):**
   - Detonate small (`/tnt 1`), medium (`/tnt 100`), and large (`/tnt 10000`) blasts.
   - Verify refractive shock ring, fireball, mushroom cloud stem/cap/condensation skirt, wind drift, lingering cap, and thermal flash.
   - Verify dual-depth occlusion: solid blocks occlude blasts/clouds cleanly, while blasts/clouds remain visible through stained glass and water.
   - Trigger F3+T (resource/shader reload) and window resize; confirm no black frame, GL error, or leaked state.
2. **Iris + Shaderpacks (BSL, Complementary Unbound/Reimagined, Bliss):**
   - Load Iris 1.8.x on 1.21.1 with Complementary and BSL.
   - Confirm `IrisMixinPlugin` activates `IrisCommonUniformsMixin` and `IrisTransformPatcherMixin`, shaderpack clouds react to blasts without artifacts, Iris pre-translucency depth (`getDepthTextureNoTranslucents`) resolves cleanly, and first-person hand is not overwritten.
3. **Vanilla Clouds Distortion (`rendertype_clouds.vsh` + `CloudWaveMixin`):**
   - Detonate `/tnt 1000` under vanilla Fancy and Fast clouds; confirm cloud hole clears cleanly in both depth-only and color passes and heals smoothly over scar lifetime.
4. **Audio, Muffle & Camera Shake:**
   - Confirm delayed shock arrival audio (`ClientEffectMath.boom` + cover/wall echo), suppression of duplicate vanilla `entity.generic.explode`, ear-ringing muffle recovery, and camera shake respecting vanilla's "Distortion Effects" accessibility slider.
5. **Nuclear Winter & Fallout Visuals / HUDs:**
   - Verify nuclear winter sky darkening, dry lightning flashes, howling wind loop (muffled indoors), sooty snow/ash/black rain particles, Geiger counter clicks/alarm/HUD log dial, radiation sickness green vignette + retinal flashes, and Detonator HUD danger pill.
6. **Tactical Notebook & Bomb Assembly Table (`HoloPanel`):**
   - Open Tactical Notebook (`K` or right-click) and verify world-space hologram rendering (both vanilla and Iris), ordnance cycling with thumbnails/flags/anthems, pan/zoom/target/LOD/fallout map colors, settings persistence (`SaveTacticalRemotePayload`), and disabled launch button placeholder.
   - Open Bomb Assembly Table and craft a Tactical Notebook via `AssembleOrdnancePayload`, confirming recipe filtering matches registered outputs.
7. **Multiplayer:**
   - Verify client join/disconnect/dimension-change resets all active waves, clouds, fallout, winter, and hologram state cleanly with no stale packets or audio loops.
