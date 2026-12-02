# Realistic TNT 0.1.3 development notes

This integration checkout builds on 0.1.2 (commit `a9fcfb7`) for Fabric, Minecraft 26.3 and Java 25, with Gradle metadata `0.1.3`. The final local `0.1.3` artifact (`build/libs/realistic-tnt-java-0.1.3.jar`, SHA-256 `A2F4A54E149829446618C948B886086C44794A4D022C201B138A68C42C13C658`) adds the tsunami water sync work (see "Tsunami water and shader sync" below) on top of the volumetric-cloud, six-feature, and shader-compatibility build `6899FB114A6B5186AA6AD267A6B8462063473DBE67AC4E00F9879E2E6F69CC7B`. The cloud, feature, facade and debris QA described in later sections ran on `6899FB11` or earlier builds; only the tsunami QA ran on `A2F4A54E`. It supersedes earlier interim `0.1.3` local builds (including `6899FB114A6B5186AA6AD267A6B8462063473DBE67AC4E00F9879E2E6F69CC7B`, `D1B74468BE8D89B31ABE7CD2B955CB143BEB7541169EE81575249ED69B1EF40D`, `2B47DC491D86FA1767FA62BF7AD4811CC3B8FC3A5080FC7CD2BC3A5483C7406B`, and `8473D7BBA447724775F3DE8A206B45DE21FE09186A74CCE4EA00DCB3E6C23A48`) and has not been published. Local artifact hashes identify distinct builds and are not interchangeable.

## Rendering

* `shockwave.fsh` evaluates conservative cloud bounds before turbulence, shares lattice coordinates between noise samples, and takes fewer steps along short cloud intersections. The aging cap drifts in a fixed direction; its bounding sphere follows half the displacement. The earlier 640 × 360 standalone benchmark measured 2.75 ms versus 2.63 ms on an RTX 2060 SUPER before the wind and glass changes. The current version needs a fresh in-game benchmark.
* `OpaqueDepthMixin` hooks the 26.3 main world pass immediately after `LevelRenderer.executeSolid`. With an active blast and a ready shader it closes the open pass, copies opaque depth and resumes the world pass with the existing color and depth attachments. Keep the local RenderPass reference and default bindings in sync when porting. This is a version-sensitive injection.
* `ShockwaveRenderer` owns the depth copy and sampler. It invalidates the frame flag when capturing the projection, recreates the copy on source replacement and closes it with the renderer. On a copy failure it falls back to final depth until shader reload.
* The fragment shader compares final and opaque reverse-Z depth. Where they differ, the volume, rings and dust can extend past translucent geometry up to the opaque surface. Transmission uses the composited scene color as an approximation of the glass tint. The depth difference can also identify other translucency, including water. The tsunami retains its final-depth limit.

## Shelter and sound

* `WorldOps.hasBlastCover` traces from eye height toward the blast through up to 24 loaded blocks. The optical check for spawn-time flash ignores window glass while continuing to check blocks behind it. Physical cover uses collision shapes.
* `ClientBlastManager` measures sound arrival from the server blast center. A sheltered listener gets a lower-pitched, listener-relative boom and softer crack. An exposed listener can hear one reflection from a surface 3–24 blocks behind them. Echo gain accounts for source and reflector distance. Test positional audio with Sound Physics Remastered enabled.
* `ClientEffectMath` packs optical cover alongside the grounded flag in the shader slot. Cover reduces flash intensity to 4%. `BlastDestruction` scales synchronized shock damage and push against covered living entities to 25% and 20%, respectively.

## City effects

* The existing loaded-section glass sweep also samples lanterns, pots and hanging signs. Sampled windows emit a puff and glass fragments into adjacent open space. Shard impacts probe down up to 96 blocks, stop at fluid and use a bounded queue of 64 sounds per level. `BlastEngine` drains due sounds and the landing is checked again before playback.
* The sweep can extinguish lit candles and campfires or open closed, unpowered, dry wooden trapdoors. Reactions share the sweep and effects budgets. Destructive map checks belong in a copy of the world.

## Build and verification

Run `gradlew.bat build` under Java 25. The playable artifact is `build/libs/realistic-tnt-java-0.1.3.jar`. Gradle build and tests passed. A standalone OpenGL check compiled the packaged shader on the RTX 2060 SUPER and rendered the same blast against three synthetic depth pairs. A window with sky behind it revealed the blast; a window backed by a nearby opaque wall matched the wall control. This check exercises the shader, not the live world-pass hook.

For in-game verification, put full stained glass and a stained pane side by side, with a solid wall beside them. Watch the same blast through each before the wave breaks the windows. Repeat in vanilla rendering and Iris + Bliss, with an opaque wall immediately behind the glass as a negative control. Also compare audio below and above a pit lip, check the delayed landing sound under a high window, and watch lit candles and a closed hatch when the front reaches them.

