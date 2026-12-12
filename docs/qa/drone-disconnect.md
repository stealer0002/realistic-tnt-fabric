# Lost pilot and terrain boundaries

1. On the [dedicated server](drones.md), reconnect between runs. While flying, die, disconnect, transfer to the Nether, switch away from the controller and remove the entity. Have an observer check for stuck control. Rejoin.
2. Set simulation distance to 3 and server range to 256. Fly straight out over flat terrain until control ends. Compare `/forceload query` before and after.

**Pass** Each interruption ends control. Surviving drones descend while simulated and can be linked again. Rejoin has no stale HUD or pin. The drone stops before unsimulated terrain with no new forced chunks.
