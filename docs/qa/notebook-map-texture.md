# QA: notebook map GPU texture reuse and shutdown cleanup (26.4)

- **Symptom:** Dragging the Tactical Notebook map allocates and destroys a new GPU texture and `ExternalTextureProvider` on every frame (risking GPU thrashing and RenderPearl use-after-close), and the shared `TextureResources` + CPU `NativeImage` leak on client shutdown.
- **Cause:** 26.4 removed `DynamicTexture`. The initial port called `gpu?.close()`, `TextureResources.from2dImage(...)`, and `textureManager.registerProvider(...)` on every redraw. After reusing one texture in `09cbf29`, `ExternalTextureProvider.releaseTexture` in 26.4 is a no-op, so `TextureManager` never closes the GPU texture or CPU `NativeImage` on exit.
- **File:line:** `src/client/kotlin/dev/realistictnt/client/holo/StrikeMapView.kt:221-222,295-330`, `src/client/kotlin/dev/realistictnt/client/RealisticTntClient.kt:203-207`
- **Fix:** Allocate `TextureResources.from2dImage` and register `ExternalTextureProvider` once, rewrite pixels in-place via `pixels.writeToGpuTexture(...)` on subsequent redraws (`09cbf29`), and add `StrikeMapView.close()` invoked from `ClientLifecycleEvents.CLIENT_STOPPING` (`e0815d0`).
- **Commits:** `09cbf29`, `e0815d0`

## Steps
1. Open the Tactical Notebook in a 26.4 world and drag/zoom the map continuously for ~15 s.
2. Close and reopen the notebook, drag again, then quit the game cleanly.
3. Inspect `latest.log`.

## Pass
- Map pans smoothly with no flicker, stutter, or RenderPearl closed-texture errors.
- Client shuts down cleanly with no GPU/NativeImage leak warnings.
