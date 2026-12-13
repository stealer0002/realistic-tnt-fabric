# Shockwave post-process shader depth convention on 1.21.1

## Symptom
Porting `shockwave.fsh` directly from 26.3 (RenderPearl reverse-Z) to 1.21.1 (standard OpenGL depth) would classify every cleared sky pixel (`depth = 1.0`) as geometry (`rawDepth > 1.0e-7`), fail `skyFootprint`, and invert the translucent-vs-opaque check (`rawDepth > opaqueDepth + 1e-6`), breaking mushroom cloud occlusion, sky distortion, and tsunami depth testing.

## Cause
Minecraft 26.3 uses reverse-Z (`1.0` near, `0.0` far/sky), whereas Minecraft 1.21.1 uses standard OpenGL depth (`0.0` near, `1.0` far/sky, NDC `[-1, 1]`). In `src/client/resources/assets/realistic_tnt/shaders/post/shockwave.fsh:61,196,1208,1216-1219`, sky and translucent comparisons were hardcoded for reverse-Z even though `tnt_view_position` already switched on `CameraPosAndZMode.w`.

## Fix
- Set `CameraPosAndZMode.w = 0.0` in `src/port/kotlin/dev/realistictnt/port/client/ShockwaveRenderer.kt`.
- Added `tnt_is_geometry(float d)` and `tnt_is_closer(float a, float b)` in `src/port/resources/assets/realistic_tnt/shaders/post/shockwave.fsh:60-69` switching cleanly on `CameraPosAndZMode.w`, and replaced all bare `TNT_SKY_DEPTH` and translucent depth comparisons.
- Matched `ShockwaveRenderer`'s opaque-depth FBO internal format to `mainRenderTarget.depthTextureId` (`GL_DEPTH_COMPONENT24` / `GL_DEPTH24_STENCIL8` / `GL_DEPTH_COMPONENT32F`) so `glBlitFramebuffer(GL_DEPTH_BUFFER_BIT)` succeeds across drivers.

## Verification
- Automated: `./gradlew --no-daemon --no-configuration-cache build runGameTest` (includes `ShockwaveRendererTest` covering the 880-byte std140 UBO layout, standard OpenGL depth reconstruction, and shader resource checks).
- Live client QA (pending GUI session): trigger `/tnt 100` behind glass/water and over open sky on 1.21.1 (vanilla Fancy, Fabulous, and Iris shaderpack) and confirm shock ring refraction, fireball/mushroom occlusion behind solid blocks vs visibility through glass/water, and no sky artifacts.
