# FPV variant

1. On the [test server](drones.md) enable `KAMIKAZE_DRONE`, choose `DRONE_PAYLOAD_TIER = 2`, keep `STRIKE_OPS_ONLY = true` and set a five-second cooldown. In survival assemble with four iron ingots, two redstone, an observer and one TNT ×2.
2. Place the result. Try linking as a non-operator and then as an operator. Check ARMED and H. Land normally, retrieve and redeploy.
3. Set `/gamerule minecraft:tnt_explodes false` and press attack while piloting. Restore the rule. Using fresh items, repeat with attack, block contact and contact with a cow. Try linking again during cooldown and after it expires.
4. Repeat with a camera drone, then with FPV disabled on the server.

**Pass** Assembly consumes ingredients once. Only an authorized pilot gets the armed link. Normal return and unpiloted landings are inert. TNT disabled consumes the triggered variant without a blast. Each allowed trigger produces one ordinary tier blast and shares the notebook cooldown. Camera drones never trigger. Disabling FPV prevents new assembly, placement and links.
