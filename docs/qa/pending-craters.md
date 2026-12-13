# Unloaded columns were lost on restart

At 46865c2, src/port/kotlin/dev/realistictnt/port/Blasts.kt:31–45 stored
queued and deferred columns only in memory. Start a large crater near a
chunk boundary, save and stop before loading the far side. After reopening,
loading that chunk left the terrain and panes untouched.

Persist the active ring cursor, remaining columns and deferred bit sets in
dimension SavedData. On chunk load, enqueue only unclaimed columns on the
server thread. The round-trip GameTest checks a negative chunk and two
claims. Acceptance in a live world also requires an orderly restart during
a blast, then checking for no repeated rim, sound or glass pass.
