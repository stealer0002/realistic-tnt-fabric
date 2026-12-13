# Fabric 1.21.1 milestone verification

This branch builds only src/port. Older gameplay sources and assets stay in the
repository for later migration. Use a disposable test world without 26.3 saves.
The milestone adds a wave to the vanilla explosion path. It does not replace
vanilla damage, terrain, sound or particles.

## Automated

With Gradle on Java 25 and a Java 21 toolchain, run
`./gradlew --no-configuration-cache build runGameTest`. Expect two unit tests
and two required GameTests. Check that the remapped jar omits WaveTest.
The packet test uses the registered Minecraft play codecs in memory.
It cannot validate negotiated channels on a connected client.

## Pending client checks

1. Start a Fabric 1.21.1 dedicated server and matching client in a disposable
   world with the milestone jar, Fabric API and Fabric Language Kotlin.
   Enable debug logging for realistic_tnt. Trigger one vanilla TNT in game.
   Expect one expanding blue-white front and a single matching receipt UUID
   in the server log. Check another dimension and a player beyond 128 blocks
   receive no wave. Reconnect and verify there is no stale effect.
2. Observe at ground level and from above. Put a solid wall between the camera
   and half of the ring. The hidden part must not show through the wall.
   Move the camera during the effect. The ring must stay centered in world space.
3. Repeat without Iris, with Iris and shaders off, then with BSL and
   Complementary Reimagined individually. Record exact mod and pack versions.
   Compare shallow water, stained glass, clouds, and near and far terrain.
   Transparent surfaces may not write depth. Record differences separately.
4. Resize, toggle fullscreen and reload resources between events. Check for
   stale buffers, missing waves, changes to HUD/hand blending, or GL errors.

The geometry pass uses the current depth buffer without writing to it.
It does not implement the 26.3 post-processing distortion or separate
opaque and translucent depth sampling. These remain outside this milestone.
