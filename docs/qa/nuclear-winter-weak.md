# QA: nuclear winter looks weak (26.4)

Bug seen in game (2026-12-13, 26.4 port): after a nuke the nuclear winter is much weaker than on 26.3.

Cause (most likely): the winter darkening and cold tint are drawn only by the shockwave post pass
(`ShockwaveRenderer`, WinterParams vec4 in `shockwave.fsh`). On 26.4 that pipeline failed to compile
(see `shockwave-pipeline-reload.md`), so only fog/particles/ambience were left.
Fix: same as `shockwave-pipeline-reload.md`.

## Steps
1. Creative world, overworld, noon, clear weather.
2. `/tnt winter 1` (forces 100%), look around for 10 s, screenshot.
3. `/tnt winter 0.5`, screenshot. `/tnt winter clear`.
4. Compare with the same commands on 0.1.4.2 for 26.3.

## Pass
- At 100% the sky and terrain are dark and grey-blue like on 26.3; 50% is visibly in between.
- Clearing brings normal light back.
