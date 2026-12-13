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

## Reproducible checks

Run Gradle build runGameTest. With Python, numpy and moderngl available, run
`python tools/qa/world_effects.py` at the repository root. The offscreen test
compiles the actual GLSL, checks uniforms and compares pixel buffers at 512×288.
It does not exercise Fabric callbacks, Mojang resource reload or final display.

## Pending client QA

- Compare Fancy and Fabulous near a wall with a clear sightline on one side.
  Verify the foreground, hand, hotbar and corners stay clear. Repeat facing away.
- Approach the cloud, pause, resume, change worlds, resize and reload resources.
  Check the last puff disappears and no stale frame remains.
- Compare underwater, glass and weather. Translucent surfaces without a depth
  write cannot be distinguished from the background by this one-depth pass.
- Compare the crest to server water, including blocked sectors. Check winter
  transitions and overlapping events. Verify Iris with and without an active pack.
- Follow the separate idle flicker protocol. No live client was started here.
