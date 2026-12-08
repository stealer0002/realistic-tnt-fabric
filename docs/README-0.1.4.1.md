# Realistic TNT 0.1.4.1: Fallout & Nuclear Winter

Realistic TNT `0.1.4.1` builds on `0.1.4` for **Fabric**, **Minecraft 26.3** and **Java 25** (`fabric-loader >= 0.20.1`, `fabric-api 0.167.0+26.3`, `fabric-language-kotlin 1.14.2+kotlin.2.4.21`). Mod Menu is optional and adds an in-game config screen.

What happens *after* the blast is now the point: fallout drifts with the wind, buildings collapse, fires spread into firestorms, and the soot can bring a nuclear winter.

## New bombs

| Bomb | Yield | Delivery |
|---|---|---|
| **Mk 16 / EC-16** (US, 1954) | 7 Mt, the weaponized Ivy Mike | B-36, parachute, high airburst |
| **Castle Bravo** (US, 1954) | 15 Mt surface burst, the heaviest fallout | C-130, parachute |
| **GBU-43/B MOAB** (US, 2017) | ~11 t TNT equivalent (est.) | MC-130 extraction, GPS-guided freefall |

- **Ivy Mike** is now the historical test device: a surface shot fired in place, with a visible countdown (light column, T-minus on the action bar, camera pushing in on the device).
- Trocano and RDS-37 historical data corrected.
- Era anthems for the new bombs (public-domain recordings).

## Fallout and radiation

- A **wind-blown radioactive plume** contaminates chunks downwind. Surface bursts make far more fallout than airbursts.
- **Black rain**: spent puffs drift on as a raining cloud, rain then ash.
- **Radiation Sickness** (stages I to V) as a real status effect, with thresholds matching acute radiation syndrome.
- **Mobs feel radiation** too, undead included. Survivors of a heavy dose can **mutate**: bigger, tougher, stronger, faster.
- Radiation gear: **Geiger counter** (direction finder, alarm, stay/safe times), pocket **dosimeter**, **potassium iodide** and **Prussian blue**.

## Destruction

- **Structural collapse**: the shock breaks walls, and buildings that lose their support cascade down. Hills cast a **shock shadow**.
- **Realistic fire**: the thermal pulse of nukes sets fires; wind-blown embers, **firestorms**, black smoke and **charred wood**.
- Mushroom clouds **linger for minutes** and drift with the wind.
- Craters carve about 2x faster.

## Nuclear winter

- Soot from what burns after a big blast darkens the overworld sky for days. A blast over ocean or desert burns nothing and brings no winter.
- Metro-style surface look: layered soot ceiling with a rust horizon, brown ground murk, sooty snow and ash, howling wind, dry lightning behind the soot.
- Killing cold under the dark sky: a roof, a fire or leather armor keeps you alive.

## Tactical Notebook

- Damage rings, predicted fallout plume, hot zones, danger-close warning, hover readout and strike history.
- Terrain estimate for unexplored areas, views up to 16 km.
- **Strikes use up the bomb** from your inventory outside creative (one per aircraft).
- Servers: strikes are ops-only by default, with a per-player cooldown (`STRIKE_OPS_ONLY`, `STRIKE_COOLDOWN_SECS`).

## Visuals and UI

- New pixel-art icon, per-country bomb colours with a class-coded nose (red nuclear, orange fire, black conventional), clean TNT tier labels.
- One UI palette for the detonator, Geiger, cinematic camera and holo panels.
- Shader: the fireball lights the landscape, far glare, brighter shock front.
- In-game **config screen** via Mod Menu, with a Nuclear tab.

## Performance

- Nukes no longer halve the server's tick rate: the far blast area is loaded, not simulated.
- Tsunami start radius capped so megaton blasts don't freeze the server; caps on fires per blast and on collapse work per tick.
- Lag watchdog logs slow 10 s windows with the mod's time per system.

## Credits

Original mod and Java/Fabric port by **stealer0002**, with help from **Gemini 4 Neon**.
