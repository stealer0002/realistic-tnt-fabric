# Realistic TNT 0.1.4.2: Bug fixes

Realistic TNT `0.1.4.2` is a bug-fix release on top of `0.1.4.1` for **Fabric**, **Minecraft 26.3** and **Java 25**. Same dependencies as `0.1.4.1`.

## Fixes

- **Black blocks after a blast.** Big craters could stay pitch black after the explosion (the smoke looked fine). The blast edits chunks directly for speed and skipped Minecraft's update of where sky light starts, so the relight still lit the chunk from the old ground level. Sky light now reaches the crater floor.
- **Wrong light saved with the world.** If a blasted chunk unloaded before its queued relight ran, the bad light was saved for good. Such chunks are now relit from scratch the next time they load.
- **Ghost light.** Torches, lanterns and glowstone destroyed by a blast kept lighting the empty air around them. Their glow now goes out with them.

Craters that already went black in older versions stay dark until those chunks are rebuilt; new blasts are fixed.
