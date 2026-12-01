# Realistic TNT 0.1.3 development notes

This checkout builds on 0.1.2 (commit `a9fcfb7`) for Fabric, Minecraft 26.3 and Java 25. Several local builds share the 0.1.3 version number. Compare jar hashes when reproducing reports.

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

With an active pack, the final shockwave pass backtracks a sky sample across a synchronized spherical wave projected onto the dimension's cloud altitude. The depth buffer must indicate sky at both ends. Nearby roofs therefore occlude the effect. Other sky details within the shell, including the sun, may also shift. This is an image-space displacement with a reference altitude. Shaderpack weather parameters, cloud density and cloud shadows still belong to the pack. Turn the pack off to resume vertex displacement of vanilla cloud geometry. The public Iris API is queried live so pack changes take effect in the running client.

The pack profiles inspect the active pack's exposed settings and choose an effective reference altitude. This is image-space sky displacement at that altitude; it does not deform the pack's cloud density or weather simulation. A pack without a stable world-Y mapping uses the configured vanilla cloud height as a reference. Defaults below describe the profile logic, not every customized configuration:

| Pack profile | Effective default mode and reference height |
|---|---|
| AstraLex v93 | `REALISTIC_CLOUDS=1` (ray-marched clouds): vanilla cloud height; mode `0` also uses vanilla geometry/height, other modes are unsupported. |
| Bliss v2.1.2 Chocapic13 Shaders edit | Volumetric, first enabled layer: world Y `250` (then `500` or `2000` if lower layers are disabled). |
| Chocapic13 V9.1 | Volumetric clouds: world Y `1500` (base volume; higher cirrus is not the selected layer). |
| Complementary Reimagined r5.x | Cloud style `1`, default lower layer: world Y `192` (adjusted by vanilla cloud-height setting; double layer is optional). |
| Complementary Unbound r5.x | Cloud style `3`, default layer: world Y `192` (adjusted by vanilla cloud-height setting). |
| Photon v1.4 | Atmospheric clouds: vanilla cloud height as reference; with blocky clouds enabled, use the lower enabled blocky layer, default world Y `192`. |
| Sildur's Vibrant v2.02 | Mode `3` volumetric clouds: world Y `256`; modes `1`/`2` use vanilla height, `0` disables clouds. |
| Solas Shader V3.9 | Volumetric and planar defaults: world Y `190` (`VC_HEIGHT`); planar-only falls back to vanilla height. |

The earlier changed-pixel counts below came from a preliminary generic-profile pass. They are historical scripted A/B capture results, not normal in-game command tests or live pack-variant coverage. Scripted inputs controlled blast and synchronization state; normal command tests must be reported separately. Testing covered the pack versions named below, not every release, preset, or configuration. No performance measurement is claimed for this cloud compatibility work.

Historical scripted A/B capture counts (854 × 480 frame):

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
