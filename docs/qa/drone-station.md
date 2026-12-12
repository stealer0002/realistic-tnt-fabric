# Station, battery drawer and service

Use the [dedicated setup](drones.md) with 60 seconds of battery, 10 seconds of charge per second and a level area. Keep the server running while no players are present.

1. Give the pilot `realistic_tnt:drone_station`, `realistic_tnt:drone_battery`, a controller, iron and red dye. Look at the station in the inventory, place it on top of grass and look down about 30° from two blocks away.
2. Use the controller on the edge. Check the meter, six instructions and close button. Repeat with Brazilian Portuguese. The original item referenced a missing block model, and the lower panel could intersect the floor.
3. Place a partly discharged drone on the pad or fly onto it and exit. Wait two seconds. Check that its charge increases. Fly again to stop charging.
4. On a parked drone apply dye, then repair collision wear with an iron ingot. Rename the picked-up item on an anvil and redeploy. Check the new name in the HUD. Try the same interactions as another non-operator.
5. Use a spare on the drone to swap charge. Put the depleted spare into the pad. Retrieve it empty-handed, then insert it again and break the block. Check the charge bar and count the drops.
6. Repeat with a redstone source adjacent. Optionally install Team Reborn Energy 5.0.0 on both sides and put an upward-facing provider below the pad. Check its stored energy each second.

Pass when the item renders, the entire panel clears the floor, charge and paint survive pickup, strangers cannot service or take the drone, and breaking the station returns a single spare. Normal charging adds 200 ticks per second, capped at capacity. Redstone doubles the rate. Without redstone a provider supplying 20 units per step gives the same boost. Empty providers and missing API use the normal rate.
