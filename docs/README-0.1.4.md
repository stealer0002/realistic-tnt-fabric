# Realistic TNT 0.1.4 — Heavy Ordnance & Tactical Strike

Realistic TNT `0.1.4` (`gradle.properties` `version=0.1.4`) builds on `0.1.3` for **Fabric**, **Minecraft 26.3**, and **Java 25** (`fabric-loader >= 0.20.1`, `fabric-api 0.167.0+26.3`, `fabric-language-kotlin 1.14.2+kotlin.2.4.21`), introducing a modular heavy-ordnance architecture led by the **GBU-43/B MOAB**, the **Bomb Assembly Table**, and the **Tactical Remote**.

---

## Modular Real-Bombs System

Heavy ordnance metadata, recipes, and ballistic rules live in `src/main/kotlin/dev/realistictnt/core/OrdnanceSpec.kt` (`OrdnanceEntry`, `IngredientSpec`, `AssemblyRecipe`, `MoabMultiblockOffsets`, `OrdnanceRegistry`, `OrdnanceSpec`) and `TacticalRemoteState.kt`:

* **Catalog & Extensibility (`OrdnanceRegistry`):** Registers selectable ordnance payloads (`OrdnanceRegistry.ALL`) and Bomb Assembly Table recipes (`OrdnanceRegistry.ASSEMBLY_RECIPES`), starting with `OrdnanceRegistry.MOAB` (`id = "moab"`, `code = "GBU-43/B"`, `displayName = "MOAB"`, `baseYield = 3200.0f`, `defaultBurstHeight = 10`, `minBurstHeight = 0`, `maxBurstHeight = 24`).
* **Scaling & Ballistics (`OrdnanceSpec`):**
  * `effectiveYield(baseYield, powerMult)` clamps finite multipliers to `0.5x–4.0x` (`MIN_POWER_MULT = 0.5f`, `MAX_POWER_MULT = 4.0f`) and caps at `BlastConstants.MAX_YIELD`, giving the MOAB a `1,600–12,800` TNT yield range.
  * `fallSpeedPerTick(parachute, dropSpeedMult)` computes aerial descent using `PARACHUTE_FALL_SPEED = 0.42` or `FREEFALL_SPEED = 1.35` blocks/tick scaled by `dropSpeedMult` (`0.5x–2.0x`).
  * `airburstDetonationY(groundY, burstHeight, airburstEnabled)` triggers detonation at `groundY + burstHeight` (`0–24m`) when airburst is enabled, or on ground impact otherwise.
* **GBU-43/B MOAB (`realistic_tnt:moab`):**
  * **3×1×1 Horizontal Cradle Multiblock (`MoabBlock.kt`):** Places `NOSE`, `CORE`, and `TAIL` parts along the player's horizontal facing direction (`MoabPart` + `FACING`), with custom 3D block models (`moab_nose.json`, `moab_core.json`, `moab_tail.json`, `moab_parachute.json`), custom 2D item icon (`models/item/moab.json`), and unified break/loot/ignition behavior across all three cradle blocks.
  * **Ground Ignition & Detonator Linking (`DetonatorItem.kt`):** Ignitable via redstone signal, Flint and Steel, Fire Charge, or `Remote Detonator` (clicking any part resolves to `CORE` and links with `3,200` TNT worth).
  * **Aerial & Ground Entity (`MoabEntity.kt`, `MoabRenderer.kt`):** Renders horizontally in its cradle with TNT swell/flash when armed on the ground, or vertically nose-down (`-90°` pitch, `y=1.5f`, `0.65x` sway) using cradle-free, Y-centered aerial hull models (`MoabPart.NOSE_AIR` / `CORE_AIR` / `TAIL_AIR` → `moab_nose_air.json`, `moab_core_air.json`, `moab_tail_air.json`) matching the placed block hull without the ground steel cradle, paired with clean parachute-to-tail rigging (`MoabPart.PARACHUTE` at `y=2.85f`), inflated culling bounds (`inflate(2.0, 4.5, 2.0)`), smoke/cloud trails, and an alternating warning siren during aerial drops. Airburst detonations invoke `BlastEngine.withAirburst` and pass `source.effectiveYield()` into `BlastEngine.onExplosionStart`.

---

## Bomb Assembly Table

* **Block & Recipe (`realistic_tnt:bomb_assembly_table`, `BombAssemblyBlock.kt`):** Custom directional assembly station crafted in a standard Crafting Table (`data/realistic_tnt/recipe/bomb_assembly_table.json`: `III / RCR / B B` using `3× minecraft:iron_ingot`, `2× minecraft:redstone`, `1× minecraft:crafting_table`, `2× minecraft:iron_block`).
* **UI & Server Crafting (`BombAssemblyScreen.kt`, `ModNetworking.kt`):** Right-clicking opens the Shooting Star-style floating `BombAssemblyScreen` (`OpenAssemblyScreenPayload`), allowing survival players to inspect blueprints and craft items server-side via `AssembleOrdnancePayload` (atomic ingredient verification and consumption):
  * **`moab` (`realistic_tnt:moab`):** `4× minecraft:iron_block`, `2× realistic_tnt:tnt_x1000`, `4× minecraft:redstone_block`, `1× realistic_tnt:detonator`.
  * **`tactical_remote` (`realistic_tnt:tactical_remote`):** `2× minecraft:iron_block`, `1× minecraft:compass`, `2× minecraft:redstone_block`, `1× realistic_tnt:detonator`.

---

## Tactical Remote

