# Black-frame screen flicker investigation and Tactical Notebook render fix (1.21.1)

## Symptom
- On a vanilla Fabric 1.21.1 client (`HEAD 314cfc1`, no Iris/Sodium, `fullscreen:true`, `enableVsync:true`, 1920x1080 @ 100 Hz on NVIDIA GeForce RTX 2060 SUPER driver `32.0.16.1088` with NVIDIA Overlay active), full 100% black frames (`RGB(0,0,0)` — **including the entire hotbar and first-person hand**, while the NVIDIA FPS overlay remained visible on top) appeared:
  - Sparsely (~every 1–6s) even when standing still with no blast, no Tactical Notebook open, and no mod item held (`f9-0.png`, `f109-0.png`, and video `t = 0–7s`, `t = 59–61s`).
  - At a much higher, strictly periodic 20 Hz rate (every 3rd frame in a 60 fps recording: `669, 672, 675, 678, 681, 684, 687`, `798..810`, `1053..1062` — exact `50 ms` intervals) while the Tactical Notebook hologram was open (`t = 7.8–20.5s`).
  - **0 black frames** occurred during the entire `13.6s` active blast (`t = 61.0–74.6s`) when `ShockwaveRenderer` ran and GPU load dropped FPS below the 100 Hz VSync ceiling.

## Root Cause (Two-Part Finding)

### 1. Whole-screen black frames including hotbar (post-`glfwSwapBuffers` presentation layer)
- A live OpenGL diagnostic probe hooked at `Window.updateDisplay` (`HEAD`, immediately before `RenderSystem.flipFrame` / `glfwSwapBuffers`) sampled both `mainRenderTarget` (`GL_COLOR_ATTACHMENT0`) and the default backbuffer (`GL_BACK`) across `841` frames (`300` idle + `541` with `TacticalRemotePanel` open) in the exact same `fullscreen:true` + `enableVsync:true` configuration:
  - **Before fix (`314cfc1`):** `idleFrames=300 idleMainBlack=0 idleBackBlack=0 maxIdleDtMs=60.12 | holoFrames=541 holoMainBlack=0 holoBackBlack=0 maxHoloDtMs=282.94 | glErrors=0`
  - **After fix:** `idleFrames=300 idleMainBlack=0 idleBackBlack=0 maxIdleDtMs=27.21 | holoFrames=541 holoMainBlack=0 holoBackBlack=0 maxHoloDtMs=79.33 | glErrors=0`
- Neither `mainRenderTarget` nor `GL_BACK` ever contained a black frame prior to `glfwSwapBuffers()`, and OpenGL reported zero errors.
- Idle black frames also occurred 38 seconds before the Tactical Notebook was ever opened (`13:16:11`, `13:16:22`), when zero OpenGL calls from our mod execute (`ShockwaveRenderer`, `OpaqueDepthMixin`, `HoloPanelRenderer`, `renderFallbackRing`, and all HUD renderers return immediately without GL calls).
- In the 60 fps capture, `60/86` black frames fell on exact `n % 3 == 0` (`50 ms = lcm(1/60s, 1/100s)`). This matches the known Windows 11 DWM Multi-Plane Overlay (MPO) / NVIDIA OpenGL-on-DXGI Swapchain exclusive-fullscreen + VSync presentation desync (especially with NVIDIA Overlay active).
- **Recommended client/driver mitigation for exclusive-fullscreen flicker:** toggle Windowed/Borderless (`F11` / `fullscreen:false`), disable VSync or NVIDIA Overlay, or set NVIDIA Control Panel → *Vulkan/OpenGL present method* to *Prefer native* (or disable Windows MPO).

