# Realistic TNT 0.1.4: Heavy Ordnance & Tactical Strike

Realistic TNT `0.1.4` builds on `0.1.3` for **Fabric**, **Minecraft 26.3** and **Java 25** (`fabric-loader >= 0.20.1`, `fabric-api 0.167.0+26.3`, `fabric-language-kotlin 1.14.2+kotlin.2.4.21`).

This version adds:

- four bombs: **Ivy Mike**, **RDS-37**, **Stuka SC 500** and **Trocano**;
- aircraft that deliver them;
- the **Tactical Notebook**, which picks a target on a map;
- Stuka formations;
- a cinematic camera;
- the **Bomb Assembly Table**;
- holographic menus that float in the world.

---

## The bombs

Every bomb can be placed as a block and lit, with redstone, Flint and Steel, a Fire Charge, a nearby explosion or a linked Remote Detonator. It can also be called in from the Tactical Notebook, and then an aircraft flies in and drops it on the target. One yield unit is one kilogram of TNT.

### Ivy Mike

* **Bomb:** the first thermonuclear device, at its real yield of **10.4 Mt**. The power setting scales it from `×0.5` to `×4.0`.
* **Delivery:** none. The real device weighed ~74 t with its cryogenic plant and was never a weapon. The Tactical Notebook sets it on the target and fires it after a 10 s countdown.
* **Burst:** it fires on the ground, like the real shot in its shot cab on Elugelab, so it digs a full crater.
* **Shock:** it reaches the 512-block destruction cap. A player with no protection takes lethal damage out to 500 blocks.
* **Crater:** it forms in stages over a few seconds, so the game does not freeze.

### RDS-37

* **Bomb:** the first Soviet two-stage thermonuclear bomb (1955), at **1.6 Mt**.
* **Delivery:** a Tu-16 bomber drops it on a parachute.
* **Dropped from the aircraft:** a **high airburst** about 150 m up, or lower under a low build limit. It leaves **no crater**. The blast flattens the surface from ground zero outward: trees, buildings and anything standing are knocked down to the soil, and the ground is scorched.
* **Placed on the ground:** it detonates at ground level and **digs a crater**.

### Stuka SC 500

* **Bomb:** a 500 kg contact bomb (about 220 kg of explosive). It bursts where it hits, including at the bottom of a hole.
* **Delivery:** a Junkers Ju 87 dives in with the "Jericho trumpet" siren and pulls up after the release.
* **Formations:** the notebook can send several Stukas at once. Each aircraft aims at its own point around the target, so the craters spread out instead of piling up into walls.

| Formation | Aircraft | Spread around the target |
|---|---|---|
| Kette | 3 | up to ~6 blocks |
| Staffel | 9 | up to ~15 blocks |
| Gruppe | 27 | up to ~30 blocks |
| Geschwader | 90 | up to ~55 blocks |

* **Craters:** repeated blasts in the same place do not stack their rims into towers.

### Trocano

* **Bomb:** the Brazilian large-blast bomb built by IAE/DCTA (2004-2011). Its real mass and fill were never published, so the ~9.5 t yield here is an estimate. The fires are a game choice, not an official "thermobaric" spec.
* **Delivery:** an Air Force C-130 drops it on a parachute.
* **Burst:** it fires 1.8 m above the ground. It pulls air back toward the centre after the blast.
* **Fire:** it is the only **conventional** bomb that sets fires (nuclear bombs from 1 kt up set fires with their thermal pulse). Its crater is smaller than the Stuka's.

---

## Fire

With **Realistic Fire** on (config `REALISTIC_FIRE`, on by default), every fire in the world, not just bomb fires, behaves more like the real thing:

* **Wind:** embers ride the world wind (the same wind that carries fallout) and light fuel 2 to 6 blocks downwind. Calm days barely spread; a stiff breeze runs a fire across a forest. Rain stops the embers.
* **Black smoke:** burning blocks pour black smoke that leans with the wind.
* **Charred wood:** logs and planks the fire eats are often left standing as Charred Logs and Charred Planks. Charred logs drop charcoal.
* **Firestorm:** where a lot burns at once (a wooden town, a forest after a nuke), the area turns into a firestorm, like Hamburg in 1943 or Hiroshima in 1945. It sucks air and mobs in towards its core, sets anyone close on fire, throws embers in every direction and raises a tall black column.
* **Soot:** blocks that burn after a nuclear blast feed the nuclear winter's soot, so a nuke over a wooden city darkens the sky and one over a desert does not.
* **Cost:** the extra work runs only where fire is already burning and is capped per tick.

---

## How the blast behaves

