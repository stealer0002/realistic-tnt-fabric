# QA: shockwave pass survives shader reload (26.4)

Bug seen (QA before 2026-12-13, 26.4 port): `Missing primitive topology` from the RenderPipeline
(`ShockwaveRenderer.kt:49`) when shaders reload; the post pass (heat haze, shock ring, winter tint) is dropped.

Cause: in 26.4 every pipeline must set its primitive topology. On 26.3 it came from
`POST_PROCESSING_SNIPPET`, which 26.4 removed, and the port built the pipeline from nothing.
Fix: build it like vanilla's full-screen passes (`RenderPipelines.GLOBALS_SNIPPET` +
`PrimitiveTopology.TRIANGLES`, vertex shader `core/screentriangle`).

## Steps
1. Start the 26.4 client with the mod, open a creative world.
2. Press F3+T (reload resources). Do it twice.
3. `/tnt 1000` at a block ~60 blocks away.
4. Repeat 2 and 3 with Iris + a shaderpack if Iris exists for 26.4.

## Pass
- `latest.log` has no `Missing primitive topology` and no `[realistic_tnt] shockwave` failure line.
- Step 3 shows the heat haze / refraction ring around the blast (not only particles).
