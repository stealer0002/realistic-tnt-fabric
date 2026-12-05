# Realistic TNT 0.1.4: Heavy Ordnance & Tactical Strike

Realistic TNT `0.1.4` builds on `0.1.3` for **Fabric**, **Minecraft 26.3** and **Java 25** (`fabric-loader >= 0.20.1`, `fabric-api 0.167.0+26.3`, `fabric-language-kotlin 1.14.2+kotlin.2.4.21`). It adds the **GBU-43/B MOAB**, the **Bomb Assembly Table**, the **Tactical Remote**, a real air-raid siren, and holographic menus that float in the world.

---

## GBU-43/B MOAB

* **Placement:** a 3-block horizontal cradle (`realistic_tnt:moab`). Craft it at the Bomb Assembly Table.
* **Ignition:** redstone signal, Flint and Steel, Fire Charge, a nearby explosion, or a linked Remote Detonator.
* **Yield:** the bomb is the Ivy Mike, with a real yield of 10.4 Mt (10.4 million tonnes of TNT equivalent). One yield unit is one kilogram of TNT. The Tactical Remote power setting scales it from `×0.5` to `×4.0` (5.2 Mt to 41.6 Mt).
* **Scale limits:** Minecraft cannot simulate kilometres, so the reach is capped. Destruction, damage and window breakage stop at `DESTRUCTION_MAX_RADIUS` (512 blocks), craters at `CRATER_MAX_RADIUS` (250 blocks) and shockwave visuals at `VISUAL_MAX_RADIUS` (1500 blocks).
* **Airburst 1.8 m:** the real bomb airbursts about 1.8 m (6 ft) above the target. Placed and air-dropped MOABs use the same fuze height, so they produce the same blast at the same height. The fuze fires when the bomb is 1.8 m above the surface. A safety timeout still snaps a slow parachute drop to the same height if it runs long.
* **One blast for placed and air-dropped bombs:** the same yield at power `×1.0`, the same airburst height and the same surface scar.
* **Shallow scar, no crater:** the Achin strike left no identifiable crater, so the MOAB scrapes only the top layers of the surface near ground zero (at most about 2 blocks deep at the centre).
* **Calibrated shock:** the MOAB shock is tuned to overpressure data (Hopkinson-Cranz scaling, 10.4 Mt at 1.8 m height): structural breakage to about 130 m (5 psi band), wood and light blocks to about 200 m (2 psi band), windows to about 380 m (1 psi band). Entity damage: a bare player dies to about 50 m, takes heavy damage to about 120 m and light damage to about 245 m. Nothing beyond about 325 m is hurt by the shock. These values scale with the power setting as the yield does. Ordinary TNT, `/tnt` and detonators keep their existing behaviour.

## Air-raid siren

A new sound plays at the target and on the falling bomb every ~12 seconds (the clip's length, 237 ticks), and whenever a placed MOAB is lit. It is audible up to about 256 blocks. The subtitle reads "Air-raid siren wails". The Warning Siren setting turns the air-drop siren off.

Siren recording: "Thunderbolt in Fast Wail" by mordeby, Freesound #635164, CC0.

## Holographic menus

Menus are floating panels in the world. Use the normal crosshair to operate them:

* **Open:** Shift+right-click with the Tactical Remote, or press **K**, to open the Tactical Remote panel in front of you. Right-clicking the Bomb Assembly Table opens a panel above it.
* **Operate:** aim at a row, then left-click to select or increase a value (`+`), or right-click to decrease it (`−`).
* **Close:** press **[X]**, press **K** again, or walk more than 6 blocks away from the panel.

## Bomb Assembly Table

* **Crafting:** `III / RCR / B B`, where `I` is iron ingot ×3, `R` is redstone ×2, `C` is crafting table ×1, and `B` is iron block ×2.
* **Panel:** shows both recipes, your have/need counts, and an ASSEMBLE button for each.

| Item | Ingredients |
|---|---|
| GBU-43/B MOAB (`realistic_tnt:moab`) | 4 iron blocks, 2 TNT x1000, 4 redstone blocks, 1 Remote Detonator |
| Tactical Remote (`realistic_tnt:tactical_remote`) | 2 iron blocks, 1 compass, 2 redstone blocks, 1 Remote Detonator |

## Tactical Remote

* **Strike:** a plain right-click calls an air-dropped MOAB onto the block you aim at, within strike range.
* **Settings panel:**

| Setting | Range | Default |
|---|---|---|
| Parachute | on / off | — |
| Warning siren | on / off | — |
| Power | `×0.5` to `×4.0` (5.2 Mt to 41.6 Mt) | — |
| Drop speed | `×0.5` to `×2.0` | — |
| Drop altitude | 32 to 160 blocks | 96 |
| Strike range | 64 to 320 blocks | 192 |
| Cooldown | 0 to 10 seconds | 1.0 |

* **Reset defaults** asks for confirmation before resetting every setting.
* **LAUNCH STRIKE** saves the settings, closes the panel and arms the remote. Then aim and right-click to drop.

---

## Verification

Unit tests cover the yield, the airburst plan, the calibrated shock profile and the ordinary-TNT snapshot.

In-game harness on Minecraft 26.3 (vanilla): **61/61 checks passed**, covering:

* Panel aim, click, save and persistence; [X] close.
* Bomb Assembly Table crafting.
* Placed vs. air-dropped blast parity: both burst at 1.8 m above the surface; removed blocks 43,922 vs. 43,923 in the measured cube; centre crater depth 3 vs. 3 blocks.
* Real-scale effects at the placed MOAB: a stone-brick hut at 80 m is destroyed (98 of 98 blocks gone), an oak hut at 180 m is damaged (41 of 98 blocks gone), a glass wall at 300 m is broken (25 of 25), a glass wall at 600 m is intact (25 of 25), a zombie at 30 m dies and a zombie at 300 m survives.
* Siren events.

The harness does not measure every radius. The overpressure radii come from the calibrated formulas (unit tests), and the harness checks the points above.