* **Scale limits:** Minecraft cannot simulate kilometres, so every reach is capped.

| What | Cap |
|---|---|
| Destruction, damage and broken windows | 512 blocks |
| Crater radius | 250 blocks |
| Shockwave visuals | 1500 blocks |

* **Shockwave:** it reaches you soon after the flash, without a long wait for the terrain to finish.
* **Plants:** leaves, grass and flowers are shredded in place instead of flying through the air.
* **Unloaded chunks:** chunks that were unloaded during a huge blast get their crater, flattening and scorching when they load later, even after a server restart.
* **Ordinary TNT:** `/tnt` and the detonators keep their existing behaviour.

## Tactical Notebook

The Tactical Notebook replaces the old Tactical Remote. Remotes in existing worlds become notebooks automatically.

* **Open:** right-click with the notebook, or press **K**.
* **Pick a bomb:** use ◀ ▶. Each bomb has its own card and anthem.
* **Pick a target:** the map shows the area you have already explored. Drag to pan, and use `+`/`-` to zoom. Click a point to set the target, at any distance, even kilometres away, then press **LAUNCH STRIKE**.
* **Safety:** aiming at the ground no longer calls a strike, so the bomb no longer lands on you.
* **Far targets:** the area around the target is loaded before the launch. The aircraft and the bomb work with no player nearby.

| Setting | Range |
|---|---|
| Parachute | on / off |
| Warning siren | on / off |
| Power | depends on the bomb (Ivy Mike `×0.5` to `×4.0`) |
| Drop speed | `×0.5` to `×2.0` |
| Drop altitude | 32 to 160 blocks (default 96) |
| Cooldown | 0 to 10 seconds (default 1.0) |
| Formation | Stuka only: Kette, Staffel, Gruppe, Geschwader |
| Cinematic camera | on / off |

* **Reset defaults** asks for confirmation before it resets every setting.

## Cinematic camera

When it is on, the camera leaves your body and follows the strike:

1. the aircraft;
2. the bomb or the parachute;
3. the explosion.

* **Picture:** black bars at the top and bottom, a shake when the shockwave arrives, and a pause on the mushroom cloud or the fire.
* **Your body:** it stays where it is and safe.
* **Skip:** press **Backspace**. It can be changed in Options > Controls > Key Binds, in the "Realistic TNT" section. The camera comes back to you at once.

## Air-raid siren

A siren plays at the target and on the falling bomb, and whenever a placed bomb is lit. It is audible up to about 256 blocks. The Warning Siren setting turns it off.

Siren recording: "Thunderbolt in Fast Wail" by mordeby, Freesound #635164, CC0.

## Holographic menus

Menus are panels that float in the world, and you use them with the normal crosshair.

* **Operate:** aim at a row. Left-click selects a row or raises its value (`+`); right-click lowers it (`−`).
* **Close:** press **[X]**, press **K** again, or walk more than 6 blocks away.

## Bomb Assembly Table

* **Crafting:** `III / RCR / B B`, where `I` is an iron ingot, `R` is redstone, `C` is a crafting table and `B` is an iron block.
* **Panel:** right-click the table. It shows each recipe with your have/need counts and an **ASSEMBLE** button.

| Item | Ingredients |
|---|---|
| Ivy Mike | 4 iron blocks, 2 TNT x1000, 4 redstone blocks, 1 Remote Detonator |
| RDS-37 | 3 iron blocks, 1 TNT x1000, 3 redstone blocks, 1 Remote Detonator |
| Stuka SC 500 | 1 iron block, 2 TNT x100, 1 redstone block, 1 Remote Detonator |
| Trocano | 2 iron blocks, 1 TNT x1000, 2 redstone blocks, 1 Remote Detonator |
| Tactical Notebook | 2 iron blocks, 1 compass, 2 redstone blocks, 1 Remote Detonator |

---

## Verification

Unit tests cover these areas:

- the yields and burst plans of each bomb;
- the RDS-37 behaviour, placed and dropped;
- the shock profiles;
- the formation spread and the rim cap;
- the strike target checks;
- the explored-map cache;
- the ordinary-TNT snapshot.

The in-game QA on Minecraft 26.3 runs these scenarios:

| Bomb or feature | Checked |
|---|---|
| Ivy Mike | placed |
| RDS-37 | dropped and placed |
| Stuka | single bomb and Staffel formation |
| Trocano | — |
| Map strikes | target about 2 km away |

In each scenario it checks:

- the accuracy of the hit;
- the crater or the flattening;
- that only the Trocano and nuclear bombs (thermal pulse, 1 kt and up) set fires;
- that the player takes no damage;
- that every chunk ticket is released;
- the server tick time.
