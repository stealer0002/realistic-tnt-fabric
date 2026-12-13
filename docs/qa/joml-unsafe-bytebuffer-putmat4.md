# JOML Matrix4f.get(int, ByteBuffer) segfaults on heap ByteBuffer under JDK 21

## Symptom
Running `:test` crashed the JVM with `EXCEPTION_ACCESS_VIOLATION (0xc0000005)` inside `org.joml.MemUtil$MemUtilUnsafe.put(Matrix4f, int, ByteBuffer)` when `ShockwaveRenderer.putMat4` serialized matrices into a heap `ByteBuffer`.

## Cause
JOML 1.10.5's `MemUtilUnsafe.put(Matrix4f, int, ByteBuffer)` reads the native buffer address (`0L` for non-direct buffers) and passes it directly to `sun.misc.Unsafe.putLong`, writing to a null pointer (`src/port/kotlin/dev/realistictnt/port/client/ShockwaveRenderer.kt:555`).

## Fix
Replaced `m.get(pos, buf)` in `ShockwaveRenderer.putMat4` with explicit column-major `buf.putFloat(m.m00()..m.m33())` calls, avoiding `Unsafe` entirely and working identically on both direct and heap `ByteBuffer`s.

## Verification
- Run `./gradlew --no-daemon --no-configuration-cache build runGameTest` (`ShockwaveRendererTest.uboLayoutMatchesShockwaveUniformsBlock` verifies exact 880-byte column-major serialization with zero JVM crash).