### 2. Mod client-render hazards that caused 20 Hz frame-pacing stalls (`282.94 ms`) and amplified the flicker while the Tactical Notebook was open
- `src/port/kotlin/dev/realistictnt/port/client/holo/HoloPanelRenderer.kt:40-42`: called `consumers.endBatch()` on Minecraft's shared `MultiBufferSource.BufferSource` (`ctx.consumers()`) inside `WorldRenderEvents.AFTER_TRANSLUCENT`, prematurely flushing unrelated vanilla world render batches mid-frame.
- `src/port/kotlin/dev/realistictnt/port/client/holo/StrikeMapView.kt:188-229`: ran a full `128x128` CPU redraw + synchronous `DynamicTexture.upload()` (`glBindTexture` + `glTexSubImage2D`) **inside `AFTER_TRANSLUCENT`** with no tick debounce on `LodMapClient.revision` or `FalloutMapClient.revision` (causing 20 Hz GPU texture uploads while LOD tiles streamed in), without guaranteeing `GL_TEXTURE0` before `DynamicTexture.bind()`, and without releasing the `DynamicTexture`/`NativeImage` on `CLIENT_STOPPING`.
- `src/port/kotlin/dev/realistictnt/port/client/holo/TacticalRemotePanel.kt:162-170` & `ExploredMap.kt:18,70-83`: called `repeat(8) { ExploredMap.refreshAround(..., radius = 0) }` synchronously every tick (bypassing `ExploredMap`'s bounded queue and stacking 8 extra full-chunk scans on top of `ExploredMap.onClientTick`), spiking render-thread frame time up to `282.94 ms`.

## Fix
1. **`HoloPanelRenderer.kt`**: Switched to a dedicated `MultiBufferSource.BufferSource` backed by `ByteBufferBuilder(65536)` with `close()` called on `ClientLifecycleEvents.CLIENT_STOPPING`, so `AFTER_TRANSLUCENT` never flushes Minecraft's shared world `BufferSource`.
2. **`StrikeMapView.kt`**:
   - Separated interactive view changes (`centerX`, `centerZ`, `zoom`, `cache`, initial texture) from background data revisions (`cache.revision`, `LodMapClient.revision`, `FalloutMapClient.revision`) via `shouldRedraw(...)`, debouncing all background revisions to `DATA_REDRAW_INTERVAL_TICKS = 10L` (0.5s).
   - Added `prepareTexture(tick)` invoked during `TacticalRemotePanel.onTick()` so background map texture redraws and uploads execute on the client tick phase rather than inside `AFTER_TRANSLUCENT`.
   - Wrapped `tex.upload()` in `uploadSafely()` saving/restoring `GL_ACTIVE_TEXTURE` around `RenderSystem.activeTexture(GL13.GL_TEXTURE0)` so `DynamicTexture.bind()` cannot clobber non-zero texture units (e.g. lightmap).
   - Added `StrikeMapView.close()` wired to `ClientLifecycleEvents.CLIENT_STOPPING` in `WaveClient.kt`.
3. **`ExploredMap.kt` & `TacticalRemotePanel.kt`**: Lowered `ExploredMap.MAX_CHUNKS_PER_TICK` from `8` to `4` and replaced the 8 synchronous `refreshAround(..., 0)` calls in `TacticalRemotePanel.onTick()` with bounded `ExploredMap.enqueueIfLoaded(...)` (4 chunks/tick), cutting worst-case Notebook frame-time spikes from `282.94 ms` to `79.33 ms` (`3.6x` improvement).

## Verification
- Unit tests (`HoloAndMapTest.strikeMapDebouncesBackgroundDataUpdatesButRedrawsImmediatelyOnViewChange`) + full headless `./gradlew --no-daemon --no-configuration-cache build runGameTest`.
- Live 1.21.1 client OpenGL probe (`841` frames, `fullscreen:true`, `enableVsync:true`, idle + open `TacticalRemotePanel`): `0` black frames in `mainRenderTarget`, `0` black frames in `GL_BACK`, `0` GL errors, `maxIdleDtMs: 60.12 ms -> 27.21 ms`, `maxHoloDtMs: 282.94 ms -> 79.33 ms`.
- In-game QA: open Tactical Notebook in `fullscreen:false` (F11) and `fullscreen:true` (with NVIDIA *Prefer native* or VSync/Overlay off) — map pans/zooms smoothly, LOD tiles stream in without 20 Hz hitching, and screen stays free of black flickers.

## Windowed reproduction after f839757

The 14:15:34 desktop recording still shows black game-area frames in windowed
mode before the blast (1.85, 3.37, 7.63, 13.92, 26.02 s). The prior probe did
not establish a driver cause. It sampled a different run before presentation.
The lower notebook latency is a separate result.

Isolation baseline removes the renderLevel wrapper, opaque copy, camera shake,
cloud override, Iris patch injections and fallback ring. HUD is opt-in via
-Drealistic_tnt.hud=true. Use -Drealistic_tnt.noPanel=true and
-Drealistic_tnt.noPost=true together for the graphics baseline. Compare the
same idle view for 90 s with and without the mod. Enable only the panel, then
only post, then HUD separately. Record the game region and match timestamps
to pre-swap samples. Repeat windowed and fullscreen with VSync held constant.
Do not declare the flicker fixed without a clean capture. Live checks pending.
