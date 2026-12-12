<p align="center">
  <img src="src/main/resources/assets/realistic_tnt/icon.png" alt="Realistic TNT icon" width="128" />
</p>

<h1 align="center">Realistic TNT</h1>

<p align="center">
  <b>Progressive craters · synced shockwaves · mushroom clouds · real-water tsunamis · Ivy Mike · Mk 16 · Castle Bravo · MOAB · RDS-37 · Stuka · Trocano · TNT up to x1,000,000</b><br/>
  A Fabric mod for Minecraft Java Edition that keeps megablasts smooth at 20 TPS.
</p>

<p align="center">
  <a href="https://www.curseforge.com/minecraft/mc-mods/realistic-tnt"><img alt="CurseForge downloads" src="https://img.shields.io/curseforge/dt/1836467?style=for-the-badge&logo=curseforge&logoColor=white&label=CurseForge&color=F16436"></a>
  <a href="https://github.com/stealer0002/realistic-tnt-fabric/releases/latest"><img alt="Latest release" src="https://img.shields.io/github/v/release/stealer0002/realistic-tnt-fabric?style=for-the-badge&logo=github&color=24292f"></a>
  <img alt="Minecraft 26.3" src="https://img.shields.io/badge/Minecraft-26.3-62B47A?style=for-the-badge">
  <img alt="Fabric" src="https://img.shields.io/badge/Loader-Fabric-DBD0B4?style=for-the-badge">
  <img alt="Java 25" src="https://img.shields.io/badge/Java-25-E76F00?style=for-the-badge&logo=openjdk&logoColor=white">
  <a href="LICENSE"><img alt="MIT License" src="https://img.shields.io/badge/License-MIT-3DA639?style=for-the-badge"></a>
</p>

<p align="center">
  <a href="https://www.curseforge.com/minecraft/mc-mods/realistic-tnt"><b>⬇️ Download on CurseForge</b></a> ·
  <a href="https://github.com/stealer0002/realistic-tnt-fabric/releases/latest"><b>📦 GitHub Releases</b></a> ·
  <a href="#%EF%B8%8F-configuration"><b>⚙️ Configuration</b></a> ·
  <a href="docs/DEVLOG.md"><b>🛠️ Devlog</b></a>
</p>

<p align="center">
  <img src="docs/media/hero_mushroom.jpg" alt="A x1,000,000 TNT mushroom cloud rising over a snowy plain" width="100%" />
</p>

---

## 💥 Features

<table>
<tr>
<td width="50%" valign="top">

