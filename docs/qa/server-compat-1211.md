# Fabric 1.21.1 server compatibility

## Valued TNT and vanilla data

The fire block registers vanilla TNT explicitly. Copying its block properties
does not copy the registry entry. Register each tier through Fabric's
`FlammableBlockRegistry` with vanilla burn and spread values (15 and 100).
`SystemsTest.valuedFireProperties` checks every registered tier.

Minecraft 1.21.1 serializes the primed entity's `block_state` independently
of the Fabric attachment. Previously a missing attachment reduced a restored
valued entity to vanilla worth. Keep a valid attachment first, fall back to
the saved block type, and leave other mods' entity types alone.
`SystemsTest.valuedTnt` removes the attachment, saves and reloads the primed
entity, then verifies that two x2 blocks produce a single wave of mass four.

## Pending work after a restart

CompoundTag getters supply zero for missing or mistyped coordinates. A
truncated entry could therefore move pending work to a different location.
An invalid ring cursor could also stall the queue. Skip malformed records
individually, cap the debris budget, and validate each chunk's 256-bit mask
before decoding. `SystemsTest.damagedQueue` mixes damaged records and a valid
neighbor. `SystemsTest.pendingChunks` covers valid negative chunk coordinates
and idempotent replay.

## Assembly table inventory

The old fixed distance check ignored the player's interaction range and
could query blocks in unloaded chunks. Use vanilla eye-to-block interaction
distance with the server's one-block allowance and query loaded chunks only.
Reject spectators, dead players and positions outside the world border.
`SystemsTest.assembly` checks a request beyond normal reach before crafting
within range using the same ingredients.

The previous overflow path used a block drop, which can be suppressed by
`doTileDrops`. Use `Inventory.placeItemBackInInventory` to let vanilla return
the result or drop it as a player item. For a live multiplayer check, fill
every main inventory slot, keep the single detonator in the offhand and use
ingredient stacks larger than the recipe. With tile drops disabled, verify
that exactly one output appears and the correct materials are consumed.