## Player impact and weather clouds

* The server sends `ShockImpactPayload` to the player it pushes, after cover attenuation. The client normalizes the impulse against the existing maximum push, then applies a short radial pull, peripheral dimming and desaturation. Concurrent hits use the stronger envelope. The effect respects `TNT_DISTORTION`, pause and dimension changes.
* `CloudWaveMixin` extends the 26.3 vanilla cloud uniform buffer (`CloudInfo`) with three camera-relative wave pairs (`WaveData[6]`: `posX, posY, posZ, front` and `size, recovery, ageSecs, distortion`) populated from `CloudScarTracker` via `ClientBlastManager.writeCloudWaves`. The upgraded vanilla `clouds.vsh` vertex shader (`wavePush`) applies the same monotonic, non-rebounding organic vapor-dispersal physics (`reach = max(s * 6.0, 48.0)`, `coast = 1.0 - exp(-age / max(4.0, sqrt(s) * 1.1))`, `holeRadius = min(front * 0.82, reach * 0.52 * (0.68 + 0.32 * coast))`, FBM-perturbed edge clearing + `wispyDissolve` driving `alphaMult`, and monotonic outward shift `outwardProgress = 1.0 - exp(-behind / max(22.0, s * 0.85))` with peak `min(46.0, s * 0.36)` scaled by `sqrt(recovery)`). This applies to Minecraft cloud geometry when Iris is absent or no shaderpack is active.
* Verification included a standalone GPU vertex displacement check (before, during, after and outside reach), a weak/strong/off impact pixel comparison, and a Gradle build. In-game checks should compare an exposed player and a sheltered player, and a detonation close to cloud altitude with a small ground-level blast.

## Iris shaderpack clouds

With Iris loaded (kept strictly optional via `IrisMixinPlugin` gating `IrisCommonUniformsMixin` and `IrisTransformPatcherMixin`), Realistic TNT integrates directly into shaderpack cloud rendering:

