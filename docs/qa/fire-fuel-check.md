# QA: realistic fire ember ignition checks actual flammability

- **Symptom:** Wind-blown embers in `FireEngine` can ignite bare stone/non-flammable surfaces as if they touched fuel.
- **Cause:** `FireEngine.touchesFuel` checked `reg.get(st.block) != null`, but Fabric's `FlammableBlockRegistry.get(Block)` never returns `null` (it returns `Entry(0, 0)` for non-flammable blocks), making the condition always `true`.
- **File:line:** `src/main/kotlin/dev/realistictnt/FireEngine.kt:131`
- **Fix:** Check `reg.get(st.block).igniteOdds > 0` instead of `!= null`.
- **Commit:** `133142a`

## Steps
1. Start a fire next to a stone/cobblestone area with `realistic_fire` enabled and no wood/leaves nearby.
2. Observe ember landing spots downwind, then compare against a wood/forest area downwind.

## Pass
- Embers ignite air blocks next to flammable fuel (logs, planks, leaves, lava-ignitable blocks) and do not ignite bare stone.
