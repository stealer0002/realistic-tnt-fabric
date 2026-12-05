# Multi-Bomb Architecture Notes (0.1.4)

End-to-end audit of the existing single-bomb Ivy Mike (`moab`) pipeline before adding `rds37` (RDS-37), `sc500` (Stuka SC 500), and `trocano` (Trocano). All paths are relative to the repository root.

---

## 1. Catalog, State & Pure Math (`src/main/kotlin/dev/realistictnt/core/`)

### `src/main/kotlin/dev/realistictnt/core/OrdnanceSpec.kt`
- **Already generic:**
  - `OrdnanceEntry` (`L6-L16`), `IngredientSpec` (`L21-L24`), `AssemblyRecipe` (`L29-L35`), and `OrdnanceRegistry` (`L49-L99`) already model an extensible list `ALL`, `ASSEMBLY_RECIPES`, and lookup helpers (`byId`, `isKnown`, `resolveOrDefault`, `recipeById`).
  - `OrdnanceSpec.effectiveYield(baseYield, powerMult)` (`L147-L151`) and `OrdnanceSpec.detonationPlan(baseYield, powerMult)` (`L184-L188`) take `baseYield` and `powerMult` as parameters.
  - `OrdnanceSpec.moabMultiblockOffsets` (`L153-L161`) works for any 3-block horizontal cradle bomb.
- **Hardcoded to `moab` / single profile:**
  - `OrdnanceEntry` (`L6-L16`) lacks per-ordnance delivery type, detonation mode (`CONTACT` vs `AIRBURST`), burst height, crater toggle (`opensCrater`), blast profile (`STANDARD` vs `THERMOBARIC`), parachute support, power multiplier bounds, aircraft/sound specs, card/flag textures, and card spec lines.
  - `OrdnanceRegistry.ALL` (`L61-L63`) contains only `MOAB`, and `ASSEMBLY_RECIPES` (`L65-L90`) contains only `moab` and `tactical_remote`.
  - `OrdnanceSpec.MIN_POWER_MULT` / `MAX_POWER_MULT` (`L105-L106`) are global (`0.5f..4.0f`) rather than per-ordnance.
  - `detonationPlan` (`L184-L188`) and `DetonationPlan` (`L198-L202`) hardcode `airburst = true` and carry no `noCrater`, `profile`, or `burstHeight`.

### `src/main/kotlin/dev/realistictnt/core/CountryAnthems.kt`
- **Already generic:** `BY_COUNTRY: Map<String, String>` (`L10-L12`) and `soundIdFor(countryCode)` (`L15`). `ModSoundEvents` iterates `BY_COUNTRY.values` automatically.
- **Hardcoded to `moab`:** Only `"US" to "realistic_tnt:anthem.us"` (`L11`) is registered; `"SU"`, `"DE"`, and `"BR"` must be added.

### `src/main/kotlin/dev/realistictnt/core/MoabDelivery.kt`
- **Already generic for ramp-extracted cargo drops:** `EXTRACTION_TICKS` (`L18`), `EXTRACTION_DRAG` (`L21`), `EXTRACTION_SINK` (`L24`), `CRADLE_DESCENT` (`L27`), `PITCH_TICKS` (`L33`), `TERMINAL_FREEFALL` (`L39`), `TERMINAL_DROGUE` (`L42`), `extractionDrift` (`L58-L66`), `ticksToGround` (`L88-L98`), and `guidanceAccel` (`L105-L119`) are pure math usable by both `MoabEntity` and `TrocanoEntity`.
- **Missing:** Dive-bomb ballistic release planning and Jericho siren pitch/volume curves (needed in a dedicated `DiveBombDelivery.kt`).

---

## 2. Registration, Blocks, Entities & Items (`src/main/kotlin/dev/realistictnt/`)

### `src/main/kotlin/dev/realistictnt/ModContent.kt`
- **Already generic:** `registerBlock` (`L191-L199`), `registerItem` (`L201-L204`), and `CARGO_PLANE_TICKET` (`L106-L113`) can be reused by new blocks/entities/aircraft.
- **Hardcoded to `moab`:** Only `MOAB` (`L53-L61`), `MOAB_ENTITY` (`L78-L86`), `MOAB_CRADLE_ENTITY` (`L94-L103`), `CARGO_PLANE_ENTITY` (`L120-L129`) are registered, and `CREATIVE_TAB` (`L149-L158`) only lists `MOAB`.

### `src/main/kotlin/dev/realistictnt/MoabBlock.kt`
- **Already generic pattern:** 3-block horizontal `FACING` + `PART` (`MoabPart`: `NOSE`, `CORE`, `TAIL`, `PARACHUTE`, `*_AIR`, `L36-L46`), placement validation (`L78-L95`), `setPlacedBy` (`L97-L116`), redstone (`L118-L155`), flint/fire-charge ignition (`L157-L185`), `playerWillDestroy` (`L187-L208`), explosion chaining (`L214-L242`), and `SHAPES` (`L321-L363`).
- **Hardcoded to `moab`:** `playerWillDestroy` drops `ItemStack(ModContent.MOAB)` (`L204`), `ignite` checks `state.\`is\`(ModContent.MOAB)` (`L272`, `L281`), spawns `MoabEntity` (`L287-L300`), and always plays `ModSoundEvents.MOAB_SIREN` (`L314`). Needs shared helper extraction so `Rds37Block` and `TrocanoBlock` reuse the 3-block logic while `Sc500Block` handles 1-block directional placement.