### 🕳️ Progressive craters
- **Multi-stage destruction:** crater carving, raised rims, wall slumping, surface lift and flying debris. The shockwave flattens plants, leaves and glass, throws wood and dirt and knocks buildings down. Secondary fires come from the Trocano (its in-game blast uses a thermobaric-style profile; the real bomb's fill was never published) and from the thermal pulse of any blast of 1 kt or more, like the flash of a nuke.
- **Shattered windows:** glass and panes break as the shockwave sweeps past, all the way to the end of its reach, with a natural falloff near the edge. Cities feel the blast.
- **Thermal scorching:** blasts cook the ground into `blackstone`, `glass` and `coarse_dirt`.
- **Deferred megablasts:** chunks that were unloaded during a huge blast get their crater, rim, scorch (and fires) when they load later, even after a server restart.
- **Smooth at scale:** adaptive tick budgeting and chunk batching keep `100,000+` TNT from freezing the server.

</td>
<td width="50%" valign="top">

### 🌫️ Shockwaves, clouds & 3D audio
- **Native post-processing shader:** refractive shock distortion, Wilson condensation ring, volumetric fireball and mushroom cloud, dust skirt, flash and afterimage. It costs nothing when no blast is active.
- **True server–client sync:** the visible ring, damage, knockback, camera shake and delayed boom all arrive together.
- **15 custom sounds** across 4 distance tiers, plus ear ringing and temporary sound muffling.

</td>
</tr>
<tr>
<td width="50%" valign="top">

### 🌊 Real-water tsunamis
- Blasts in or near deep water push **real, directional waves** of water blocks.
- Coastal flooding, basins that fill up, runoff and shoreline erosion.
- A foamy curling-crest shader drawn exactly on top of the real water.

</td>
<td width="50%" valign="top">

### 📡 Tactical remote detonator
- Link up to **64 TNT** (or a placed **Ivy Mike**) and set them off from **any distance**.
- Animated GPS antenna with **distance and lethality LEDs**.
- Tactical HUD that accounts for difficulty, health, fall, fire and rim danger.
- Big stacks stretch their fuse, with a live action-bar countdown and chunk-holding tickets.

</td>
</tr>
<tr>
<td width="50%" valign="top">

### 💣 Heavy ordnance: Ivy Mike, Mk 16, Castle Bravo, MOAB, RDS-37, Stuka and Trocano
- **3-block cradle:** place it on the ground and light it with redstone, Flint & Steel, a Fire Charge, a nearby explosion, or a linked Remote Detonator.
- **Ivy Mike, 10.4 Mt real yield:** the first thermonuclear device, and its real 10.4 Mt yield is what it delivers in game. The Tactical Notebook's power setting scales it from `×0.5` to `×4.0` (5.2 Mt to 41.6 Mt). One yield unit is one kilogram of TNT.
- **Scale limits:** Minecraft cannot simulate kilometres, so the reach is capped: destruction at 512 blocks (`DESTRUCTION_MAX_RADIUS`), craters at 250 blocks (`CRATER_MAX_RADIUS`) and shockwave visuals at 1500 blocks (`VISUAL_MAX_RADIUS`).
- **A test device, not a bomb:** the real Ivy Mike was a ~74 t cryogenic device fired in a shot cab on Elugelab, too heavy for any aircraft. So no plane brings it: you place it, or the Tactical Notebook sets it on the target and fires it after a 10 s countdown. It is a surface burst, like the real shot: it digs a full crater up to the 250-block cap. Its shock reaches the 512-block destruction cap: structural damage, window breakage and the fires of its thermal pulse reach it, and a bare player takes lethal shock damage out to 500 blocks.
- **Air-raid siren:** a real siren wails at the target and on the falling bomb, and whenever a placed bomb is lit (not the Ivy Mike: it was a test shot on an evacuated atoll). Audible up to about 256 blocks.

</td>
<td width="50%" valign="top">

### 🛠️ Bomb Assembly Table & Tactical Notebook
- **Bomb Assembly Table:** crafted from iron ingots, redstone, a crafting table and iron blocks. Right-click it to open a floating panel with every recipe, your have/need counts, and ASSEMBLE buttons.
- **Tactical Notebook** (was the Tactical Remote; old remotes become notebooks and keep their settings): right-click (or **K**) opens a floating panel with a top-down map of everything you have explored. Drag to pan, `+`/`-` to zoom, click a point to set the target, then **LAUNCH STRIKE**. The target can be kilometres away: the aircraft flies in from afar and the path and blast area stay loaded until the blast is over. **SETTINGS** shows parachute, siren, power, drop speed, drop altitude, Stuka formation and the cinematic camera.
- **No more aim-to-strike:** aiming at the ground used to drop the bomb on the player; the target now always comes from the map.

</td>
</tr>
</table>

See [docs/README-0.1.4.md](docs/README-0.1.4.md) for the 0.1.4 release notes: ordnance details, recipes, and menu controls.

## Camera drone

See the [drone field guide](docs/drones.md) for the eight additional models, charging station, flight modes, team marks, photo gallery, delivery and racing.

Place a Camera Drone on the ground. Right-click it with a Drone Controller to fly. Use WASD and the mouse, Space to climb and Shift to descend. Your body remains vulnerable. Press **H** for white-hot video, **M** to pin the drone's X/Z on the Tactical Notebook map, and **V** or **Esc** to return. Click the amber pin in the notebook to select it. The green square shows the drone.

Wind pushes the drone and rain doubles battery use by default. Weak signal adds interference past 80% of radio range. Losing the link, a nearby shockwave or an empty battery brings the drone down. The owner or an operator can sneak and right-click to recover a parked drone. The item retains its charge, even at zero. A fresh drone starts full. Flight stays inside simulated terrain. See [drone QA](docs/qa/drones.md) for multiplayer and shaderpack checks.

Servers can enable the **FPV Kamikaze Drone** in the Drones section. Assemble it at the Bomb Assembly Table. It uses the same controller and camera. While piloted, the ARMED variant triggers its configured TNT tier on block or entity contact or an attack click. The server applies the Tactical Notebook’s strike permissions and cooldown. Disabling TNT makes it a dud. Returning to the pilot or losing the link disarms it.

## 🎯 Arsenal

<p align="center"><img src="docs/media/arsenal_gallery.png" alt="The arsenal: seven historical bombs, nose colour = class" width="100%" /></p>

On the RDS-37, Mk 16, Castle Bravo, MOAB, SC 500 and Trocano items the nose colour tells the class at a glance: **red = nuclear**, **orange = large blast with fires**, **black = conventional**.

| | Bomb | Class | Yield | Delivery |
|:---:|---|---|---|---|
| <img src="src/main/resources/assets/realistic_tnt/textures/gui/moab_thumb.png" width="160" alt="Ivy Mike" /> | **Ivy Mike** (US, 1952) | 🔴 Nuclear | 10.4 Mt, `×0.5` to `×4.0` | None: fired in place (surface shot) |
| <img src="src/main/resources/assets/realistic_tnt/textures/gui/rds37_thumb.png" width="160" alt="RDS-37" /> | **RDS-37** (USSR, 1955) | 🔴 Nuclear | 1.6 Mt | Tu-16, parachute, high airburst |
| <img src="src/main/resources/assets/realistic_tnt/textures/gui/sc500_thumb.png" width="160" alt="Stuka SC 500" /> | **SC 500** (Germany) | ⚫ Conventional | ~220 kg of explosive | Ju 87 dive, up to 90 in formation |
| <img src="src/main/resources/assets/realistic_tnt/textures/gui/trocano_thumb.png" width="160" alt="Trocano" /> | **Trocano** (Brazil) | 🟠 Large blast | ~9.5 t (estimate, official data is restricted), sets fires even below the 1 kt thermal pulse | C-130, parachute |
| <img src="src/main/resources/assets/realistic_tnt/textures/gui/castle_bravo_thumb.png" width="160" alt="Castle Bravo" /> | **Castle Bravo** (US, 1954) | 🔴 Nuclear | 15 Mt surface burst, the heaviest fallout | C-130, parachute |
| <img src="src/main/resources/assets/realistic_tnt/textures/gui/gbu43_thumb.png" width="160" alt="GBU-43/B MOAB" /> | **GBU-43/B MOAB** (US, 2017) | ⚫ Conventional | ~8.5 t of H6 (~11 t TNT, est.) | MC-130 extraction, GPS-guided freefall |
| <img src="src/main/resources/assets/realistic_tnt/textures/gui/mk16_thumb.png" width="160" alt="Mk 16" /> | **Mk 16 / EC-16** (US, 1954) | 🔴 Nuclear | 7 Mt (design 6-8 Mt, est.), the weaponized Ivy Mike | B-36, parachute, high airburst |


---

## ☢️ Nuclear winter & fallout

After a big blast the fallout drifts downwind as a radioactive plume, with black rain and ash, and chunks it crosses stay hot: carry a Geiger counter, and watch the mobs that survive a heavy dose mutate. If enough burns, the soot closes the sky for days: a near-black ceiling with a rust horizon, sooty snow, dry lightning behind the clouds, and a cold that kills anyone caught outside. See [docs/README-0.1.4.1.md](docs/README-0.1.4.1.md) for everything new in 0.1.4.1. Fixes in 0.1.4.2 (shaderpacks, C2ME, black craters and more): [docs/README-0.1.4.2.md](docs/README-0.1.4.2.md).

---

## 🧨 Seven tiers of TNT

`TNT x2` · `x10` · `x100` · `x1,000` · `x10,000` · `x100,000` · `x1,000,000`. All of them are craftable and live in their own creative tab. Nearby TNT blocks and overlapping blasts **merge automatically** with cube-root mass scaling, so a pile of small charges behaves like one big one.

<p align="center">
  <img src="docs/media/tier_x10.jpg" alt="TNT x10" width="32%" />
  <img src="docs/media/tier_10k.jpg" alt="TNT x10,000" width="32%" />
  <img src="docs/media/tier_1m.jpg" alt="TNT x1,000,000" width="32%" />
</p>

---

## 📸 Gallery

<table>
<tr>
<td align="center" width="50%"><img src="docs/media/fireball_x1.jpg" alt="Fireball of a single TNT" /><br/><sub><i>Fireball of a single TNT</i></sub></td>
<td align="center" width="50%"><img src="docs/media/debris_fires.jpg" alt="Flying debris and secondary fires" /><br/><sub><i>Flying debris and secondary fires</i></sub></td>
</tr>
<tr>
<td align="center"><img src="docs/media/shockwave_fireball.jpg" alt="Shockwave ring around a fireball" /><br/><sub><i>The shock front leaving the fireball</i></sub></td>
<td align="center"><img src="docs/media/condensation_ring.jpg" alt="Mushroom cloud with condensation rings" /><br/><sub><i>Condensation rings around the stem</i></sub></td>
</tr>
<tr>
<td align="center"><img src="docs/media/night_mushroom_ring.jpg" alt="Mushroom cloud at night" /><br/><sub><i>Night blast, lit by its own fire</i></sub></td>
<td align="center"><img src="docs/media/sunset_cloud.jpg" alt="Mushroom cloud at sunset" /><br/><sub><i>Sunset megablast</i></sub></td>
</tr>
<tr>
<td align="center"><img src="docs/media/giant_cloud.jpg" alt="Giant ash cloud towering over a village" /><br/><sub><i>x1,000,000: the cloud swallows the sky</i></sub></td>
<td align="center"><img src="docs/media/megacrater.jpg" alt="Huge crater with a molten floor" /><br/><sub><i>…and the crater it leaves behind</i></sub></td>
</tr>
</table>

---

## 🎨 Shaderpack compatibility

Works with **Iris** shaderpacks. With **Bliss**, **Chocapic13**, **Complementary Reimagined**, **Complementary Unbound**, **Photon**, **Sildur's Vibrant**, **Solas** and **AstraLex**, the shockwave pushes and tears the pack's own 3D clouds: bigger blasts open bigger holes and sweep the cloud layers farther out, and the holes stay open for a while before slowly healing. Other shaderpacks get a simpler sky shift. Tested with Iris `1.11.7` + Sodium `0.9.2`.

See the [0.1.3 release notes](https://github.com/stealer0002/realistic-tnt-fabric/releases/tag/v0.1.3) for everything new in The Big Update.

- Since **0.1.1**, the mushroom cloud, fireball and shock rings stay locked to the world while you walk with a shaderpack on, because view bobbing is now handled correctly.
- Use Sodium `0.9.2`: Sodium `0.9.3` refuses to load next to Iris `≤ 1.12.0`.
- Without a shaderpack (or without Iris at all), everything renders through the vanilla pipeline, and the vanilla clouds get the same shockwave push.

---

## 📥 Installation

1. Install **[Fabric Loader](https://fabricmc.net/use/) `≥ 0.20.1`** for Minecraft **26.3** (Java **25+**).
2. Drop these into your `mods/` folder:
   - **Realistic TNT** ([CurseForge](https://www.curseforge.com/minecraft/mc-mods/realistic-tnt) or [GitHub Releases](https://github.com/stealer0002/realistic-tnt-fabric/releases/latest))
   - [Fabric API](https://www.curseforge.com/minecraft/mc-mods/fabric-api) `≥ 0.167.0+26.3`
   - [Fabric Language Kotlin](https://www.curseforge.com/minecraft/mc-mods/fabric-language-kotlin) `≥ 1.14.2+kotlin.2.4.21`
3. On a server, install it **on both the server and every client**.

**Operator command:** `/tnt <n>` spawns a cluster of `1–20,000,000,000` TNT up to 128 blocks away (OP level 2).

---

## ⚙️ Configuration

Everything lives in `config/realistic_tnt.conf` as `KEY = value` lines. The file is created automatically at `config/realistic_tnt.conf` the first time the game (or server) starts.

**In-game screen:** with [Mod Menu](https://modrinth.com/mod/modmenu) installed, open *Mods → Realistic TNT → Config* to change the common settings with sliders and toggles. Saving writes the same file and applies right away in singleplayer. On a dedicated server, the server's own file decides destruction and tsunamis. Expert keys stay file-only.

| Key | Default | What it does |
|---|:---:|---|
| `TNT_FLASH` | `1.0` | Screen flash and afterimage strength. **Set to `0` for photosensitivity.** |
| `TNT_DISTORTION` | `1.0` | Strength of the refractive shockwave distortion |
| `TNT_DETAIL` | `1` | Shader quality: `0` low, `1` normal, `2` high |
| `MUSHROOM_MIN_YIELD` | `1000` | TNT count where the mushroom cloud starts to form |
| `MUSHROOM_FULL_YIELD` | `5000` | TNT count for a fully formed mushroom cloud |
| `CLOUD_LINGER_SECS` | `240` | Seconds a full mushroom cloud stays in the sky after the blast (`0` turns it off, max `1800`) |
| `NUCLEAR_WINTER` | `true` | Soot from what burns after a big blast (a firestorm) darkens the overworld sky for days, with ash, snow, ice and cold. A blast over ocean or desert burns nothing and brings no winter, like the 1950s tests |
| `WINTER_SOOT_BLOCKS` | `50000` | Blocks burnt in a blast's fire zone (for one in-game day) that bring the winter to about 63% |
| `THERMAL_PULSE_YIELD` | `1000000` | Smallest TNT count (1 kt) whose thermal pulse sets fires |
| `WINTER_HALF_LIFE_DAYS` | `5` | In-game days for the winter to fade by half (`0.1–100`) |
| `WINTER_FREEZE` | `true` | Players out under a dark winter sky freeze, starve and die of frostbite. A roof over your head or a fire, campfire or lava nearby keeps you alive; each leather piece helps |
| `DEBRIS_PERCENT` | `5` | Share of destroyed blocks thrown as flying debris |
| `LIFT_YIELD` | `4.0` | Yield where blasts start lifting the surface |
| `LIFT_THROWS` | `20` | Max lifted blocks launched as flying debris |
| `MAX_THROW_SPEED` | `1.6` | Speed cap for thrown blocks |
| `MAX_FALLING` | `1024` | Cap on falling-block entities |
| `SCORCH` / `FIRE` | `true` | Thermal scorching / secondary fires (the Trocano, and the thermal pulse of blasts from `THERMAL_PULSE_YIELD` up) |
| `KNOCKBACK` | `1.35` | Knockback multiplier |
| `TSUNAMI` | `true` | Water blasts create tsunamis |
| `TSUNAMI_MIN_YIELD` | `10` | Smallest blast that makes a wave |
| `TSUNAMI_MAX_HEIGHT` | `18` | Wave height cap, in blocks |
| `TSUNAMI_FLOOD` | `true` | Coastal flooding and basin filling |
| `TSUNAMI_SHADER` | `true` | Foamy crest shader on the waves |
| `DRONES` | `true` | Allow drone placement and flight |
| `DRONE_BATTERY_SECONDS` | `180` | Flight time per fresh charge in dry weather |
| `DRONE_RANGE` | `96` | Radio range in blocks from the pilot |
| `DRONE_NOISE` | `0.5` | Local camera noise and glitches, from 0 to 1 |
| `KAMIKAZE_DRONE` | `false` | Allow assembly, placement and piloting of the FPV variant |
| `DRONE_PAYLOAD_TIER` | `2` | Existing TNT multiplier (2, 10, 100, 1000, 10000, 100000 or 1000000) |
| `ANTHEM` | `true` | Plays the bomb's national anthem while the Tactical Notebook menu is open |
| `DEFERRED_CHUNKS` | `true` | Finish craters in chunks that load later |
| `HOLD_CHUNKS` | `16` | Max radius, in chunks, kept loaded around a lit blast |
| `CRATER_MAX_RADIUS` | `250` | Max crater radius in blocks (`16–512`) |
| `DESTRUCTION_MAX_RADIUS` | `512` | Max destruction, damage, rim, lift, fire & window radius in blocks (`64–1024`) |
| `VISUAL_MAX_RADIUS` | `1500` | Max visual shockwave & cloud radius in blocks (`256–4000`) |

There are also expert keys (`ESCAPE_SPEED`, `MAX_FOLD`, `BREAKS_AT`). Leave them at their defaults unless you know what you are tuning.

---

## 🔨 Building from source

```sh
./gradlew build          # needs JDK 25; the jar ends up in build/libs/
```

---

## ❤️ Credits & license

- Original mod by **stealer0002**: [horizon-realistic-tnt](https://github.com/stealer0002/horizon-realistic-tnt)
- Java Edition / Fabric port by **stealer0002**
- Anthems of the newer bombs, both public domain: *The Star-Spangled Banner*, U.S. Marine Band, c. 1953 (Library of Congress) for the Castle Bravo and the Mk 16; *The Star-Spangled Banner*, U.S. Navy Band, 2022 for the GBU-43/B MOAB
- Released under the **[MIT License](LICENSE)**

<p align="center"><sub>Light the fuse responsibly. 🧨</sub></p>
