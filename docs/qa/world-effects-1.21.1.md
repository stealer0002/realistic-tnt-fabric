# World effects in Fabric 1.21.1

At f839757 the windowed 14:15:34 capture shows a screen-sized sepia veil,
broken foreground silhouettes and dark sky from about 28 s. The earlier idle
black frames are tracked separately in [the flicker report](black-flicker-1.21.1.md).

The replacement runs at WorldRenderEvents.END before hands and UI. It samples
world color and depth into a separate TextureTarget. It reconstructs distances
with inverse (projection × position) and conventional OpenGL NDC. It never clears
the main target. Each puff is clipped to the visible ray segment. The eye-inside
fade, 96-block size cap, 22-second maximum lifetime and pause guard bound the
effect. Three blasts and two sector-masked waves can contribute. Winter only
grades distant geometry and sky. An active Iris pack skips the pass and retains
particle effects. No shaderpack source patches are installed.

## Depth and camera regressions in 4a4de88

In 1.21.1 Fabulous graphics, LevelRenderer.renderLevel copies the opaque
depth to the translucent target before rendering translucent terrain. The
last pass of vanilla shaders/post/transparency.json blits to minecraft:main.
PostPass.process clears its destination, including depth, before the quad.
Sampling main depth at WorldRenderEvents.END can therefore sample the
compositing plane instead of the world. The effect now reads the translucent
target in Fabulous and main in Fancy. Missing or mismatched targets skip the
pass. This uses existing Minecraft targets and requires no extra depth copy.

GameRenderer.bobView translates the projection before the view rotation.
When the shader assumed a zero eye, moving the projection by 0.19 blocks
horizontally and -0.10 vertically erased all 1,335 affected pixels in the
synthetic blast. Compute the eye from the inverse projection-view matrix
and subtract it from both unprojected samples and camera-relative events.

## Reproducible checks

Run Gradle build runGameTest. With Python, numpy and moderngl available, run
`python tools/qa/world_effects.py` at the repository root. The offscreen test
compiles the actual GLSL, checks uniforms and compares pixel buffers at 512×288.
It compares a translated projection with an equivalent camera-relative event
for both a blast and a wave behind a partial wall. On the RTX 2060 SUPER,
both projections affected 1,335 blast pixels and 1,835 wave pixels respectively.
The test compares masks with a four-pixel tolerance. It does not exercise
Fabric callbacks, Fabulous target selection, reload or final display.

## Pending client QA

- Compare Fancy and Fabulous near a wall with a clear sightline on one side.
  Verify the foreground, hand, hotbar and corners stay clear. Repeat facing away.
  Walk and sprint with view bob on and off. The effect should stay fixed in
  the world, including when changing graphics modes or crossing a waterline.
- Approach the cloud, pause, resume, change worlds, resize and reload resources.
  Check the last puff disappears and no stale frame remains.
- Compare underwater, glass and weather. Translucent surfaces without a depth
  write cannot be distinguished from the background by this one-depth pass.
- Compare the crest to server water, including blocked sectors. Check winter
  transitions and overlapping events. Verify Iris with and without an active pack.
- Follow the separate idle flicker protocol. No live client was started here.
