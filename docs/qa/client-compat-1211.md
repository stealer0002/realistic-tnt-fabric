# Client integration in Fabric 1.21.1

## Notebook lifecycle

The earlier map code could create and upload a DynamicTexture from the
AFTER_TRANSLUCENT draw path on opening, zooming or dragging. Map preparation
now happens after input and exploration on END_CLIENT_TICK. The renderer skips
stale map views. TextureManager.release removes the registered texture on a
world change, disconnect and shutdown. The noPanel switch also blocks input,
network opens and map scans, preventing invisible panels consuming clicks.

Test opening, zooming, dragging, pausing and switching dimensions. Reconnect
and look for a stale map or a missing-texture sprite. Check that the key
binding and category resolve to localized names. With noPanel enabled,
verify a click still reaches vanilla and no map work occurs.

## Iris and world effects

Only the public Iris v0 API is queried when Iris is installed. If the query
fails, use particles. Private shader transforms, unused cloud tracking and
their retired tests were removed from this port. See world-effects-1.21.1.md
for the GPU probe and black-flicker-1.21.1.md for the live comparison.

## Sound and particles

The initial play path in 1.21.1 calls calculateVolume(float, SoundSource).
The old hook only saw subsequent SoundInstance updates. The two hooks now
apply the same multiplier on their respective paths. Verify a short ambient
sound starting during muffling, a continuing loop and recovery afterwards.
The mod's own sounds remain exempt.

Initial bursts previously bypassed the 96-particle tick budget. They now
share at most 48 slots across new events, with plumes and trails consuming
the remainder. Ordinary addParticle lets the engine apply distance and
particle preferences. Compare Minimal and All during concurrent events,
including the Iris fallback. Distant particles may be culled by vanilla.

