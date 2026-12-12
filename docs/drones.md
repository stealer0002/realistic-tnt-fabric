# Drone field guide

Place a drone on a solid top surface and right-click it with the controller. Remap the keys in Controls. Your character stays in the world. Only the owner or an operator can service or recover the aircraft.

| Control | What it does |
| --- | --- |
| WASD, mouse, Space, Shift | Move, look, climb, descend |
| V or Esc | End the link and land |
| B | Cycle analog, white-hot, black-hot, night, vintage, digital and cinema |
| H | Toggle white-hot and the previous view |
| M | Mark the drone's X/Z in the Tactical Notebook |
| J | Mark locally and request sharing with scoreboard teammates in the same dimension |
| N | Save a local picture with XYZ in its filename |
| G | Drop the loaded stack from a carrier |
| K after landing | Open the notebook with the item in your inventory |

The thermal palettes use visible colours. Night vision brightens the rendered scene. Cinema hides the flight instruments. Use **Photos** on the notebook map to compare the last two captures. The full PNGs stay in the game's screenshots directory. Changing levels or disconnecting clears previews, the last 32 marks and the 256-point trail. Hover to read labels, including the last signal after a link drop. Only explicit J marks go to other players. The server uses the drone's own coordinates and limits sharing to once per two seconds.

## Choose a model

Craft the survey and utility models on a crafting table. Read the matching JSON under [recipes](../src/main/resources/data/realistic_tnt/recipe) for exact ingredients. The [editable Blockbench model](art/drone.bbmodel) includes separate pivots and switchable accessory groups. In game, the renderer applies model scale and dynamic paint and light colours.

| Item in the realistic_tnt namespace | Purpose |
| --- | --- |
| `drone` | Standard scout and camera |
| `mini_drone` | Smaller clearances and 85% thrust |
| `cartographer_drone` | XYZ readout and four route samples per second instead of one |
| `environment_drone` | Radiation, ash intensity and Minecraft's biome temperature index. Samples the map every five seconds |
| `cinema_drone` | Stabilized video and clean startup view |
| `industrial_drone` | Reads the first solid or fluid block up to eight blocks below and its redstone signal |
| `cargo_drone` | One stack. Right-click to load, use an empty hand to unload. Service items take priority |
| `rescue_drone` | Carries a stack and shows the nearest visible, tracked teammate |
| `racing_drone` | Fly within three blocks above gold, emerald, diamond and the original gold block. Players within 128 blocks see the lap time |

Loaded carriers reserve control for the owner or an operator. A saved parcel keeps its components. Picking up the aircraft returns the parcel separately.

## Maintenance

Name the item on an anvil. Apply dye or an iron ingot to a parked drone to change its colour or repair collision wear. Hard impacts add 10 points of wear. At 100 the drone needs repair. Swap a spare `drone_battery` directly on the parked aircraft. The charge bar follows the stored battery.

Land on a `drone_station` or place the item directly on the pad. The drawer separately charges one spare. Use a battery to insert or swap it, an empty hand to retrieve it and the controller to read its meter. The standard rate is 10 flight seconds per second. Redstone doubles that rate. With [Team Reborn Energy](https://github.com/TechReborn/Energy) installed on both sides, a provider below the station can supply 20 units per charging step for the same boost. Redstone takes priority. An empty or absent provider leaves normal charging available.

## Configuration

In Mod Menu open Realistic TNT → Drones. The arrows switch between general settings, flight, camera, HUD, visuals, sound, server settings and presets. Arcade, Realistic, Cinematic and Performance apply a group of changes. Custom keeps current values for manual adjustment. Save to apply. On a dedicated server edit `config/realistic_tnt.conf` and restart for gameplay settings.

`DRONE_ACCESS` selects everyone (0), teammates (1) or owner (2). The owner and operators always have access. `DRONE_LIMIT` and `DRONE_TOTAL` count loaded aircraft per owner and per dimension. No flight forces unloaded chunks. Use `DRONE_SHARING`, `DRONE_RACES` and `DRONE_DAMAGE` to control team marks, timed circuits and collision wear.
