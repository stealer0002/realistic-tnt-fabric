# Dedicated server profile

1. Use [Lithium and C2ME](drones.md), 180 seconds of battery and enough range to accommodate drift. Start server profiling with `/jfr start`.
2. Record a minute with the pilot alone, a minute after placing a parked drone and a minute of hovering. Stop with `/jfr stop`.
3. Compare server tick events, allocation stacks, chunk tickets and all latest logs across the three intervals.

**Pass** No sustained ticket growth or repeated allocations from drone control logic. Minecraft entity movement and networking have engine costs. Require zero async chunk modification reports and no new errors or mixin warnings.
