# QA: no crater after a blast (26.4)

Bug seen in game (2026-12-13, 26.4 port): blasts show their visuals but leave no crater.

Cause: the crater floor was a fixed y=-59 in the overworld, above superflat ground (-63..-61), so big blasts on a
superflat world carved nothing (small ones still broke blocks through vanilla). Not 26.4-specific. Fix: floor = world minY + 1.
Checked on a 26.4 dedicated server: superflat and normal terrain both get a crater.

## Steps
1. Creative world, flat area. (Optional, more detail: start the game with the env var `REALISTIC_TNT_DEBUG=1`, then the log gets `carve ... dug=` lines.)
2. `/tnt 1` at a block 20 away (small blast, vanilla path).
3. `/tnt 10000` at a block 80 away (big blast, carved by the mod over a few seconds).
4. Drop one bomb (e.g. Trocano block + flint and steel).
5. Save `logs/latest.log`.

## Pass
- Step 2 leaves a small vanilla-like hole; steps 3 and 4 leave a round crater with rim.
- `latest.log` has no exception after `/tnt` (look for `realistic_tnt`, `Exception`, `carve`).
