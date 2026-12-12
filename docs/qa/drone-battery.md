# Pickup used to refill the battery

1. Set server battery to 20 seconds. In [survival](drones.md), fly for five seconds. Release, approach the parked drone and record its exact charge with `/data get entity @e[type=realistic_tnt:drone,limit=1,sort=nearest] charge`.
2. Reconnect briefly, disconnect and restart the server. Rejoin and record charge again.
3. Sneak and right-click, select the recovered item, inspect `/data get entity @s SelectedItem`, place it again and compare entity charge before linking. Repeat at zero.

**Pass** Only flight consumes charge. Restart clears the pilot. The item carries remaining ticks and capacity and redeployment preserves both exactly. Zero stays zero and refuses a new link. The old build returned a 72% drone at 100%.
