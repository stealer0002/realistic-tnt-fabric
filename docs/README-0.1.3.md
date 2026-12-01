# Realistic TNT 0.1.3 development notes

This integration checkout builds on 0.1.2 (commit `a9fcfb7`) for Fabric, Minecraft 26.3 and Java 25, with Gradle metadata `0.1.3`. The final local `0.1.3` six-feature and shader-compatibility artifact (`build/libs/realistic-tnt-java-0.1.3.jar`, SHA-256 `2B47DC491D86FA1767FA62BF7AD4811CC3B8FC3A5080FC7CD2BC3A5483C7406B`) supersedes earlier interim `0.1.3` local builds and has not been published. Local artifact hashes identify distinct builds and are not interchangeable.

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
* `CloudWaveMixin` extends the 26.3 vanilla cloud uniform buffer with three camera-relative center/front and size/fade pairs. The cloud vertex shader moves shared mesh corners away from the blast as the synchronized spherical front crosses cloud altitude. The mesh relaxes behind the front. This applies to Minecraft cloud geometry. Shaderpacks that draw an independent cloud layer own its shape.
* Verification included a standalone GPU vertex displacement check (before, during, after and outside reach), a weak/strong/off impact pixel comparison, and a Gradle build. In-game checks should compare an exposed player and a sheltered player, and a detonation close to cloud altitude with a small ground-level blast.

## Iris shaderpack clouds

With an active pack, the final shockwave pass backtracks a sky sample across a synchronized spherical wave projected onto the dimension's effective cloud reference altitude. The depth buffer must indicate sky at both ends. Nearby roofs therefore occlude the effect. Other sky details within the shell, including the sun, may also shift. This is an image-space displacement; it does not deform the pack's cloud density or weather simulation. Turn the pack off to resume vertex displacement of vanilla cloud geometry. The public Iris API is queried live so pack changes take effect in the running client.

The pack profiles inspect the active pack's exposed settings and choose an effective reference altitude. This is image-space sky displacement at that altitude; it does not deform the pack's cloud density or weather simulation. A pack without a stable world-Y mapping uses the configured vanilla cloud height as a reference. Defaults below describe the profile logic, not every customized configuration:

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

Fresh runtime verification on the final `0.1.3` build (`run/qa-shaders-0.1.3-final.log`) used Minecraft `26.3`, Fabric Loader `0.20.1`, Iris `1.11.7`, Sodium `0.9.2`, Java `25`, and an NVIDIA RTX 2060 SUPER. Eight exact pack versions were activated in one client session (`17/17` `QA_PROFILE` checks passed). For each, a real `/tnt 1` command was accepted and produced a blast with a distinct client ID (`id=1..8`), target position, age, and size. Runtime snapshots resolved the expected profile and layer for all eight packs; disabling the pack produced a ninth vanilla fallback snapshot (`activeLayerY=null`). The live Bliss option `VOLUMETRIC_CLOUDS=false` returned no active layer, and restoring the default returned world Y `250`.

| Pack activated in runtime check | Resolved profile | Active reference Y |
|---|---|---:|
| Bliss v2.1.2 (Chocapic13 Shaders edit) | Bliss | 250 |
| Chocapic13 V9.1 Extreme beta 5 | Chocapic13 | 1500 |
| Complementary Reimagined r5.10 | Complementary Reimagined | 192 |
| Complementary Unbound r5.10 | Complementary Unbound | 192 |
| Sildur's Vibrant Shaders v2.02 Extreme | Sildur's Vibrant | 256 |
| Solas-Shader-V3.9 | Solas | 190 |
| photon v1.4 | Photon | 192 |
| AstraLex V93.0 | AstraLex | 192 |
| Shaderpack disabled | Vanilla fallback | — |

These runtime checks verify pack detection, profile selection, option-to-reference resolution, command acceptance, and client blast synchronization. They do not establish temporal or visual parity of the cloud effect. Coverage is limited to the listed versions and exercised settings, not every pack variant or preset.

The standalone GPU check passed seven exact shipped GLSL `2×2 skyFootprint` cases: one homogeneous-sky footprint was accepted, while foreground rejection, sky/foreground boundary, thin cutout silhouette, high-contrast foreground edge, raw opaque-depth disagreement, and out-of-bounds footprint cases were rejected. A separate gameplay-camera-above-cloud-plane check produced `t=-256` and passed the zero-offset guard. This exercises those shader checks, not the complete Iris frame path or in-game opaque-depth GPU resolve.

Fresh verification logs on the final `0.1.3` build report a successful offline Gradle build and `87/87` unit tests across 15 suites (`0` failures, `0` errors, `0` skipped). The final `0.1.3` artifact SHA-256 is `2B47DC491D86FA1767FA62BF7AD4811CC3B8FC3A5080FC7CD2BC3A5483C7406B` (superseding the prior shader-only `0.1.3` artifact `8473D7BBA447724775F3DE8A206B45DE21FE09186A74CCE4EA00DCB3E6C23A48`, which ran `64/64` tests).

