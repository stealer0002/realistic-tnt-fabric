# Realistic TNT 0.1.4: Heavy Ordnance & Tactical Strike

Realistic TNT `0.1.4` builds on `0.1.3` for **Fabric**, **Minecraft 26.3** and **Java 25** (`fabric-loader >= 0.20.1`, `fabric-api 0.167.0+26.3`, `fabric-language-kotlin 1.14.2+kotlin.2.4.21`). It adds the **GBU-43/B MOAB**, the **Bomb Assembly Table**, the **Tactical Remote**, a real air-raid siren, and holographic menus that float in the world.

---

## GBU-43/B MOAB

* **Placement:** a 3-block horizontal cradle (`realistic_tnt:moab`). Craft it at the Bomb Assembly Table.
* **Ignition:** redstone signal, Flint and Steel, Fire Charge, a nearby explosion, or a linked Remote Detonator.
* **Yield:** 3,200 TNT. The Tactical Remote power setting scales it from `×0.5` to `×4.0` (1,600 to 12,800 TNT).
* **One blast for placed and air-dropped bombs:** a placed MOAB and an air-dropped MOAB produce the same ground blast at the impact point, with the same yield at power `×1.0` and the same crater.
* **No mid-air detonation:** the bomb only detonates on the ground. A safety timeout snaps a slow parachute drop to the ground if it runs long.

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
| Power | `×0.5` to `×4.0` (1,600 to 12,800 TNT) | — |
| Drop speed | `×0.5` to `×2.0` | — |
| Drop altitude | 32 to 160 blocks | 96 |
| Strike range | 64 to 320 blocks | 192 |
| Cooldown | 0 to 10 seconds | 1.0 |

* **Reset defaults** asks for confirmation before resetting every setting.
* **LAUNCH STRIKE** saves the settings, closes the panel and arms the remote. Then aim and right-click to drop.

---

## Verification

In-game harness on Minecraft 26.3 (vanilla): **39/39 checks passed**, covering:

* Panel aim, click, save and persistence; [X] close.
* Bomb Assembly Table crafting.
* Placed vs. air-dropped blast parity: crater depth 34 vs. 34 blocks; removed blocks 312,906 vs. 314,335 (0.5% difference).
* Siren events.
