# QA: opaque-depth split preserves WaterMaskSampler (26.4)

- **Symptom:** With classic transparency (OIT off) and an active blast or tsunami once `ShockwaveRenderer` is compiled, translucent terrain/water after `executeSolid` runs without `WaterMaskSampler` bound on the resumed `RenderPass`.
- **Cause:** In 26.4, `LevelRenderer.lambda$addMainPass$0` binds `WaterMaskSampler` (`this.targets.waterMask.get().getColorTextureView()`) before `executeSolid`, and `assets/minecraft/shaders/core/terrain.fsh` samples it during `executeClassicTransparency`. `OpaqueDepthMixin` closed the pass to copy opaque depth and only called `RenderSystem.bindDefaultUniforms(resumed)`, dropping `WaterMaskSampler`.
- **File:line:** `src/client/java/dev/realistictnt/client/mixin/OpaqueDepthMixin.java:27-39`
- **Fix:** Shadow `LevelTargetBundle targets` and re-bind `WaterMaskSampler` (`ClampToEdge` + `FilterMode.NEAREST`) on `resumed` right after `RenderSystem.bindDefaultUniforms(resumed)`.
- **Commit:** `09cbf29`

## Steps
1. Open a 26.4 creative world next to water and glass with OIT / fabulous-style transparency off (classic transparency) and no shaderpack.
2. Trigger `/tnt 1000` near the water (or a tsunami) so `ShockwaveRenderer.needsOpaqueDepth()` returns `true`.
3. Look through water and translucent blocks while the shockwave/mushroom cloud renders.

## Pass
- No RenderPearl / OpenGL / validation error in `latest.log` about unbound `WaterMaskSampler`.
- Water and translucent terrain render normally alongside the shockwave pass.