### `src/main/kotlin/dev/realistictnt/MoabEntity.kt`
- **Already generic:** `ordnanceId` field (`L43-L46`) and `effectiveYield()` (`L139-L142`) look up `OrdnanceRegistry.resolveOrDefault(ordnanceId)`.
- **Hardcoded to `moab`:**
  - Constructor is bound to `ModContent.MOAB_ENTITY` (`L59`).
  - `tickAerial` (`L201-L258`) always runs `EXTRACTION -> separate(MoabCradleEntity) -> FREEFALL`, always targets `OrdnanceSpec.MOAB_BURST_HEIGHT` (`L222`, `L253`, `L299`), and always plays `ModSoundEvents.MOAB_SIREN` (`L303`).
  - `detonate` (`L311-L318`) calls `OrdnanceSpec.detonationPlan(baseYield, powerMult())` and only passes `BlastEngine.withAirburst(explode)` (no `noCrater` or `BlastProfile`).
  - `BlastEngine.onExplosionStart` (`BlastEngine.kt:L64-L66`) checks `source is MoabEntity` directly instead of an interface like `OrdnanceYieldSource`.

### `src/main/kotlin/dev/realistictnt/MoabCradleEntity.kt`
- **Already generic:** Pure pallet + extraction chute physics (`L65-L84`) with `launch(yaw, vx, vz)` (`L43-L49`) and `shouldBeSaved() = false` (`L63`). Usable by both `MoabEntity` and `TrocanoEntity` as-is.

### `src/main/kotlin/dev/realistictnt/CargoPlaneEntity.kt`
- **Already generic:** Chunk-ticketed flight (`updateTicket`, `L190-L199`; `remove`, `L201-L209`), phase state machine (`APPROACH`, `RAMP_OPENING`, `RELEASE`, `DEPARTING`, `L34`, `L143-L149`), and `ordnanceId` passed to `launch(...)` (`L61-L88`).
- **Hardcoded to `moab`:**
  - `ordnanceId` is not synced via `SynchedEntityData` (`L90-L94`, `L251-L256`), so clients cannot tell `moab` (MC-130) from `trocano` (FAB C-130).
  - `release(level)` (`L172-L188`) always instantiates `MoabEntity` (`L176`) rather than dispatching `TrocanoEntity` when `ordnanceId == "trocano"`.

### `src/main/kotlin/dev/realistictnt/TacticalRemoteItem.kt`
- **Already generic:** `readState`/`writeState` (`L92-L127`) serialize `selectedId` (`KEY_SELECTED_ID`) and call `.sanitized()`.
- **Hardcoded to `moab`:**
  - `appendHoverText` (`L50-L54`) hardcodes `"${OrdnanceSpec.MOAB_BURST_HEIGHT} m above ground (Ivy Mike fuze)"`.
  - `fireStrike` (`L129-L227`) always spawns `CargoPlaneEntity` (`L184-L197`) using `CargoPlaneEntity.startX`/`startZ` (`L179-L180`), always plays `ModSoundEvents.MOAB_SIREN` (`L202-L204`), and hardcodes `"Ground blast"` (`L220`). Must dispatch on `entry.deliveryType` (`CARGO_DROP`, `BOMBER_DROP`, `DIVE`), check `entry.sounds.warningSirenSoundId`, and clamp altitude above `effectiveBurstHeight` for `BOMBER_DROP`.

### `src/main/kotlin/dev/realistictnt/DetonatorItem.kt`
- **Already generic:** `DetonatorLinks` and `DetonatorGpsMath` store arbitrary block coordinates + worth per dimension (`L290-L338`).
- **Hardcoded to `moab`:**
  - `useOn` client pre-check (`L82-L84`) and server link toggle (`L95-L118`) only recognize `ModContent.MOAB` and hardcode `"Ivy Mike"` in overlay messages (`L102`, `L108`).
  - `use` (`L187-L199`) only checks `state.\`is\`(ModContent.MOAB)` and calls `MoabBlock.ignite(...)`.
  - `inventoryTick` (`L265-L272`) calls `DetonatorGpsMath.refreshedMoabWorth(name)`, which only recognizes `"realistic_tnt:moab"` (`DetonatorGpsMath.kt:L15`, `L21-L24`).

### `src/main/kotlin/dev/realistictnt/ModNetworking.kt`
- **Already generic:**
  - `SaveTacticalRemotePayload` (`L388-L431`) and `FireTacticalStrikePayload` (`L433-L445`) already transmit `selectedId` and call `.sanitized()`.
  - `AssembleOrdnancePayload` (`L447-L465`) and `handleAssembleOrdnance` (`L525-L595`) resolve any recipe from `OrdnanceRegistry.recipeById(payload.recipeId)` and `BuiltInRegistries.ITEM`.
