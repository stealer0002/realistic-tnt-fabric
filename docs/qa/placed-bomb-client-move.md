# QA: placed heavy ordnance does not crash client tick (26.4)

- **Symptom:** Lighting a placed heavy ordnance block (MOAB, Trocano, Castle Bravo, GBU-43, RDS-37, Mk 16, SC-500) throws `IllegalStateException("Attempted to move entity on a logical side not permitted to simulate movement")` on the client tick in dev/IDE (`runClient`), and fights server position sync in production.
- **Cause:** Minecraft 26.4 added `MoveSimulationType` (default `AUTHORITATIVE_SIDE`) and asserts in `Entity.move` that the logical side is permitted to simulate movement. `OrdnanceEntitySupport.tickPlacedCommon` called `entity.move(MoverType.SELF, entity.deltaMovement)` before the `if (level is ServerLevel)` check.
- **File:line:** `src/main/kotlin/dev/realistictnt/OrdnanceEntities.kt:87-96` (called by `OrdnanceEntities.kt:251` and `MoabEntity.kt:159`)
- **Fix:** Move gravity, `entity.move(MoverType.SELF, ...)`, and damping inside `if (level is ServerLevel)` so the server simulates placed ordnance movement and syncs to clients.
- **Commit:** `09cbf29`

## Steps
1. Start a 26.4 client (`runClient` or standard launcher) in a creative world.
2. Place a Trocano, MOAB, Castle Bravo, and SC-500 block.
3. Ignite each with flint and steel (and one with the remote detonator) and let it burn down to detonation.

## Pass
- No `IllegalStateException` on client tick; each bomb sits smoothly until detonation and leaves its expected crater/blast.