* **Persistent `CloudScarTracker` state:** `CloudScarTracker` (wired through `ClientBlastManager.resolveCloudWaves` / `writeCloudWaves` / `hasActiveCloudScars` and `IrisCloudUniforms`) tracks persistent cloud scars across up to `3` slots (`BlastConstants.WAVE_SLOTS`) with `scarLifeSecs = max(45.0f, BlastMath.lifeSecs(size) * 2.2f)`. Each scar holds `recovery = 1.0f` for the first `65%` (`HOLD_FRACTION = 0.65f`) of `scarLifeSecs` before easing smoothly to `0.0f` via cubic smoothstep (`1 - t*t*(3 - 2*t)`) over the final `35%`, keeping cloud clearings open and dissipating well past the active shockwave rather than snapping back.
* **Native optional-Iris 3D volumetric cloud shockwaves:** `IrisCommonUniformsMixin` / `IrisCloudUniforms` register `realisticTntWave0..2Pos` (`posX, posY, posZ, front`) and `realisticTntWave0..2Meta` (`size, recovery, ageSecs, distortion`) per frame via cached reflection into Iris' `UniformHolder`. `IrisTransformPatcherMixin` / `IrisCloudCompat` / `IrisCloudShaderPatcher` patch Iris-transformed fragment shaders for all eight supported shaderpack families (`Bliss`, `Chocapic13`, `Complementary Reimagined`, `Complementary Unbound`, `Photon`, `Sildur's Vibrant`, `Solas`, `AstraLex`) with monotonic, non-rebounding organic vapor-dispersal GLSL physics (`_rtntApplyWave` / `_rtntCloudShift` + 2D FBM `_rtntHash` / `_rtntNoise2` / `_rtntFbm2`): `holeRadius = min(front * 0.82, reach * 0.52 * (0.68 + 0.32 * coast))` where `coast = 1.0 - exp(-age / max(4.0, sqrt(s) * 1.1))`, FBM-jittered `holeMask`, turbulent `wispyDissolve`, `recovery`-driven `healMask` attenuating `densMult`, and monotonic outward shift `outwardProgress = 1.0 - exp(-behind / max(22.0, s * 0.85))` with peak `min(46.0, s * 0.36)` inside the pack's own volumetric/planar cloud pass.
* **Automatic screen-space fallback suppression & monotonic generic fallback:** When the active pack is natively patched (`nativeCloudPatch = true`), `ShockwaveRenderer` disables the post-process sky displacement (`!cloudProfile.nativePatched`). For unpatched Iris packs that resolve a reference sky altitude (`activeLayerY`), `shockwave.fsh` (`packCloudOffset`) provides a matching monotonic horizontal screen-space fallback (`dir.y > 0.03`, `horizon = smoothstep(0.03, 0.14, dir.y)`, `outwardProgress = 1.0 - exp(-behind / max(22.0, b.s * 0.85))`, horizontal displacement up to `min(46.0, b.s * 0.36)` over `reach = max(6.0 * b.s, 48.0)`, `fade = 1.0 - smoothstep(life * 0.65, life, b.age)`, clamped to `±0.14` UV).
* **Vanilla fallback:** Turn the shaderpack off (or run without Iris) to resume monotonic vertex vapor-dispersal displacement of vanilla `clouds.vsh` geometry. The public Iris API is queried live so pack changes take effect in the running client.

The pack profiles inspect the active pack's exposed settings to identify the pack, verify active cloud options, and resolve an effective reference altitude for diagnostics and the unpatched screen-space fallback. Defaults below describe the profile logic, not every customized configuration:

| Pack profile | Effective default mode and reference height |
|---|---|
| AstraLex v93 | `REALISTIC_CLOUDS=1` (ray-marched clouds): vanilla cloud height as reference; mode `0` also resolves to the vanilla-height reference, other modes are unsupported. |
| Bliss v2.1.2 Chocapic13 Shaders edit | Volumetric, first enabled layer: world Y `250` (then `500` or `2000` if lower layers are disabled). |
| Chocapic13 V9.1 | Volumetric clouds: world Y `1500` (base volume; higher cirrus is not the selected layer). |
| Complementary Reimagined r5.x | Cloud style `1`, default lower layer: world Y `192` (adjusted by vanilla cloud-height setting; double layer is optional). |
| Complementary Unbound r5.x | Cloud style `3`, default layer: world Y `192` (adjusted by vanilla cloud-height setting). |
| Photon v1.4 | Atmospheric clouds: vanilla cloud height as reference; with blocky clouds enabled, use the lower enabled blocky layer, default world Y `192`. |
| Sildur's Vibrant v2.02 | Mode `3` volumetric clouds: world Y `256`; modes `1`/`2` use vanilla height, `0` disables clouds. |
| Solas Shader V3.9 | Volumetric and planar defaults: world Y `190` (`VC_HEIGHT`); planar-only falls back to vanilla height. |

### Live runtime and GPU checks

Live 4-frame temporal cloud-dispersal verification on the final `0.1.3` build (`run/qa-shaders-0.1.3-temporal.log`) used Minecraft `26.3`, Fabric Loader `0.20.1`, Iris `1.11.7`, Sodium `0.9.2`, Java `25`, and an NVIDIA RTX 2060 SUPER. All eight exact shaderpacks were activated in one client session with zero `ShaderCompileException` or shader compile errors (`17/17` `QA_PROFILE` checks passed, including Bliss `VOLUMETRIC_CLOUDS=false` toggle/restore and `CloudLayer1_height=640` switching). Every pack logged `native=true` with non-empty matched patch rules, accepted `/tnt 1000` (`QA_TNT_COMMAND accepted=true result=1`, `RUNTIME_BLAST_NEW`), and captured four `854 × 480` frames per pack (`run/screenshots/cloud-0..7-{0-before,1-open,2-dissipate,3-linger}.png`: `0-before` -> `1-open` ~35t -> `2-dissipate` ~100t -> `3-linger` ~180t; `24` `QA_CLOUD_FRAME` events total, upper-half sky `204,960` px threshold `sum(|dRGB|) > 12`). Disabling the shaderpack produced the vanilla fallback snapshot (`RUNTIME_FALLBACK active=false resolved=(off) profile=Vanilla activeLayerY=null`). Visual inspection across all `32` temporal captures confirmed clean opening in `1-open` and persistent, widening vapor-dispersal without snap-back through `2-dissipate` and `3-linger` (`before vs linger` `51.27%–100.00%`, mean `5.04–53.25`), crisp undistorted suns, and zero water-ripple or solid-sky artifacts.

| Pack activated in temporal check | Resolved profile | Active Y | Native patch rules (`native=true`) | `before vs open` | `before vs dissipate` | `before vs linger` |
|---|---|---:|---|---|---|---|
| Bliss v2.1.2 (Chocapic13 Shaders edit) | Bliss | 250 | `bliss_altostratus, bliss_cumulus` | `203,248 (99.16%)`, mean `18.58` | `204,954 (100.00%)`, mean `33.51` | `204,851 (99.95%)`, mean `53.25` |
| Chocapic13 V9.1 Extreme beta 5 | Chocapic13 | 1500 | `chocapic_cloud_density` | `147,479 (71.96%)`, mean `6.18` | `100,864 (49.21%)`, mean `6.89` | `112,020 (54.65%)`, mean `8.62` |
| Complementary Reimagined r5.10 | Complementary Reimagined | 192 | `complementary_reimagined` | `203,439 (99.26%)`, mean `9.52` | `203,142 (99.11%)`, mean `9.53` | `192,693 (94.01%)`, mean `9.52` |
| Complementary Unbound r5.10 | Complementary Unbound | 192 | `complementary_unbound` | `182,494 (89.04%)`, mean `14.38` | `156,948 (76.57%)`, mean `10.22` | `204,273 (99.66%)`, mean `15.86` |
| Sildur's Vibrant Shaders v2.02 Extreme | Sildur's Vibrant | 256 | `sildur_clouds_3d` | `162,530 (79.30%)`, mean `5.84` | `202,404 (98.75%)`, mean `10.34` | `204,960 (100.00%)`, mean `16.58` |
| Solas-Shader-V3.9 | Solas | 190 | `solas_planar, solas_volumetric` | `180,829 (88.23%)`, mean `5.80` | `204,347 (99.70%)`, mean `11.82` | `105,082 (51.27%)`, mean `5.04` |
| photon v1.4 | Photon | 192 | `photon_altocumulus, photon_congestus, photon_cumulus` | `198,840 (97.01%)`, mean `45.25` | `197,331 (96.28%)`, mean `45.34` | `199,718 (97.44%)`, mean `44.59` |
| AstraLex V93.0 | AstraLex | 192 | `astralex_draw_cloud` | `204,960 (100.00%)`, mean `20.82` | `204,884 (99.96%)`, mean `20.15` | `204,220 (99.64%)`, mean `20.77` |
| Shaderpack disabled | Vanilla fallback | — | `native=false` (`clouds.vsh`) | `RUNTIME_FALLBACK active=false` | — | — |

The earlier single-frame `D1B74468` visual cloud-push run is recorded in `run/qa-shaders-0.1.3-clouds.log` (`17/17` `QA_PROFILE`, `8/8` `native=true`, `16` `cloud-before/during-0..7.png` screenshots).

In addition, fresh vanilla / no-Iris regression QA ran on the final `0.1.3` build with `run/mods/` clean (`0` jars) to verify `IrisMixinPlugin` gating and gameplay behavior without Iris:
* `run/feature-qa-no-iris-0.1.3.log` (`FEATURE_QA_CASE=78`): `FEATURE_QA_DONE scenarios=2 failed=0 result=PASS`.
* Prior `D1B74468` `run/debris-qa-no-iris-0.1.3.log`: `DEBRIS_QA_PASS landing=6008,65,6025 crater=6008,65,6025 dug=4 radius=2.0 poofPackets=1`.

Coverage is limited to the listed versions and exercised settings, not every pack variant or preset.

The standalone GPU check passed seven exact shipped GLSL `2×2 skyFootprint` cases: one homogeneous-sky footprint was accepted, while foreground rejection, sky/foreground boundary, thin cutout silhouette, high-contrast foreground edge, raw opaque-depth disagreement, and out-of-bounds footprint cases were rejected. A separate gameplay-camera-above-cloud-plane check produced `t=-256` and passed the zero-offset guard. This exercises those shader checks, not the complete Iris frame path or in-game opaque-depth GPU resolve.

Fresh verification logs on the final `0.1.3` build report a successful offline Gradle build (`.\gradlew.bat --offline --max-workers=2 build`) and `104/104` unit tests across `17` suites (`0` failures, `0` errors, `0` skipped — `87` baseline tests, `11` tests in `IrisCloudShaderPatcherTest`, and `6` tests in `CloudScarTrackerTest`). The final `0.1.3` artifact SHA-256 is `6899FB114A6B5186AA6AD267A6B8462063473DBE67AC4E00F9879E2E6F69CC7B` (superseding prior `0.1.3` local builds `D1B74468BE8D89B31ABE7CD2B955CB143BEB7541169EE81575249ED69B1EF40D`, which ran `97/97` tests across `16` suites, `2B47DC491D86FA1767FA62BF7AD4811CC3B8FC3A5080FC7CD2BC3A5483C7406B`, which ran `87/87` tests, and `8473D7BBA447724775F3DE8A206B45DE21FE09186A74CCE4EA00DCB3E6C23A48`, which ran `64/64` tests).

No performance measurement was made for this compatibility work.

### Historical scripted image captures

The changed-pixel counts below are from the earlier preliminary generic-profile pass. They are historical scripted A/B captures at `854 × 480`, separate from the live runtime `/tnt 1000` checks above; they do not establish visual parity or coverage of all pack variants.

| Pack version in preliminary generic pass | Changed pixels |
|---|---:|
| Bliss v2.1.2 (Chocapic13 Shaders edit) | 40,029 |
| Chocapic13 V9.1 Extreme beta 5 | 38,846 |
| ComplementaryReimagined r5.10 | 38,994 |
| ComplementaryUnbound r5.10 | 43,679 |
| Sildur's Vibrant Shaders v2.02 Extreme | 46,070 |
| Solas-Shader-V3.9 | 45,541 |
| photon v1.4 | 145,841 |
| AstraLex V93.0 | 42,614 |

## Cloud push scaled to blast size

The shock now disturbs clouds in proportion to the blast, and every shaderpack reacts the same way as vanilla clouds.

* **What was wrong.** The hole and push had fixed floors and a cap: reach at least 48 blocks, soft edge at least 14, push at most 46. Under Iris, the vertical distance to the clouds was squashed by a per-pack factor of 0.04–0.12, so a 128-block gap counted as 5–15 blocks. Even 1–10 TNT opened a 20–30 block hole in Bliss clouds, every pack opened a different hole for the same blast, and a 100k blast pushed clouds only 46 blocks around a hole about 700 blocks wide.
* **Linear in size.** In vanilla `clouds.vsh` (`wavePush`), the Iris patch (`_rtntApplyWave`) and the unpatched-pack fallback (`packCloudOffset`): hole reach = `6·s`, soft edge and noise scale = `0.42·s`, outward time scale = `0.85·s`, push peak = `1.1·s`, with no floor or cap. The sweep reach is `6·s·max(1, √(s/24))` (see "Cloud sweep reach" below). `CloudScarTracker` caps the front at `max(7.5·s, 1.05·reach)`. The Kotlin mirror is `core/CloudPushMath.kt`.
* **One cloud deck for every pack.** Distance is the true 3D distance from the blast center to the clouds. Vanilla uses the real cloud geometry. For shaderpacks, `IrisCloudUniforms` sends in `realisticTntWave*Pos.y` the gap between the blast center and the vanilla cloud height (`EnvironmentAttributes.CLOUD_HEIGHT`, 192.33 by default), and the patch measures every pack sample against that gap. Bliss (Y 250), Chocapic (Y 1500), Sildur (Y 256) and the rest therefore react exactly like vanilla clouds. The fallback reads the same height from `CloudDrift.x`. Hole lifetime, the 65% hold and the monotonic no-snap-back behavior are unchanged.

Response for a ground blast 128 blocks below the clouds (`CloudPushMath`, mean noise, late in the blast):

| Yield | Radius cleared ≥ 50% | Radius thinned ≥ 5% | Push |
|---:|---:|---:|---:|
| 1–100 | 0 | 0 | ~0 |
| 300 | 0 | 166 | 25 |
| 1k | 100 | 360 | 53 |
| 10k | 325 | 1204 | 114 |
| 100k | 736 | 3826 | 245 |

A blast set off close to the clouds (a sky base, a mountain top) still opens a hole proportional to its size: about 15 blocks for 1 TNT.

### Cloud push verification

* `.\gradlew.bat --offline --max-workers=2 build`: `110/110` tests across `18` suites, `0` failures. New `CloudPushMathTest`: 1/10/50 TNT leave a deck 128 blocks up untouched; hole and push grow monotonically from 100 to 100,000; push and hole are exactly proportional to `s`, with no cap.

In-game A/B check (Iris 1.11.7 + Sodium 0.9.2, 8 shaderpacks): the QA harness films the sky straight up from beside the plume, and at each stage it takes one shot with the cloud push on, then a second shot moments later with it switched off through the QA-only flag `ClientBlastManager.qaSuppressCloudWaves`. The table gives the share of pixels in the center third of the frame that changed by more than 30 RGB between the two shots (open / dissipate / linger stages).

| Pack | 100 TNT | 1,000 TNT | 10,000 TNT |
|---|---|---|---|
| Bliss | 0 / 33 / 0 | 4 / 14 / 3 | 37 / 21 / 60 |
| Chocapic13 | 0 / 0 / 0 | 1 / 1 / 1 | 99 / 11 / 12 |
| Complementary Reimagined | 9 / 9 / 7 | 13 / 26 / 31 | 100 / 56 / 24 |
| Complementary Unbound | 6 / 4 / 3 | 4 / 15 / 16 | 25 / 24 / 39 |
| Sildur's | 3 / 2 / 2 | 15 / 25 / 27 | 62 / 61 / 73 |
| Solas | 2 / 3 / 3 | 27 / 37 / 39 | 100 / 43 / 63 |
| Photon | 0 / 0 / 0 | 0 / 0 / 0 | 100 / 100 / 0 |
| AstraLex | 0 / 0 / 0 | 0 / 0 / 0 | 100 / 13 / 29 |

The effect grows with yield in every pack. Low numbers mostly mean the center of the shot was clear sky in both shots (Photon, AstraLex and Chocapic draw sparse clouds there). This straight-up check only looked at clouds above the blast, so it missed the layers farther out; see "Cloud sweep reach" below.

Bug found during this check: for big blasts the cloud front followed the server's carving front, so it stalled (about 255 blocks out at 6 s for 10,000 TNT, versus about 763 for 1,000 TNT). `ClientBlastManager.liveCloudInputs` now uses `max(visibleFront, min(7.5·s, shockSpeed(s)·age))`, so clouds track the airborne shock at its own speed.

## Tsunami water and shader sync

The shader wave and the real water blocks now describe the same wave, so block steps no longer poke through the drawn face and the wall no longer lags behind the water.

* **One shared profile.** `TsunamiMath.shaderWaveProfile` / `shaderWaveHeight` mirror GLSL `tnt_wave_profile` / `tnt_wave_height` (front width `thick * 0.36 + 1`, back width `thick * 0.72 + 1`). `sampleVisual16` mirrors `tnt_sample16`, so the server samples the same 16-bin sector scales and start radii the client draws.
* **Water stays inside the shader wave.** With `tsunamiShader` on, sea columns use a narrower inset core (`coreWaterProfile`, `coreSeaWaterHeight` = `localPeak * coreProf - 0.95`, using the same progress envelope as the shader), so voxel water stays below the drawn surface. Land run-up keeps the wash height but leaves a thin sheet (`baseY + 1..2`) behind the crest instead of half the wave height.
* **Stable sector data.** `refreshVisualSectors` packs the visual sectors once per completed ring. While a ring is still being written (`holding`), sync sends the previous ring's scales and the midpoint crest, so the client never sees a half-written ring. `packVisualSectors16` and `resolveSectorWaterStartR` fill dry or inactive bins from the nearest active ocean bin instead of 0, so shoreline bins are not pulled toward the blast center.
* **Faster draw-down.** `SEA_HOLD_TICKS` 3 → 0 and `RECEDE_WRITES_PER_TICK` 2000 → 4000. Ocean columns recede first (8 blocks per step), then land (4 per step while more than 2 above settle height, then 1).
* **Client crest tracking.** `ClientBlastManager` measures crest speed from sync packets and uses velocity feed-forward with a 0.045 s correction (clamped to −0.55/+0.35 blocks of the server crest), replacing the 0.12 s lag. Pause offsets now also shift `shownNanos`.
* **Shader.** Opaque depth is used for tsunamis too: the wave is clipped at the opaque surface rather than `scene_dist + 1.1`. Under Iris it reads the pipeline's `getDepthTextureNoTranslucents` through `IrisCloudCompat.opaqueDepthTexture` (reflection, null-safe); `ImpactParams.w` tells the shader whether opaque depth is valid. A camera inside the wave volume skips the near hit instead of drawing a solid wall. Surface: ripple normals, ocean-blue/emerald subsurface tint, sharper glint, and multi-scale foam (crest, face, toe, trailing lace, shore contact). The wave fades within ~2.4 blocks of the camera.

### Tsunami verification (`A2F4A54E` build)

* `.\gradlew.bat --offline --max-workers=2 build`: `107/107` tests across `17` suites, `0` failures. New in `TsunamiMathTest`: `sampleVisual16InterpolatesAndWrapsCleanly`, `coreSeaWaterRemainsStrictlyInsideShaderWaveAcrossYieldsAndOffsets` (yields 10–10,000, max heights 6–18, crest offsets ±1.1), `packVisualSectors16DoesNotPullOceanStartRTowardZeroAtShoreline`.
* Live harness (`run/qa-src/tsunami/TsunamiQaHarness.java`), same coastal scenario in both modes: peak `18.00`, start radius `37.50`, travel `133.12`, thickness `16.70`.

  | Mode | Result | Max ocean water above sea | Min shader clearance | Ocean columns above shader | Ocean settled tick | Leftover ocean columns | Shader errors |
  |---|---|---:|---:|---:|---:|---:|---:|
  | Vanilla (`run/tsunami-qa-vanilla.log`) | `PASS` | 17 | 0.299 | 0 | 412 | 0 | 0 |
  | Iris + Bliss v2.1.2 (`run/tsunami-qa-iris.log`) | `PASS` | 17 | 0.299 | 0 | 427 | 0 | 0 |

  Screenshots: `run/screenshots/tsunami-{vanilla,iris}-{0-early,1-mid,2-shore,3-after}.png`. In both modes the wall renders as one smooth face with foam and no block steps, and the sea is back to level after the crest. The beach stays wet after the wave (`beachWetCols=2177`); this is the intended run-up, not leftover ocean.
* Earlier Iris harness runs (`run/crash-reports/crash-2026-12-02_10.*` and `_11.20.27`) failed `TSUNAMI_QA_CHECK`; the final run above passed after the fixes listed here.
* Not measured: frame time of the new foam/ripple shading, and tsunamis under shaderpacks other than Bliss v2.1.2.

## Six-feature integration notes

### Integrated behavior

* **Debris impacts:** A pending secondary impact is confirmed only when its tracked `FallingBlockEntity` successfully places on landing. Pending tickets expire after 300 ticks; limits are four confirmed debris placements per blast per tick and eight per level per tick. A secondary impact does not trigger a cascade.
* **Airburst command:** Operators can use `/tnt air <yield>`. The burst point is three blocks above the targeted block hit; out-of-world, blocked, or fluid-filled points are rejected. Airbursts merge separately from ordinary blasts. Terrain carving and lift use shallow per-pass limits; this is not a strict global two-layer cap. Older deferred-blast records without the airburst field default to ground blasts.
* **Buried-blast surface cue:** A blast classified as buried reuses the established camera shake and adds a short surface response: two or three particle layers above the blast center, ground dust, and smoke. This is a visual cue, not a simulated soil jet.
* **Shock-front reactions:** The front scans loaded sections up to 32 blocks out. Each tick processes only its current front interval: work beyond the per-tick budgets is dropped, not queued for a later stale reaction. Reacted entities are deduplicated per blast.
* **Deep-water blast cue:** Blasts that reach the surface through a continuous water column at least eight blocks deep emit synchronized rising bubbles, followed by surface splashes and mist. These are visual effects; the bubble column does not place fluid blocks.
* **Windows and facades:** The existing loaded-section shock-front sweep also handles cracked brick variants, removal of eligible weaker masonry, selected wooden fixtures, and paired wooden doors, subject to the sweep's existing work and effect caps.

### Integration verification

The final build uses Gradle metadata `0.1.3` (`gradle.properties` `version=0.1.3`) and combines the `BlastDestruction.kt` / `BlastMath.kt` / `BlastMathTest.kt` debris-impact radius promotion fix (`impactForLargeFallingBlock`), all six gameplay features, persistent `CloudScarTracker` state (`scarLifeSecs = max(45s, lifeSecs * 2.2)`, 65% hold / 35% smoothstep ease), and monotonic, non-rebounding organic vapor-dispersal GLSL physics across all eight Iris shaderpack families + upgraded vanilla `clouds.vsh` + generic `packCloudOffset` fallback. Its test XML (`build/test-results/test/*.xml`) reports `104/104` unit tests passed across `17` suites, with `0` failures, `0` errors, and `0` skipped. The final built artifact (`build/libs/realistic-tnt-java-0.1.3.jar`) SHA-256 is `6899FB114A6B5186AA6AD267A6B8462063473DBE67AC4E00F9879E2E6F69CC7B`.

All eight Iris shaderpack cloud implementations, vanilla/no-Iris regression checks, and the six gameplay features passed runtime verification in Minecraft `26.3`:

* **Native 8-pack Iris 4-frame temporal cloud dispersal + vanilla fallback (`run/qa-shaders-0.1.3-temporal.log`):** Zero `ShaderCompileException` / shader errors, `17/17` `QA_PROFILE` checks passed, all eight shaderpacks logged `native=true` with expected matched rules and `activeLayerY`, accepted `/tnt 1000`, and passed `24` `QA_CLOUD_FRAME` checks (`0-before` -> `1-open` -> `2-dissipate` -> `3-linger`, `32` `run/screenshots/cloud-0..7-{0-before,1-open,2-dissipate,3-linger}.png` screenshots, zero snap-back with `before vs linger` `51.27%–100.00%`), plus `RUNTIME_FALLBACK active=false resolved=(off) profile=Vanilla activeLayerY=null`.
* **No-Iris regression QA (`run/feature-qa-no-iris-0.1.3.log`, and prior `D1B74468` `run/debris-qa-no-iris-0.1.3.log`):** With `run/mods/` clean (`0` jars), `FEATURE_QA_CASE=78` passed (`FEATURE_QA_DONE scenarios=2 failed=0 result=PASS`), and the prior `D1B74468` run verified `DEBRIS_QA_PASS landing=6008,65,6025 crater=6008,65,6025 dug=4 radius=2.0 poofPackets=1`.
* **#4 Debris impacts (`run/debris-qa-0.1.3-final.log`):** Verified on the `2B47DC49` six-feature build with 1:1 `FallingBlockEntity` landing-to-crater match (`5989,63,6022`, `dug=5`, `radius=2.0`, `poofPackets=1`, plus `6022,69,5956`, `5989,63,5971`, `5968,63,5983`) and no cascade.
* **#5, #7, #8, #10 Shared feature QA (`run/feature-qa-all-0.1.3-final.log`, `run/feature-qa-78-0.1.3-final.log`):** `FEATURE_QA_DONE scenarios=8 failed=0 result=PASS` covering buried blast and exposed control (`f5-buried`, `f5-exposed-control`), deep-water and shallow-water control (`f10-deep-water`, `f10-shallow-control`), ground control, airburst, and blocked burst point (`f7-ground-control`, `f7-airburst`, `f7-blocked-y-plus-3`), and shockwave chain reactions (`f8-wave-reactions`, firing all four wave events once: `block_tnt_primed`, `primed_tnt_fuse_reduced`, `creeper_ignited`, `end_crystal_removed`, with `controlsSafe=true/true/true`).
* **#14 Facade damage (`run/facade-qa-0.1.3-final.log`):** `FACADE_QA_PASS` across all eight live samples: close masonry removal, cracked-brick transition, glass shattering, both lower and upper halves of a dry paired door, dry wood fence removal, waterlogged fence water preservation, and far-control preservation.
* **Shaderpack profile matrix (`run/qa-shaders-0.1.3-final.log`):** Baseline `17/17` `QA_PROFILE` profile/option matrix on the `2B47DC49` six-feature build.

The prior `0.1.3` artifact (`D1B74468BE8D89B31ABE7CD2B955CB143BEB7541169EE81575249ED69B1EF40D`) is backed up at `mods-backup/realistic-tnt-java-0.1.3-before-monotonic-clouds-D1B74468.jar` (alongside the earlier `2B47DC491D86FA1767FA62BF7AD4811CC3B8FC3A5080FC7CD2BC3A5483C7406B` and `8473D7BBA447724775F3DE8A206B45DE21FE09186A74CCE4EA00DCB3E6C23A48` backups) before replacement in the local CurseForge instance. Local build hashes are distinct and not interchangeable.

These results cover only the cases stated here. No performance measurement was made for the shader compatibility or volumetric cloud work, and this `0.1.3` build has not been published.

### Cloud sweep reach (low and mid layers)

Player report with Photon: the clouds right above the blast opened, but the low and mid volumetric layers the shock passed further out were not carried. The cause was the shared model, so every pack and vanilla had it: push and thinning stopped at 6·s (620 blocks for 10,000 TNT), the push peaked at 0.42·s (43 blocks) and the thinning outside the hole averaged about 12%.

* The hole keeps its size (6·s base). The sweep (push and thinning) now reaches 6·s·max(1, √(s/24)): unchanged up to about 100 TNT, 407 blocks at 1,000 TNT, 1,288 at 10,000 and about 4,070 at 100,000.
* Push 1.1·s, fading from 0.35·reach to the reach edge (114 blocks at 10,000 TNT).
* Stronger thinning in the sweep band: amplitude 0.45 + 0.4·coast (max 0.9), noise gate 0.15–0.7.
* The cloud front cap in `ClientBlastManager` and `CloudScarTracker` is now max(7.5·s, 1.05·reach), so the front reaches the new edge.
* Same change in vanilla `clouds.vsh`, the Iris patch `_rtntApplyWave`, the fallback `packCloudOffset` (push only) and `CloudPushMath`.

Verification:
* `build`: 110/110 tests. `CloudPushMathTest` now checks that the hole scales with s, small blasts keep the base reach, the sweep grows faster than s, and 10,000 TNT still pushes clouds 800 blocks out.
* In game, camera 700 blocks from a 10,000 TNT blast looking straight up (outside the old reach): Complementary Reimagined and Unbound clouds are pushed with the effect on, return with it off, and are pushed again when it is re-enabled.
* Photon diagnostics: forcing the patch to zero removes all patched layers, a forced 100-block hole lands centred on the camera, and a forced 200-block shift moves the Photon cumulus in a same-run on/off/on capture. The Photon patch path is sound. Photon's weather changes from run to run, so no same-run real-model capture over dense Photon cumulus at 700 blocks was taken. Photon's cirrus layer has no patch rule.

## Tsunami layering fixes

* The mushroom cloud, dust, vapor and ring are now composited in depth order with the tsunami: the wave is marched first, and blast effects nearer than the water surface draw over it while the rest stays hidden behind it. Before, the tsunami was always blended last, so its far wall showed through the fireball.
* With an Iris shaderpack, the first-person hand is already drawn when the shockwave pass runs and was missing from the opaque depth copy, so the tsunami and the blast were painted over it. Pixels closer than 0.9 blocks in the scene depth are now treated as the hand and nothing is drawn over them. The flag reaches the shader in `CloudDrift.y` (1 when an Iris pack is active).
* Verified in game with the tsunami QA harness (yield 500 at sea, first-person creative player holding a sword), vanilla and Iris + Bliss: both runs PASS, the shockwave shader compiles with 0 errors, the fireball and dust sit in front of the far wall and behind the near wall, and the sword stays clean where it overlaps the wave.
