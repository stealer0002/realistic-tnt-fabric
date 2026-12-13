# Pending Live-Client GUI QA Checklist (Minecraft 1.21.1, PR #23)

1. Follow [world effects](world-effects-1.21.1.md) for Fancy, Fabulous, Iris,
   resource reload and occlusion. Recheck with small, medium and large events.
2. Follow [idle isolation](black-flicker-1.21.1.md) before reintroducing HUD
   callbacks. The current build does not apply cloud deformation, Iris shader
   patches, camera shake or a fallback mesh.
3. Verify delayed audio, wall echo, muffle recovery and duplicate sound suppression.
4. Verify winter, snow, ash, rain and Geiger audio independently of the HUD.
5. In a separate run with `-Drealistic_tnt.hud=true`, test the radiation overlay,
   Geiger dial and detonator HUD.
6. **Tactical Notebook & Bomb Assembly Table (`HoloPanel`):**
   - Open Tactical Notebook (`K` or right-click) and verify world-space hologram rendering (both vanilla and Iris), ordnance cycling with thumbnails/flags/anthems, pan/zoom/target/LOD/fallout map colors, settings persistence (`SaveTacticalRemotePayload`), and disabled launch button placeholder.
   - Open Bomb Assembly Table and craft a Tactical Notebook via `AssembleOrdnancePayload`, confirming recipe filtering matches registered outputs.
7. **Multiplayer:**
   - Verify client join/disconnect/dimension-change resets all active waves, clouds, fallout, winter, and hologram state cleanly with no stale packets or audio loops.
