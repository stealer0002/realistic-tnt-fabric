# QA: additive entity impulses for blasts, firestorms, and tsunamis (26.4)

- **Symptom:** Blast shockwaves, thermobaric suction, firestorm inflow winds, and tsunami waves overwrite a player's client velocity with stale server `deltaMovement` (rubber-banding / cancelling movement), stomp a flying creative player's velocity during shockwaves and tsunamis, and fail to push a player-controlled boat/mount.
- **Cause:** In 26.4, `ServerPlayer.canSimulateMovement()` is `false` on the server, and vanilla explosions switched to `ClientboundAddEntityMotionPacket(entity.id, impulse)` targeting `entity.getControllingPassengerOrSelf()`. `BlastDestruction.shockwave`, `BlastDestruction.tickSuction`, `FireEngine.storm`, and `TsunamiEngine.pushEntities` still called `entity.push(...)` + `ClientboundSetEntityMotionPacket(entity)`, and `shockwave`/`pushEntities` sent velocity packets even for flying creative players.
- **File:line:** `src/main/kotlin/dev/realistictnt/WorldOps.kt:39-55`, `src/main/kotlin/dev/realistictnt/BlastDestruction.kt:1836-1848,1945-1959`, `src/main/kotlin/dev/realistictnt/FireEngine.kt:224`, `src/main/kotlin/dev/realistictnt/TsunamiEngine.kt:1344-1352`
- **Fix:** Add shared `WorldOps.applyEntityImpulse` mirroring vanilla 26.4 `ServerExplosion.hurtEntities` (sends `ClientboundAddEntityMotionPacket` to `controllingPassengerOrSelf` when `ServerPlayer`, calls `entity.push` only if `entity.canSimulateMovement()` or non-player controlled), use it across blast shockwave, thermobaric suction, firestorm inflow, and tsunami push, and guard knockback with `if (!flyingCreative)`.
- **Commits:** `ace4e69`, `2a58374`

## Steps
1. In survival, stand ~20 blocks from `/tnt 100` (and again while riding a boat/horse) — verify knockback adds cleanly to movement without rubber-banding.
2. In creative while flying, trigger `/tnt 1000` nearby and a tsunami — verify flight velocity is not zeroed or pushed.
3. Detonate a Trocano (thermobaric suction) and a coastal nuke (tsunami) in survival — verify pull/wave push feels smooth.

## Pass
- Survival players and ridden mounts receive smooth additive impulses from shockwaves, suction, firestorms, and tsunamis.
- Flying creative players stay unaffected by knockback packets (while still receiving visual shock impact).
