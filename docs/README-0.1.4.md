# Realistic TNT 0.1.4: Heavy Ordnance & Tactical Strike

Realistic TNT `0.1.4` builds on `0.1.3` for **Fabric**, **Minecraft 26.3** and **Java 25** (`fabric-loader >= 0.20.1`, `fabric-api 0.167.0+26.3`, `fabric-language-kotlin 1.14.2+kotlin.2.4.21`). It adds the **Ivy Mike (MOAB)**, the **Bomb Assembly Table**, the **Tactical Notebook**, a real air-raid siren, and holographic menus that float in the world.

---

## Ivy Mike (MOAB)

* **Placement:** a 3-block horizontal cradle (`realistic_tnt:moab`). Craft it at the Bomb Assembly Table.
* **Ignition:** redstone signal, Flint and Steel, Fire Charge, a nearby explosion, or a linked Remote Detonator.
* **Yield:** the bomb is the Ivy Mike, with a real yield of 10.4 Mt (10.4 million tonnes of TNT equivalent). One yield unit is one kilogram of TNT. The Tactical Notebook power setting scales it from `×0.5` to `×4.0` (5.2 Mt to 41.6 Mt).
* **Scale limits:** Minecraft cannot simulate kilometres, so the reach is capped. Destruction, damage and window breakage stop at `DESTRUCTION_MAX_RADIUS` (512 blocks), craters at `CRATER_MAX_RADIUS` (250 blocks) and shockwave visuals at `VISUAL_MAX_RADIUS` (1500 blocks).
* **Airburst 1.8 m:** the real bomb airbursts about 1.8 m (6 ft) above the target. Placed and air-dropped MOABs use the same fuze height, so they produce the same blast at the same height. The fuze fires when the bomb is 1.8 m above the surface. A safety timeout still snaps a slow parachute drop to the same height if it runs long.
* **One blast for placed and air-dropped bombs:** the same yield at power `×1.0`, the same burst height and the same crater.
* **Full crater:** a 1.8 m burst counts as a surface burst, so the bomb digs a real crater (`4.5 * cbrt(yield)` blocks, capped at `CRATER_MAX_RADIUS`, 250 blocks). Only true high airbursts (RDS-37 at 150 m) leave the ground intact.
* **Calibrated shock:** the MOAB shock uses Hopkinson-Cranz scaling for the 10.4 Mt yield at 1.8 m height. Because Minecraft cannot simulate kilometres, every reach is capped: structural breakage and windows reach the 512-block destruction cap (it sets no fires: only the thermobaric Trocano does), and a bare player takes lethal shock damage out to 500 blocks. Nothing beyond 512 blocks is hurt by the shock. The power setting scales the yield as above. Ordinary TNT, `/tnt` and detonators keep their existing behaviour.

## Air-raid siren

A new sound plays at the target and on the falling bomb every ~12 seconds (the clip's length, 237 ticks), and whenever a placed MOAB is lit. It is audible up to about 256 blocks. The subtitle reads "Air-raid siren wails". The Warning Siren setting turns the air-drop siren off.

Siren recording: "Thunderbolt in Fast Wail" by mordeby, Freesound #635164, CC0.

## Holographic menus

Menus are floating panels in the world. Use the normal crosshair to operate them:

* **Open:** right-click with the Tactical Notebook (formerly Tactical Remote), or press **K**, to open its panel in front of you. Right-clicking the Bomb Assembly Table opens a panel above it.
* **Operate:** aim at a row, then left-click to select or increase a value (`+`), or right-click to decrease it (`−`).
* **Close:** press **[X]**, press **K** again, or walk more than 6 blocks away from the panel.

## Bomb Assembly Table

* **Crafting:** `III / RCR / B B`, where `I` is iron ingot ×3, `R` is redstone ×2, `C` is crafting table ×1, and `B` is iron block ×2.
* **Panel:** shows both recipes, your have/need counts, and an ASSEMBLE button for each.

| Item | Ingredients |
|---|---|
| Ivy Mike (`realistic_tnt:moab`) | 4 iron blocks, 2 TNT x1000, 4 redstone blocks, 1 Remote Detonator |
| Tactical Notebook (`realistic_tnt:tactical_remote`) | 2 iron blocks, 1 compass, 2 redstone blocks, 1 Remote Detonator |

## Tactical Notebook

* **Strike:** the panel opens on a map of the area you have explored (drag to pan, `+`/`-` to zoom). Click a point to set the target, at any distance, then press **LAUNCH STRIKE**. Aiming at the ground no longer calls a strike.
* **Settings panel:**

| Setting | Range | Default |
|---|---|---|
| Parachute | on / off | — |
| Warning siren | on / off | — |
| Power | `×0.5` to `×4.0` (5.2 Mt to 41.6 Mt) | — |
| Drop speed | `×0.5` to `×2.0` | — |
| Drop altitude | 32 to 160 blocks | 96 |
| Cooldown | 0 to 10 seconds | 1.0 |

* **Reset defaults** asks for confirmation before resetting every setting.
* **LAUNCH STRIKE** saves the settings, sends the strike onto the map target and closes the panel. It stays disabled until a target is picked.

---

## Verification

Unit tests cover the yield, the airburst plan, the calibrated shock profile and the ordinary-TNT snapshot.

In-game checks on Minecraft 26.3 (vanilla) cover:

* Panel aim, click, save and persistence; [X] close.
* Bomb Assembly Table crafting.
* Siren events.

The harness does not measure every radius. The overpressure radii come from the calibrated formulas (unit tests), and the harness checks the points above.