- **Hardcoded / missing for multi-bomb:**
  - `BlastSpawnPayload` (`L32-L96`) has no `thermobaric: Boolean` flag for client fireball scaling in `ClientBlastManager` / `shockwave.fsh`.

---

## 3. Client Rendering, Audio & UI (`src/client/kotlin/dev/realistictnt/client/`)

### `src/client/kotlin/dev/realistictnt/client/MoabRenderer.kt`
- **Already generic:** 3-part block-model assembly (`NOSE`, `CORE`, `TAIL` and `*_AIR`, `L67-L78`, `L151-L182`), extraction cradle + canopy (`L136-L147`), and freefall pitch + drogue (`L97-L114`).
- **Hardcoded to `moab`:** Bound to `MoabEntity` (`L43`) and `ModContent.MOAB.defaultBlockState()` (`L67`). New renderers for `Rds37Entity`, `TrocanoEntity`, and `Sc500Entity` can follow the same pattern using their respective block states.

### `src/client/kotlin/dev/realistictnt/client/MoabCradleRenderer.kt`
- **Already generic:** Renders pallet + extraction chute for `MoabCradleEntity` (`L27-L82`) using `ModContent.MOAB` parachute model (`L42-L45`). Shared by `MoabEntity` and `TrocanoEntity` drops.

### `src/client/kotlin/dev/realistictnt/client/CargoPlaneRenderer.kt`
- **Already generic:** Renders `CargoPlaneModel` and motion-blur prop discs (`L25-L103`).
- **Hardcoded to `moab`:** `submit` (`L64`) and `submitPropDiscs` (`L83`) hardcode `CargoPlaneModel.TEXTURE` instead of selecting texture by `entity.ordnanceId` (`"trocano"` -> `textures/entity/cargo_plane_fab.png`).

### `src/client/kotlin/dev/realistictnt/client/holo/TacticalRemotePanel.kt`
- **Hardcoded to `moab`:**
  - Constructor title is hardcoded `"IVY MIKE — TACTICAL REMOTE"` (`L50`).
  - `MOAB_TEXTURE` (`L64-L65`), `flag()` procedural US flag (`L160`, `L186-L203`), `"USA"` (`L161`), `"Ivy Mike"` (`L163`), `"Atomic device"` (`L164`), and `specs` list (`L167-L176`) are all hardcoded to Ivy Mike.
  - Power row (`L103-L109`) hardcodes `0.5f..4.0f` instead of `entry.minPowerMult..entry.maxPowerMult`.
  - No `<` / `>` bomb selector controls (`prev_bomb` / `next_bomb`), no `contextNote` wrapping, and `armAndClose()` (`L274-L276`) hardcodes `"Ivy Mike armed — aim and right-click to drop"`.
  - **Already generic:** `anthemCountry()` (`L94`) already resolves `OrdnanceRegistry.resolveOrDefault(state.selectedId).country`, and `onTick()` (`L87-L91`) switches anthems dynamically via `AnthemPlayer.ensure`.

---

## 4. Resources & QA Harness

### `src/main/resources/assets/realistic_tnt/lang/en_us.json`
- Only contains keys for valued TNTs, `detonator`, `tactical_remote`, `bomb_assembly_table`, `moab` (block + entity, `L11`, `L14`), `mc130` (`L18`), `moab.siren` (`L17`), `aircraft.drone` (`L19`), and `anthem.us` (`L20`). Missing entries for `rds37`, `sc500`, `trocano`, `tu16`, `ju87`, `stuka.jericho`, and `anthem.{su,de,br}`.

### `src/main/resources/assets/realistic_tnt/sounds.json`
- Contains blast sounds (`L2-L127`), `moab.siren` (`L128-L137`, `attenuation_distance: 256`), `aircraft.drone` (`L138-L147`, `attenuation_distance: 300`), and `anthem.us` (`L148-L156`, `stream: true`). Missing `stuka.jericho` and `anthem.{su,de,br}`.

### `run/qa-src/moab/MoabQaHarness.java`
- **Existing tests (all must remain intact):**
  - `stepPanelSetup` (`L501-L526`): constructs `TacticalRemoteState("realistic_tnt:moab", ...)` (falls back to `MOAB` via `resolveOrDefault`) and tests `ELEM_NAMES = {"Parachute toggle", "Power [+]", "Drop altitude [-]"}` (`L547`), `"reset"` (`L736`), and `"close"`.
  - `assembleLabel` (`L575-L580`): picks the first `"assemble:*"` region, assuming `"moab"` is first in `OrdnanceRegistry.ASSEMBLY_RECIPES`.
  - `stepBlastA` / `stepBlastB` (`L185-L186`): compare placed `MoabBlock` redstone blast vs air-dropped `CargoPlaneEntity` strike parity.
  - `soundListener` (`L419-L442`): tracks `moab/siren` / `moab.siren` and `anthem` sound starts.
- **Hardcoded to `moab`:** Only tests Ivy Mike (panel card, assembly, blast A/B, single TNT stone). Needs new stages for cycling all 4 bombs (`next_bomb`), card truncation checks, anthem switching, and isolated sites for `rds37`, `sc500`, and `trocano`.