No performance measurement was made for this compatibility work.

### Historical scripted image captures

The changed-pixel counts below are from the earlier preliminary generic-profile pass. They are historical scripted A/B captures at `854 × 480`, separate from the live runtime `/tnt 1` checks above; they do not establish visual parity or coverage of all pack variants.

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

## Six-feature integration notes

### Integrated behavior

* **Debris impacts:** A pending secondary impact is confirmed only when its tracked `FallingBlockEntity` successfully places on landing. Pending tickets expire after 300 ticks; limits are four confirmed debris placements per blast per tick and eight per level per tick. A secondary impact does not trigger a cascade.
* **Airburst command:** Operators can use `/tnt air <yield>`. The burst point is three blocks above the targeted block hit; out-of-world, blocked, or fluid-filled points are rejected. Airbursts merge separately from ordinary blasts. Terrain carving and lift use shallow per-pass limits; this is not a strict global two-layer cap. Older deferred-blast records without the airburst field default to ground blasts.
* **Buried-blast surface cue:** A blast classified as buried reuses the established camera shake and adds a short surface response: two or three particle layers above the blast center, ground dust, and smoke. This is a visual cue, not a simulated soil jet.
* **Shock-front reactions:** The front scans loaded sections up to 32 blocks out. Each tick processes only its current front interval: work beyond the per-tick budgets is dropped, not queued for a later stale reaction. Reacted entities are deduplicated per blast.
* **Deep-water blast cue:** Blasts that reach the surface through a continuous water column at least eight blocks deep emit synchronized rising bubbles, followed by surface splashes and mist. These are visual effects; the bubble column does not place fluid blocks.
* **Windows and facades:** The existing loaded-section shock-front sweep also handles cracked brick variants, removal of eligible weaker masonry, selected wooden fixtures, and paired wooden doors, subject to the sweep's existing work and effect caps.

### Integration verification

The final integration build uses Gradle metadata `0.1.3` (`gradle.properties` `version=0.1.3`) and includes the `BlastDestruction.kt` / `BlastMath.kt` / `BlastMathTest.kt` debris-impact radius promotion fix (`impactForLargeFallingBlock`). Its test XML (`build/test-results/test/*.xml`) reports `87/87` unit tests passed across 15 suites, with no failures, errors, or skips. The final built artifact (`build/libs/realistic-tnt-java-0.1.3.jar`) SHA-256 is `2B47DC491D86FA1767FA62BF7AD4811CC3B8FC3A5080FC7CD2BC3A5483C7406B`.

All six gameplay features and the Iris shaderpack compatibility matrix passed fresh runtime verification against this final `0.1.3` build in Minecraft `26.3`:

* **#4 Debris impacts (`run/debris-qa-0.1.3-final.log`):** `DEBRIS_QA_PASS` with verified 1:1 `FallingBlockEntity` landing-to-crater match (`5989,63,6022`, `dug=5`, `radius=2.0`, `poofPackets=1`, plus additional 1:1 landings/craters at `6022,69,5956`, `5989,63,5971`, and `5968,63,5983`) and no cascade.
* **#5, #7, #8, #10 Shared feature QA (`run/feature-qa-all-0.1.3-final.log`, plus isolated #7/#8 pass in `run/feature-qa-78-0.1.3-final.log`):** `FEATURE_QA_DONE scenarios=8 failed=0 result=PASS` covering buried blast and exposed control (`f5-buried`, `f5-exposed-control`), deep-water and shallow-water control (`f10-deep-water`, `f10-shallow-control`), ground control, airburst, and blocked burst point (`f7-ground-control`, `f7-airburst`, `f7-blocked-y-plus-3`), and shockwave chain reactions (`f8-wave-reactions`, firing all four wave events once: `block_tnt_primed`, `primed_tnt_fuse_reduced`, `creeper_ignited`, `end_crystal_removed`, with `controlsSafe=true/true/true`).
* **#14 Facade damage (`run/facade-qa-0.1.3-final.log`):** `FACADE_QA_PASS` across all eight live samples: close masonry removal, cracked-brick transition, glass shattering, both lower and upper halves of a dry paired door, dry wood fence removal, waterlogged fence water preservation, and far-control preservation.
* **Iris shaderpack profiles + vanilla fallback (`run/qa-shaders-0.1.3-final.log`):** `17/17` `QA_PROFILE` checks passed; all eight shaderpacks resolved their expected profile and `activeLayerY` (including Bliss `VOLUMETRIC_CLOUDS` toggle/restore) and accepted `/tnt 1` (`RUNTIME_BLAST_NEW` `id=1..8`), and vanilla fallback passed (`profile=Vanilla`, `activeLayerY=null`).

The prior shader-only local `0.1.3` artifact (`8473D7BBA447724775F3DE8A206B45DE21FE09186A74CCE4EA00DCB3E6C23A48`) is backed up before replacement in the local CurseForge instance. Local build hashes are distinct and not interchangeable.

These results cover only the cases stated here. No performance measurement was made for the shader compatibility work, and this `0.1.3` build has not been published.
