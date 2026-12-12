# Drone QA

Run `./gradlew build` on Java 25. Put the non-sources jar from `build/libs` on a Fabric 26.3 dedicated server. Use a disposable flat world with cheats, clear weather and daytime. Set `pause-when-empty-seconds=-1`, view and simulation distance 8, then restart. Install Lithium and C2ME for the compatibility pass. Use a second game directory and a distinct player for multiplayer.

For a dev client install Mod Menu in `run/mods`. Set `onboardAccessibility:false` in `run/options.txt`. Start with `./gradlew runClient --args="--quickPlayMultiplayer 127.0.0.1:25565"` using the actual server port. Set gameplay values in the **server** `config/realistic_tnt.conf` and restart. Mod Menu changes local settings and the integrated server.

Give each tester a controller. Give the pilot the drone and notebook.

```mcfunction
/give @s realistic_tnt:drone
/give @s realistic_tnt:drone_controller
/give @s realistic_tnt:tactical_remote
/weather clear
/time set noon
```

## Scenarios

- [Station item, panel clipping, power and battery drawer](drone-station.md)
- [Variants, camera, sound and telemetry](drone-models.md)
- [Photo cleanup, flight log and shared marks](drone-log.md)
- [Cargo, rescue and timed laps](drone-delivery.md)
- [Placement, recipes and creative tab](drone-placement.md)
- [Mouse, controls, collisions and body](drone-controls.md)
- [HUD, wind, thermal and shaderpacks](drone-video.md)
- [Action suppression and exits](drone-exit.md)
- [Charge, recovery and save data](drone-battery.md)
- [Range and held controls on signal loss](drone-range.md)
- [Rain, shelter and depletion](drone-rain.md)
- [Shockwave and recovery](drone-shock.md)
- [Mod Menu, disabling and reset](drone-config.md)
- [Notebook position and exact pin selection](drone-pin.md)
- [Notebook and Iris K conflict](drone-iris-key.md)
- [Two players, pickup rights and operator override](drone-ownership.md)
- [Death, disconnect, dimensions and unloaded terrain](drone-disconnect.md)
- [Lithium, C2ME and profile comparison](drone-performance.md)
- [FPV assembly, permissions and collisions](drone-fpv.md)

After each run, save both clients’ and the server’s `logs/latest.log`. Compare errors and mixin warnings against an unchanged build with the same mods. Require no new errors or mixin warnings and zero occurrences of `Async chunk modification`.