* **Item & Crosshair Strike (`realistic_tnt:tactical_remote`, `TacticalRemoteItem.kt`, `TacticalRemoteState.kt`, `ModNetworking.kt`):**
  * **Configuration Persistence & Inventory Sync:** Stores sanitized `TacticalRemoteState` (`selectedId`, `airburst`, `parachute`, `siren`, `powerMult`, `burstHeight`, `dropSpeed`, `dropAltitude`, `strikeRange`, `cooldownTicks`) in `DataComponents.CUSTOM_DATA` (`realistic_tnt_remote`). `SaveTacticalRemotePayload` resolves the Tactical Remote across both hands and the player's inventory (`resolveRemoteStack`) and broadcasts inventory changes (`inventory.setChanged()` + `inventoryMenu.broadcastChanges()`) for reliable Creative and Survival persistence.
  * **Configurable Fluid-Inclusive Crosshair Strike:** `Right-Click` (or clicking `Launch Strike at Crosshair` in the UI via `FireTacticalStrikePayload`) executes `player.pick(state.strikeRange.toDouble(), 0.0f, true)` (configurable `64–320m`, default `192m`, including fluids), verifies the target chunk is loaded, spawns an aerial `MoabEntity` at `state.dropAltitude` (`32–160m`, default `96m`, clamped to world bounds) with configurable cooldown (`state.cooldownTicks`: `0–200` ticks / `0.0–10.0s`, default `20` ticks = `1.0s`), and displays strike coordinates, burst mode, and power multiplier in the action bar.
* **Floating Control UI, Configuration Panel & Keybind (`TacticalRemoteScreen.kt`, `RealisticTntClient.kt`):**
  * Open with `Shift+Right-Click` while holding the Tactical Remote or press **`[K]`** (`key.realistic_tnt.tactical_menu` under `key.category.realistic_tnt`) whenever a Tactical Remote is held (`Ready`) or carried anywhere in the player's inventory (`Carried`).
  * **Shooting Star-style floating layout:** White rounded shadow cards (`#EA7A30` orange accents, hero card with `Ready` / `Carried` / `Missing` status pill), tree-connected `Airburst`, `Parachute Drop`, and `Warning Siren` pill toggles, and an expandable `GBU-43/B · MOAB` card with thumbnail (`textures/gui/moab_thumb.png`), clickable **`[K]`** keybind badge, `Power` (`0.5x–4.0x`), coupled `Burst Height` (`0–24m`; `0m` switches `Airburst` off as `0m (Impact)` while stepping/dragging `>0` or toggling `Airburst` back on restores active airburst), and `Drop Speed` (`0.5x–2.0x`) sliders plus the `Launch Strike at Crosshair` button.
  * **Full-Row Slider Ergonomics:** Every slider supports full-row click/drag hitboxes, `-`/`+` micro-step buttons, and mouse scroll-wheel stepping.
  * **`Configuration >` / `< Back` Panel:** Clicking the `Configuration >` pill toggles the right-hand `TACTICAL CONFIGURATION` panel containing **`Drop Altitude`** (`32–160m`, step `8m`), **`Strike Range`** (`64–320m`, step `16m`), **`Cooldown`** (`0.0–10.0s`, step `0.5s`), clickable in-screen **`Menu Keybind`** rebinding (also triggered by clicking the `[K]` badge), **`Standard`** / **`Impact`** / **`Overkill`** Quick Presets, and **`Reset Defaults`**.

---

## Verification Results

### Unit Tests & Build

* **JUnit 5 (`.\gradlew.bat test build --offline --max-workers=2`, JDK 25):** **`19` suites / `116` tests** passed across `build/test-results/test/*.xml` (`0` failures, `0` errors, `0` skipped), including `OrdnanceSpecTest` covering `OrdnanceRegistry`, assembly recipes, `effectiveYield`, `TacticalRemoteState.sanitized()` (including `dropAltitude`, `strikeRange`, and `cooldownTicks` defaults and bounds clamping), `moabMultiblockOffsets`, `airburstDetonationY`, and `fallSpeedPerTick`.

### Live Minecraft 26.3 QA (Vanilla & Iris + Bliss)

Both live verification runs executed cleanly in Minecraft `26.3` with zero asset errors, zero shader errors, and zero exceptions, covering interactive click/drag persistence (`guiPersistence=true`), Creative & Survival inventory sync, and aerial 3D render parity:

| Mode | Log | Result | Blasts Delta | Pad Blocks Broken | Asset / Shader Errors / Exceptions | Verified Scenarios & Captures |
|---|---|---|---:|---:|---|---|
| **Vanilla (no Iris)** | `run/moab-qa-vanilla.log` | `PASS` | `1` | `7,202` | `0` / `0` / `0` (`shaderActive=true`) | Interactive click/drag GUI + `Configuration >` panel persistence (`guiPersistence=true`, `creative=true`, `survivalCraft=true`: `power=2.5`, `burst=16`, `speed=1.2`, `alt=64`, `range=256`, `cd=30`, `siren=false`), Survival craft at Bomb Assembly Table, `Detonator` MOAB link, cradle-free aerial 3D drop & ground cradle parity, and airburst detonation (`moab-qa-0-assembly.png`, `moab-qa-1-ground-3d.png`, `moab-qa-2-tactical-menu.png`, `moab-qa-2b-config-panel.png`, `moab-qa-3-falling-3d.png`, `moab-qa-4-airburst.png`). |
| **Iris 1.11.7 + Sodium 0.9.2 + Bliss v2.1.2** | `run/moab-qa-iris.log` | `PASS` | `1` | `7,202` | `0` / `0` / `0` (`shaderActive=true`) | Interactive GUI persistence (`guiPersistence=true`, `creative=true`), `Detonator` MOAB link, 3D ground cradle, cradle-free aerial parachute drop, and airburst cratering/plume under `Bliss_v2.1.2_(Chocapic13_Shaders_edit).zip` (`moab-qa-iris-ground.png`, `moab-qa-iris-falling.png`, `moab-qa-iris-airburst.png`). |
