# Realistic TNT — Java Edition (Fabric 26.3)

A full port of the mechanics and effects of [stealer0002/horizon-realistic-tnt](https://github.com/stealer0002/horizon-realistic-tnt) to **Minecraft 26.3 (Fabric + Kotlin)**.

## Implemented features
- **Blocks and items:** 7 valued TNT blocks (`tnt_x2` to `tnt_x1000000`), recipes, loot tables, a creative tab and a remote detonator (`realistic_tnt:detonator`) that links through `minecraft:custom_data` (up to 64 TNT, fixed 100-tick fuse).
- **`/tnt <n>` command:** OP level 2, `1..200000`, 128-block range.
- **Blast mechanics and destruction:** unlimited cube-root scaling, TNT mass fusion (`MAX_FOLD`), merging of nearby blasts (`MERGE_TICKS`), progressive crater carving in rings, rim, slump, thermal cooking (`Heat`/`scorch`), fire (`ignite`), flying debris (`FallingBlockEntity`, capped by `MAX_FALLING`), secondary impacts, a shockwave (damage and knockback), and on-demand persistent destruction for chunks that were unloaded during megablasts (`DeferredBlastData` + the per-chunk attachment `realistic_tnt:applied_blasts`).
- **Extended fuses:** an action-bar countdown and chunk retention through the custom ticket `realistic_tnt:fuse`.
- **S2C networking + base effects (Layer 1, `src/client`):**
  - Client-side particles without the 32-block limit (`burst`, `plume`, `dust_ring`, `smoke_trails`, `crumbs`, and impact/slump/ejecta puffs).
  - 3D audio delayed by the shockwave's travel speed (15 `.ogg` events across 4 tiers), ear ringing (`blast.ringing`), temporary muffling of outside sounds, and suppression of the redundant `minecraft:entity.generic.explode`.
  - Per-frame camera shake at the initial impact and when the shockwave arrives (`CameraShakeMixin`).
- **Native 26.3 post-processing (Layer 2, RenderPearl):**
  - A GLSL 330 shader (`assets/realistic_tnt/shaders/post/shockwave.fsh`) run through `RenderPipeline` + `CommandEncoder` + `RenderPass` in `GameRenderer.renderLevel`, after the world pass and before the hand/3D HUD.
  - Up to 3 simultaneous blasts (`WAVE_SLOTS = 3`), a volumetric fireball and mushroom cloud occluded by the `mainRenderTarget`'s Reverse-Z depth buffer, a Wilson condensation ring, a dust skirt, shockwave refraction with chromatic aberration, ground glow, and flash/afterimage.
  - Zero GPU cost when no blast is active, and a graceful fallback to Layer 1 if the pipeline cannot be initialized.

## Configuration (`config/realistic_tnt.conf`)
Besides the destruction and fuse parameters (`ESCAPE_SPEED`, `MAX_FOLD`, `HOLD_CHUNKS`, `BREAKS_AT`, `SCORCH`, `FIRE`, `KNOCKBACK`, `MAX_FALLING`, `DEFERRED_CHUNKS`), the mod supports:
- `LIFT_YIELD` (`> 0`, default `4.0`): minimum TNT yield for the shockwave to rip blocks off the landscape beyond the crater.
- `DEBRIS_PERCENT` (`0` to `100`, default `5`): percentage of broken blocks thrown in `big` blasts (surface blasts throw only light blocks and raise plenty of dust; buried blasts also launch dirt and rock).
- `LIFT_THROWS` (`>= 0`, default `20`): maximum number of blocks thrown into the air per step of the shockwave ring.
- `MAX_THROW_SPEED` (`> 0` up to `3.9`, default `1.6`): speed cap, in blocks/tick, for blocks thrown by the blast and by `lift`.
- `MUSHROOM_MIN_YIELD` (`> 0`, default `1000.0`): minimum TNT yield at which the mushroom cloud and condensation ring start to appear.
- `MUSHROOM_FULL_YIELD` (`> 0`, default `5000.0`): TNT yield at which the mushroom cloud and condensation ring reach full strength.
- `TSUNAMI` (`true` or `false`, default `true`): generates directional tsunamis when blasts happen in or near deep water (with coastal breaking, foam, damage and shoreline erosion).
- `TSUNAMI_MIN_YIELD` (`> 0`, default `10.0`): minimum TNT yield needed to form a tsunami.
- `TSUNAMI_MAX_HEIGHT` (`2` to `64`, default `18`): maximum height of the tsunami crest above water level.
- `TSUNAMI_FLOOD` (`true` or `false`, default `true`): leaves real flooding in the coastal zone the tsunami crosses (flooded basins, puddles and receding runoff).
- `TSUNAMI_SHADER` (`true` or `false`, default `true`): renders the tsunami volumetrically with a curling crest, white foam, turquoise subsurface glow and spray mist.
- `VOLUMETRIC_CLOUDS` and `CLOUD_PUSH_MIN_YIELD`: **removed in Claude M18.** The volumetric sky clouds were taken out of the mod at the user's request. Old config files with these keys still load, and the keys are ignored.
- `DEFERRED_CHUNKS` (`true` or `false`, default `true`): automatically applies the crater, rim, scorch, surface removal and fire when chunks that were unloaded during giant blasts load for the first time (including after a server/world restart).
- `TNT_FLASH` (`0.0` to `2.0`, default `1.0`): `0` turns off the screen flash and afterimage entirely (photosensitivity).
- `TNT_DISTORTION` (`0.0` to `2.0`, default `1.0`): strength of the shockwave refraction and heat distortion.
- `TNT_DETAIL` (`0`, `1` or `2`, default `1`): raymarching quality (`0` fast, `1` balanced, `2` fine).

## Technical notes (26.3 graphics spike)
- **Uniform delivery:** done directly through a `std140` UBO in a `MappableRingBuffer` bound to a `RenderPipeline`, with `ShaderManager` indexing `assets/realistic_tnt/shaders/post/shockwave.fsh`.
- **Depth occlusion:** in 26.3 the `mainRenderTarget`'s `depthTexture` is already created with `USAGE_TEXTURE_BINDING` (`15`) and uses **Reverse-Z** (`0.0` for sky/cleared background, `1.0` at the near plane). This is handled directly in the view-space position reconstruction.
- **Shaderpack / Iris compatibility:** this pass runs on the vanilla framebuffer before the HUD. With mods that replace the world pipeline (such as Sodium + Iris with an active shaderpack), Layer 1 (particles, audio, shake and destruction) keeps working fully even if the main framebuffer diverges from the vanilla flow. *(Update M30: with Iris shaderpacks the post-processing pass also renders correctly; see the M30 section below.)*

## Blast realism fixes (Claude M17a, 2026-11-27)

> **Scope:** this round **only fixed bugs**. No constant, `core/` formula or config parameter was tuned, and the golden parity with the Rust code (`GoldenTest` + `golden.json`) still passes. The original Rust mod (`~/horizon-mods-dev/tnt-tooling/realistic_tnt/src/lib.rs`, `destruction.rs`) was used as the behavioral reference.

### How the fixes were found
1. Five parallel audits, one per subsystem: detonation/yield, destruction passes, shockwave/entities/fuse, deferred chunks/tsunami, and client sync. Each one compared the Java port against the Rust code.
2. Every finding went through an adversarial verifier, which reread the code, disassembled the Minecraft 26.3 bytecode when needed, and tried to refute it.
3. Only findings confirmed as a **real, in-scope bug** were applied. The rejected ones are listed further down so they are not "fixed" by mistake.

### Applied fixes

| # | In-game problem | Cause | Fix | Files |
|---|---|---|---|---|
| 1 | Valued TNT (e.g. `tnt_x1000`) **burned by fire** exploded as **1 TNT**. | `FireBlock.checkBurnOut` replaces the block with fire/air **before** calling `TntBlock.prime`, so `TntBlockMixin` no longer saw the `ValuedTntBlock` and did not attach the `WORTH`. In Rust, `on_caught_fire` lights it with its full value. | New `FireBlockMixin` (`@WrapOperation` on `TntBlock.prime` inside `checkBurnOut`, with `@Local BlockState`) that stores the burned state in `ValuedTntBlock.BURNT_STATE`. `TntBlockMixin` uses that state when the block is already gone. | `mixin/FireBlockMixin.java` (new), `mixin/TntBlockMixin.java`, `ValuedTntBlock.kt`, `realistic_tnt.mixins.json` |
| 2 | TNT lit **by an explosion** (valued TNT hit by a small blast, or chained TNT) got a **stretched mass fuse with a countdown** (x1000 ≈ 20 s) instead of exploding 0.5–1.5 s later. | The `ENTITY_LOAD` hook (`FuseController.onEntityLoad`) follows **every** `PrimedTnt` created. In Rust, `tnt_primed` does not fire for TNT lit by an explosion. | `lightValuedBlock` in the small-blast branch, `ValuedTntBlock.wasExploded` and `ServerExplosion.interactWithBlocks` (chained vanilla TNT) now run inside `FuseController.withFixedFuseSuppress`, which now accepts nested calls (it restores the previous value). Fire, flint and steel, redstone, arrows and dispensers still stretch the fuse as before. | `BlastEngine.kt`, `ValuedTntBlock.kt`, `FuseController.kt`, `mixin/ServerExplosionMixin.java` |
| 3 | In big blasts with a large vanilla radius (e.g. `/tnt 1000`, radius 40, vanilla reach 80), entities between 10 and 2×radius blocks took **vanilla damage on tick 0 and then the shockwave damage**: double damage, and death came before the shock front. | `BlastEngine.allowDamage` only cancelled vanilla damage from `big` blasts up to a fixed **10 blocks**, a value that only holds for the radius of 1 TNT. | `ServerExplosionMixin` publishes the real reach (`2 × radius`) in `BlastEngine.vanillaReach` during `hurtEntities`. The cancellation uses `max(10, reach + 1)`. Outside `hurtEntities` the old behavior is kept. | `BlastEngine.kt`, `mixin/ServerExplosionMixin.java` |
| 4 | With `DEFERRED_CHUNKS=false`, a chunk that was unloaded when the ring passed was **skipped forever** in that pass, even after reloading. This left a straight 16-block "notch" in the crater, rim, scorch, lift or fire. | The "missed chunk" bookkeeping (`markChunkMissed`/`isChunkMissed`) was always applied, but only the deferred engine (off in this case) repaired it later. | This bookkeeping now only applies when a deferred record exists (`deferredChunks && deferredUid > 0`), with the helpers `defers`, `noteMissed` and `skipsMissed`. Without deferral, the ring processes the chunk again when it loads, as in Rust. | `BlastDestruction.kt`, `core/BlastMath.kt` (`markChunkMissed` now returns `Boolean`) |
| 5 | The deferred pass **reapplied rim/lift/cooking** on columns the live pass had already done. Result: a double-height rim, ground ripped up twice and gravel→tuff→blackstone, in a chunk-sized band where the live front was when the chunk unloaded, the blast expired (`lifeTicks`/`MAX_BLASTS`) or the server restarted. | `carveChunk`/`scorchChunk`/`rimChunk`/`liftChunkDeferred`/`igniteChunk` always covered the whole chunk. `rimColumn` and `liftClearColumn` are not idempotent. | `DeferredBlastRecord` now persists `live_done` (live progress per pass) and `missed_chunks`/`missed_from` (the radius the pass had reached when the chunk was first missed). The per-chunk passes skip `r <= doneBefore(chunk, pass)`. Once applied, the chunk's mark is cleared (`clearMissed`). The new fields are `optionalFieldOf`, so worlds saved earlier still load. | `DeferredBlastData.kt`, `DeferredBlastEngine.kt`, `BlastDestruction.kt` |
| 6 | Leaving the world / `/stop` during a tsunami **saved the raised water wall** into the world forever. | `TsunamiEngine.onServerStopping` only cleared the list. `UNLOAD` comes after the save and already found the list empty. | `onServerStopping(server)` drains every wave in every level (without flooding) before the save. | `TsunamiEngine.kt`, `RealisticTnt.kt` |
| 7 | Tsunami water raised in a chunk that **unloaded mid-wave** was never drained (pillars/arches of still water). | `drainColumn` only reaches loaded chunks, but the column bookkeeping was discarded anyway. | New `TsunamiEngine.onChunkUnload` registered on `ServerChunkEvents.CHUNK_UNLOAD`, which in Fabric fires before `ChunkMap.save`. It drains that chunk's raised columns directly in the `LevelChunk`. | `TsunamiEngine.kt`, `RealisticTnt.kt` |
| 8 | Nearby charges that **merge** into a single blast (spaced TNT, detonator, chained valued TNT) **did not create a tsunami**, or kept the small wave of the first contributor. | `trySpawnFromBlast` was only called when the blast was created. The merge branch did not notify the tsunami. | `TsunamiEngine.onBlastMerged`: creates the wave if it does not exist yet, or rescales height/speed/reach/thickness/start radius from the merged yield, drains what the smaller wave had already raised, restarts the clock and resends it to clients. The wave stores `sourceBlastId` and `blastSeed`, and sending was factored out into `broadcast`. | `TsunamiEngine.kt`, `BlastEngine.kt` |
| 9 | Players who received **only the update packet** of a blast (they were outside the range of the initial packet and entered the larger range after a merge) saw the ring, shake and sounds **up to 2 s late** compared with the server's shock front. | `BlastSpawnPayload` did not carry the blast's age, and the client started at age 0. | `BlastSpawnPayload.ageTicks` (VarInt) carries `blast.ticks` in updates. The client backdates `bornNanos`/`ticks` and subtracts `lateTicks` from the sound and muffle delays. Normally received blasts do not change (age 0). **This changes the packet format: client and server need the same mod version.** | `ModNetworking.kt`, `BlastEffects.kt`, `client/ClientBlastManager.kt` |

### Findings analyzed and rejected (do not "fix")
All of these reproduce the original Rust behavior exactly or are design choices:
- **Debris at the detonation of `big` blasts** is never thrown, because the block list is cleared before the loop. Rust does the same (`lib.rs` ~835–912). Debris from big blasts comes out through `ejecta` during carving, and `DEBRIS_PERCENT` still applies there.
- **The shockwave pushes falling blocks thrown in the same tick.** Rust also runs `shockwave()` after ejecta/carve/rim/slump/lift.
- **"Inverted" tsunami water sampling range for huge yields.** It does not change behavior (same sampled radii, `sectorWaterStartR` is a minimum).
- **A merged blast keeps the sounds of the first bang.** Identical to Rust (each blast's sound is queued once).
- **The shader ring is centered on the drawn origin (the ground), not the center.** A faithful copy of the Rust shader (`shader_pack_files.rs`).

### Still open (low priority)
- A `PrimedTnt` loaded from disk after a server restart goes through `ENTITY_LOAD` again and its stretched fuse restarts. Fixing that needs a persistent attachment ("already followed"), so it was left out.
- Fixes 1, 2, 5, 7 and 8 depend on the real world (fire, chunks unloading, restarts). The `core/` unit tests do not cover them. They need an in-game test (see below).

### Verification done
- `gradlew build --offline` (JDK Temurin 25): **BUILD SUCCESSFUL**, **40/40 tests** passing, including `GoldenTest`.
- Dedicated dev server (`gradlew runServer`, throwaway flat world `world_realism_test`, `REALISTIC_TNT_DEBUG=1`): started with no Mixin errors. `FireBlockMixin` applies at bootstrap and the new `ServerExplosion` mixins apply on the first explosion. Console detonations: vanilla TNT + an adjacent block (yield 2, `big`) and vanilla TNT on top of 8 `tnt_x10` (merged, yield 81). Full crater, rim, fire and shockwave pipeline, with zombies at 28–30 m killed by the shock front, and a clean shutdown (`/stop` with the new tsunami drain path). **Not tested in game:** fire burning valued TNT, a chunk unloading mid-tsunami/mid-crater, a restart in the middle of a megablast, and a client receiving only the update packet.

### Note (Rust parity, left unchanged)
- **Unmerged** TNT (more than 2 blocks from the charge) sitting inside the crater of a `big` blast is erased by the carving **without chain-detonating**. The original Rust mod does the same (carving does not light TNT). Changing this would be a behavior change, not a fix.

## Synced shockwave, real tsunami and clouds (Claude M17b, 2026-11-27)

> **M18 update:** the volumetric sky clouds (Antigravity's M14–M16 Worley deck and the "cloud waves") **were removed at the user's request**. The sky is back to vanilla clouds. Everything this section says about the cloud deck is historical. The blast's mushroom cloud and plume remain.

> **Scope:** this round brought **improvements**, not just fixes, for three reported problems:
> 1. "the visual shockwave is arriving well before the real destruction on the map";
> 2. "the tsunami looks awful [...] first the pretty tsunami comes, then the map's water comes, and it doesn't flood where it passes";
> 3. "the clouds also need a lot of improvement".
>
> Outside those three areas the behavior stays faithful (`GoldenTest` still passes). **The network format changed again:** there are two new packets, `blast_sync` and `tsunami_sync`, so client and server need the same jar.
>
> **Naming and integration:** the Antigravity commits are called M14, M15 and M16 (Worley clouds, debris/dust, cumulus and smooth tsunami). Claude's two rounds are **M17a** (fixes) and **M17b** (this section). This work was done on top of `df5fb37` and then **integrated on top of M16 (`7927848`)**. Integration decisions:
> - **Kept from M16:** the entire Worley/FBM cloud deck and the "cloud waves" (a persistent clearing that follows the wind and recondenses). The wave's water placed as falling water (`LEVEL 8`), which keeps the block wall smooth; when it settles, it becomes a source (`settleColumn`/`settleAllNow`).
> - **Replaced:** M16's `physicalWaveH = waveH * 0.55`. With the shader on, the real water rose to only 55% of the drawn wave, which is exactly the reported defect ("first the pretty tsunami comes, then the map's water"). Now the real water **is** the wave.
> - **Replaced:** M16's `drainColumn` (puddles hugging the ground). The recede/settle path below covers basins, low land and runoff with a continuous sheet.
> - **Replaced:** the translucent tsunami volume (with M16's width and curl tweaks), by the opaque surface described below.

### 1. Measured diagnosis (before touching anything)
I used a dev server with a throwaway flat world and `REALISTIC_TNT_DEBUG=1`. The instrumentation measures the cost of each pass per tick (`perf blast=…` / `perf wave=…`) and takes a flooding census by height band when the tsunami ends and 10 s later.

The scenario is a sea 7 blocks deep, with a beach that rises 1 block every 8 up to +7, a lagoon below sea level, and a `tnt_x1000` (yield 1001) detonated 90 blocks from the beach.

- **Shockwave.** The destruction passes cost **16 to 290 ms per tick** (lift alone, on ticks 7–9, was between 160 and 235 ms). The server dropped to about 6 TPS in the first second. The shader ring ran on the client's wall clock (`System.nanoTime() - bornNanos`), while the destruction only advances one step per completed tick. **The visual always arrived first when the server lagged.** The per-tick area caps (`CARVE_PER_TICK`/`LIFT_PER_TICK`) only start limiting at around 10k TNT. The ring also traveled out to 16× the blast size, while the destruction stops at about 2.5×. It swept over terrain that never changes.
- **Tsunami.** The shader front also used the wall clock, with no correction from the server, and the tsunami cost **43–65 ms per tick**. `drainBehind` erased, in the same tick, all the water behind the crest. **Of the 12,134 land columns 2 or more blocks above the sea that the wave reached, 0 stayed wet.** It only flooded land exactly at sea level.

### 2. Server → client sync (new)
| What | Where |
|---|---|
| `SyncClock`: a client clock slaved to the server's ticks. It can run ahead at most 2.5 ticks between reports, is monotonic, and discounts pauses. `ShockSync.destructionFront` (front held back by the lagging pass) and `ShockSync.visibleFront` (2 ticks of delay for chunk delivery and re-meshing). | `core/SyncClock.kt` (new, tested in `SyncClockTest`) |
| `BlastSyncPayload` (every tick: id, server ticks and the real destruction front, carve/lift/rim) and `TsunamiSyncPayload` (every tick: the crest radius the water actually reached, the 16 live per-sector energies, and `finished`). | `ModNetworking.kt`, `BlastEffects.sendSync`, `BlastEngine.onLevelTick`, `TsunamiEngine.sendSync` |
| The client uses this clock for the ring, the fireball, the mushroom cloud and the camera shake, which now arrives when the visible ring arrives. A blast with no sync for 3 s is removed (other dimension, out of range, or evicted by `MAX_BLASTS`). The reported front never moves backward, because a merge reopens passes. | `client/ClientBlastManager.kt`, `core/ClientEffectMath.kt` (`ShownBlast.front`, `shakeStrength(…, front)`) |
| Shader: `Blast*Meta.w` went from 1 to `1 + visible front`. `tnt_shock`, the condensation ring and the cloud reaction use `b.front`. The ring is at full strength up to the shock reach (3.75× the size) and fades out by 6× (it used to go to 16×). | `shockwave.fsh` |

### 3. Tsunami: the real water **is** the wave
**Server (`TsunamiEngine.kt`, middle rewritten):**
- **The crest only advances once the ring has been written.** The budget is `WAVE_WRITES_PER_TICK = 9000` blocks per tick. If it runs out, the crest **waits** and the next tick continues the same ring (`resumeIndex`/`holding`). The radius sent to the client is exactly that one.
- **Nothing vanishes behind the crest.** On the back slope, a land column keeps a sheet of water (half the maximum depth, at least 1 block). When the wave leaves it, it goes to `receding`: it holds the water for 2–8 s (`recedeHoldTicks`) and lowers it 1 block every 6–30 ticks (`recedeIntervalTicks`), with the budget `RECEDE_WRITES_PER_TICK = 3000`. Sea columns return to sea level within a few ticks.
- **Where the water stays** (`TsunamiMath.Settle`):
  - `BASIN`: land below the sea fills up to sea level and stays flooded.
  - `FLOODED`: land up to +2 above the sea, with 2 or more blocks of water, keeps 1 layer of still water.
  - `RUNOFF`: higher ground becomes flowing water that runs downhill and dries up on its own.
  - `DRY`: the wave barely wet it.

  The wave's water is placed "silently" (no fluid tick), so when it settles it gets a `scheduleTick` to become vanilla water again.
- **Speed** `waveSpeed = 9 + 2.4·∛Y` (12–30 b/s; it used to be 12 + 3.2·∛Y, 14–42). Losses over land and at cliffs now depend on the **distance** traveled (`landDecayPerTick`, `barrierDecayPerTick`), not on the number of ticks.
- **Crest wobble matches the shader's** (`TsunamiMath.crestWobble`), with the same 0.32/0.68 profile.
- **Bugs fixed:**
  - The dry hole on the washed beach: `newBaseY` is now the real solid block, and land fills from the ground up.
  - Water on top of tree canopies: terrain now comes from `MOTION_BLOCKING_NO_LEAVES`, and grass and flowers are replaced (`floodable`).
  - A merge now returns the seeded energies (`seededEnergies`) instead of the already spent ones.
- **Unloading a chunk, unloading a level or stopping the server** takes each column straight to the level it would settle at. A lagoon that formed stays a lagoon.

**Client/shader:**
- The wall was **rewritten as an opaque water surface** (a height field over the sea, marched and bisected, with the same profile and wobble as the server). Before, it was a translucent volume that looked like a "glass bowl" and let you see its back side. The surface has:
  - a real normal;
  - Fresnel sky reflection and sun glint;
  - turquoise where the crest is thin and backlit;
  - foam on the crest and the steep face, and lace behind it.
- The profile is dilated by about 0.8 block and raised 0.15, to wrap around the steps of the real blocks.
- The crest radius comes from `tsunami_sync`, smoothed (about 0.12 s) and **never ahead** of the server. The energies are the live ones, so the wall dies where the real water died. After `finished`, it fades out in 1.2 s.

### 4. Clouds (on top of M16's Worley deck)
| Change | Detail |
|---|---|
| Cloud waves on the server clock | While the blast is alive, M16's "cloud wave" ages on the blast's synced clock (`ClientBlastManager.activeCloudWaves` re-anchors `bornNanos`). The push and the rim in the deck move together with the shock ring; afterwards they continue on the normal clock, with no jump. |
| Depth order | `tnt_volumetric_clouds` gained a `[tMin, tMax]` window. The deck is cut at the mushroom cloud and at the tsunami surface: distant deck → blasts → deck between the wave and the mushroom → tsunami → nearest deck. |
| Mushroom cloud | Three light samples at increasing distances, double Henyey-Greenstein phase (silver lining against the sun), a "powder" term, a brighter (condensed) top on an old mushroom, sunset color and aerial perspective. |
| Grain | The jitter (IGN) changes every frame (`CloudDrift.w`, a new vec4 at the end of the UBO, which now has **43 vec4**: the original 34, plus M16's 8 cloud waves, plus `CloudDrift`). So banding becomes fine grain instead of a fixed pattern. |
| Not ported | Claude's periodic noise (which removed the sky's "jump" every 4096 blocks) and the per-blast deck reaction were written for the old deck. M16's Worley deck replaced both. The jump every 4096 blocks may still exist in the Worley deck (the camera wraps at 4096 in `ShockwaveRenderer.wrapCoord`). |

### 5. Verification
- `gradlew build` on the integrated M16: **51/51 tests** (M16's, including `GoldenTest`, plus `SyncClockTest` and the new `TsunamiMathTest` cases). The UBO was checked: **43 vec4** in the GLSL block and 43 writes in `ShockwaveRenderer`.
- The shader **compiles** on the dev client: "Realistic TNT shockwave post-processing shader compiled successfully" in the log, on an RTX 2060 SUPER with OpenGL 3.3.
- **Automatic visual test:** with the file `run/realistic_tnt_autoshot` present (or `REALISTIC_TNT_AUTOSHOT=1`), the client saves `m17_blast*_t*.png` and `m17_wave*_t*.png` screenshots at fixed times after each blast and each tsunami (`client/AutoShot.kt`). It is off in normal play. To run it:
  1. `gradlew runServer` with the console script.
  2. `gradlew runClient --args="--quickPlayMultiplayer localhost:25599 --username M15Tester"`.
- **Tsunami census, before and after** (same scenario):

  Census measured on the code **integrated on top of M16**. Before the integration the numbers were practically the same. With M16's "falling" water (`LEVEL 8`) also on land, the 2–4 block band dropped to 639 wet columns, because that water drained away when a neighbor updated. That is why the wave uses source water on land.

  | Land the wave reached | Before (old engine): wet at the end | Now: reached | Now: flooded at the end |
  |---|---|---|---|
  | 0–1 block above the sea | 51,145 / 74,035 (columns at sea level) | 49,957 | 53,280 (lagoons/basins + still layer) |
  | 2–4 blocks above the sea | **0** / 6,681 | 4,303 | 2,097 (1,853 blocks of permanent still water) |
  | 5+ blocks above the sea | **0** / 5,453 | 1,082 | 0 (runs back off, by design) |

  Server cost of the tsunami: before, **43–65 ms per tick** for the whole wave. Now, over 370 ticks of wave plus recession: median 5.6 ms, p95 40 ms and maximum 75 ms.
- **Screenshots from the automatic test** (dev client, 1000 TNT in the sea, camera on the beach): `docs/m17/antes_tsunami_vidro.jpg` (before: the "glass bowl"), `docs/m17/tsunami_parede.jpg` and `docs/m17/tsunami_chegando.jpg` (now: an opaque foamy wall reaching the beach), `docs/m17/tsunami_alagamento.jpg` (the flooding left behind), `docs/m17/explosao_terra.jpg` (100 TNT on land: ring, dust and thrown blocks together).
- Adversarial review (3 reviewers: sync, tsunami and shader). Findings fixed:
  - The back edge drained land immediately, skipping the hold-and-recede cycle.
  - The cloud deck vanished with no active blast.
  - A blast frozen on the client when changing dimension.
  - A merge reusing the smaller wave's spent energy.
  - The near deck drawn over the tsunami.
  - The ring moving backward after a merge.
  - `getBlockState` possibly loading a chunk.
  - Unloading draining below the flood level.
  - Chunk unloading sweeping everything. It now uses a rejection box.

### 6. Known limitations / next steps
- Blasts in slots 1 and 2 are not included in the cloud deck cut: only the largest, in slot 0, sorts correctly against the deck.
- ~~The mushroom cloud still lives only `lifeSecs`.~~ Done in M32 (lingering clouds).
- ~~The mushroom shape is still M13's union of blobs.~~ M32 adds the full poloidal roll, the stem skirt and the late pancake.
- The cost of the destruction passes (lift: up to 235 ms per tick with 1000 TNT) was not optimized. The sync makes the visual wait, but the server is still slow on those ticks. A safe next step is a `coverOf` cache per `BlockState`.
- The performance logs (`perf …`) and the tsunami census only run with `REALISTIC_TNT_DEBUG`.

## Smooth big blasts and no volumetric clouds (Claude M18, 2026-11-27)

> **Context:** a 100k blast could not finish its animation: it jumped straight to the result, and the mushroom cloud and shockwave disappeared. This round optimizes big blasts and **removes the volumetric clouds** from the sky.

### Measurement (dev server, flat world, `tnt_x100000`)
| | Before | After |
|---|---|---|
| Blast cost per tick | 70–370 ms, with spikes of 809 ms and **3.4–5.1 s** in a single tick | median **15.6 ms**, p95 35 ms, max 164 ms (one spike during lift) |
| Server pace | about 1/4 of real time, "Can't keep up" | **20 ticks/s from start to finish** (400 blast ticks) |
| Client | mushroom cloud and wave vanished and jumped to the result | mushroom cloud and ring play to the end (a capture 40 s later shows the mushroom rising) |

Per-pass measurement before the fix: carving at 100–370 ms per tick, lift at 115–475 ms per tick, and the fire pass took **3,428 ms** in one tick.

### What was done
| Problem | Fix | Files |
|---|---|---|
| The client dropped the blast after 3 s without sync. A tick stalled for 3–5 s made the mushroom cloud and the ring vanish (an M17b bug). | A blast is only considered lost when the server keeps sending sync for other things but not for it (`lastAnySyncNanos`), or after 60 s with nothing. With the server stalled, the client waits on the synced clock. The same applies to the tsunami. | `client/ClientBlastManager.kt` |
| The fire pass used `setBlockStandard`. The neighbor update at the edge of the loaded area made the server **load or generate chunks synchronously** inside the tick (3.4 s). | `WorldOps.setBlockLoadSafe`: only notifies neighbors when the neighboring chunks are loaded. `onPlace` still runs, so fire and water still schedule their ticks. Also used for fire, slump and the tsunami runoff. | `WorldOps.kt`, `BlastDestruction.kt`, `TsunamiEngine.kt` |
| The per-tick caps (`CARVE_PER_TICK`/`LIFT_PER_TICK`) are **area** caps, not time caps. With 100k, every tick cost hundreds of ms. | **Adaptive time budget:** each big blast has a `workScale` (0.02–1) that multiplies the caps. It drops immediately when a tick overruns and rises at most 25% per tick when there is time to spare (`BLAST_TICK_BUDGET_MS = 25`, split among the active blasts). The blast lives past `lifeTicks` until its passes finish (at most 3 lifetimes). M17b's synced ring waits for the real destruction. | `BlastEngine.kt`, `core/BlastMath.kt` (`BlastState.workScale`/`passesDone`), `core/BlastConstants.kt` |
| Live carving called `level.setBlock` on every block (about 160 thousand per tick). | Columns grouped by chunk, direct writes to the section (as the deferred `carveChunk` already did), per-block client notification through `chunkSource.blockChanged`, and heightmap and light recomputed once per chunk (`refreshChunk`). | `BlastDestruction.kt` |
| `coverOf` built strings on every call and `blockName` called `toString()` on every read (lift reads 40 blocks per column). | A cache by name (`coverOf`) and by `Block` (`blockName`), and one chunk lookup per column in lift. The result is identical (`GoldenTest` still passes). | `core/BlastMath.kt`, `WorldOps.kt`, `BlastDestruction.kt` |

**Side effect:** in a huge blast, the crater now takes several seconds to complete (about 10 s at 100k). Before, the whole blast stalled the server. The visual ring keeps pace with the real destruction.

### Volumetric clouds removed
- Removed: the Worley/FBM sky deck, the "cloud waves", `CloudRendererMixin` (vanilla clouds are back), the cloud helpers in `ClientEffectMath` and their tests, and the `VOLUMETRIC_CLOUDS`/`CLOUD_PUSH_MIN_YIELD` keys. Old config files with these keys are accepted and ignored.
- The UBO is back to **35 vec4**. `CloudParams` is reserved (zeroed) and `CloudDrift.w` still carries the frame index for the jitter.
- With no blast or tsunami active, the post-processing pass **does not run** (before, it ran every frame because of the clouds).
- The blast's mushroom cloud, condensation ring, dust and vapor remain.

### Verification
- `gradlew build`: **49/49 tests**, including `GoldenTest`. The 2 removed tests were for the clouds.
- The shader compiles on the dev client.
- Automatic visual test of the 100k blast: client 380 blocks away, captures up to 40 s later.

## Iris shaderpack fix (Claude M30, 2026-11-28, release 0.1.1)

> **Context:** with an Iris shaderpack active, the mushroom cloud moved around as you walked.

- **Cause:** with a shaderpack active, Iris (`MixinModelViewBobbing`, checked in Iris `1.11.7+mc26.3`) takes view bobbing (and the nausea wobble) out of the projection matrix and applies it to `CameraRenderState.viewRotationMatrix` (`mulLocal(bobStack)`) right before `LevelRenderer.render`. That matrix then gains a translation. `tnt_eye()` in `shockwave.fsh` transformed the eye with `w = 0`, dropping that translation while every depth-reconstructed point kept it. The ray anchor sits about 0.1 block in front of the eye, so the view rays were off by tens of degrees, and the mushroom cloud, fireball and rings swung around with every step.
- **Fix:** the eye now goes through the inverse view matrix as a point (`w = 1`). In vanilla that matrix is a pure rotation, so nothing changes there. A JOML check of the shader's math (vanilla: bob in the projection; Iris: bob in the view matrix) gave a ray error of **42° before and 0° after** under Iris, and 0° in vanilla in both cases.
- The `CameraRenderState` the mod reads is the same object Iris mutates (`gameRenderState.levelRenderState.cameraRenderState`), so the view matrix the shader receives already includes the bob. Iris keeps Reverse-Z on during the main pass (it only undoes it for shadows), so the depth handling is unchanged.
- Tested setup: Iris `1.11.7` + Sodium `0.9.2` (Sodium `0.9.3` refuses to load with Iris `≤ 1.12.0`) and the Bliss shaderpack. The math was verified; an in-game check with Bliss is still pending.
- Files: `src/client/resources/assets/realistic_tnt/shaders/post/shockwave.fsh` (`tnt_eye`).

## Windows shatter out to the end of the shockwave (Claude M31, 2026-11-28, release 0.1.2)

> **Context:** in city maps (e.g. "Los Perritos"), TNT did not break windows beyond the inner damage zone, so buildings kept their glass even when the shockwave clearly swept past them.

- **Cause:** glass is in the `FRAGILE` break tier, which is only applied by the lift pass. Lift reaches only as far as the shock push stays above `LIFT_PUSH = 0.5` (for 100 TNT: about 52 blocks out of an 84-block shock range), and it only clears exposed surface cover, so windows in building walls were never touched.
- **Fix:** a new window pass, `BlastDestruction.shatterWindows`, runs every tick right after the entity shockwave and is tied to the same synced shock front (`BlastState.glassReached` trails `shockReached`). Every glass block, tinted/stained glass and glass pane (any namespace whose registry path ends in `glass` or `glass_pane`) in the newly swept shell breaks, out to the full shock range (`shockRange = 3.75 × size`).
  - Realistic falloff (`BlastMath.glassShatterChance`): every window within 60% of the range breaks. From there, the chance falls linearly to 45% at the edge. The roll is fixed per block and blast (`glassShatters`).
  - Cost: only loaded chunks; chunk sections whose palette holds no glass (`PalettedContainer.maybeHas`) are skipped; at most 6,000 windows per blast per tick (`GLASS_PER_TICK`), with the rest finished on the next ticks. Break particles and sounds are capped at 40 per tick (`GLASS_FX_PER_TICK`). Blocks are set with `setBlockLoadSafe`, so panes reconnect without loading neighbor chunks. A blast stays alive until its window pass has caught up.
  - Chunks that are unloaded when the shock passes keep their windows (the deferred engine does not replay this pass).
- **Verification:** `gradlew build`: **64/64 tests** (2 new in `BlastMathTest`), `GoldenTest` unchanged. Dev server, flat world, `tnt_x100` (shock range ≈ 84), walls of 126 glass blocks each:

  | Wall | Distance | Glass left | Broken by |
  |---|---|---|---|
  | Glass pane | 15 | 0 | crater |
  | Glass pane | 40 | 0 | lift |
  | Red stained glass / tinted glass | 50 | 0 / 0 | window pass |
  | Glass pane | 60 | 28 (78% broke) | window pass |
  | Glass pane | 75 | 51 (60% broke) | window pass |
  | Glass pane | 95 | 126 (outside the range) | — |

  The window pass added well under 1 ms per tick in this test.
- Files: `BlastDestruction.kt` (`shatterWindows`), `BlastEngine.kt`, `core/BlastMath.kt` (`glassShatterChance`, `glassShatters`, `isWindowGlass`, `BlastState.glassReached`), `core/BlastConstants.kt`, `BlastMathTest.kt`.

## Mushroom clouds that last minutes, and nuclear winter (Claude M32, 2026-12-07)

### Lingering mushroom cloud
- When the server is done with a blast that made a mushroom, the client hands the cloud off to a `LingeringCloud` that keeps drawing on the client's own clock for `CLOUD_LINGER_SECS` (240 s for a full mushroom, x0.6 to x1.6 by size; about 3 min for 5k TNT and 5 to 7 min for megaton bombs). Blasts dropped early (other dimension, evicted, out of reach) do not linger.
- Lingering clouds share the 3 shader slots with live blasts but always lose to them (score x0.3).
- Shape over time (`tnt_cloud`, driven by `late`, 0 during the blast to 1 at the end): the cap keeps climbing a little (+30 %), spreads to about 2x its width and flattens into a pancake, the vortex ring keeps rolling but slows down, the stem tears into patches and dissolves, the cloud turns a dirty brown-grey and fades out over the last 30 %.
- Poloidal roll: the whole torus tube now turns with the roll (weight 1 instead of 0.5), so the billows climb the middle and pour down the outside. A condensation skirt clings to the stem between t = 1 and 9.
- Wind: `NuclearWinterMath.windAt` depends only on game time and weather (rain x1.6, thunder x2.5), so every client agrees without a packet. The client integrates the drift of each cap every tick (`driftWithWind`) and passes it in the new `Blast0Drift..Blast2Drift` uniforms; the stem shears from the ground to the cap, and once the stem is gone the bounding sphere follows only the cap.

### Nuclear winter
- Server: `NuclearWinterData` (saved with the overworld) holds the winter intensity and the soot still rising. The soot comes from fire, not yield: every block fire consumes inside a recent blast's fire zone (`firesTo`, for one in-game day) counts, and `n` burnt blocks add `1 - exp(-n / WINTER_SOOT_BLOCKS)` (combined so it saturates). Blasts from `THERMAL_PULSE_YIELD` (1 kt) set fires with their thermal pulse. The soot reaches the sky over about 2.5 min and washes out with a half-life of `WINTER_HALF_LIFE_DAYS`.
- Effects around each player every 10 ticks: snow layers pile up (up to 5 at the darkest), still water freezes, and from 40 % on players under the open sky gain frozen ticks like in powder snow (`WINTER_FREEZE`; creative and leather armour are immune).
- Client: `nuclear_winter` packet every 5 s and on join; `NuclearWinterClient` eases the shown value and drops ash around the camera. The shockwave post pass now also runs during a winter (`WinterParams` uniform): brown-grey soot sky with a dim sun glow, desaturated and darker land, thick haze, and less sun on any mushroom cloud.
- `/tnt winter` shows the intensity, `/tnt winter <0..1>` sets it and `/tnt winter clear` ends it.
- **The network format changed** (new `nuclear_winter` packet): client and server need the same jar.
