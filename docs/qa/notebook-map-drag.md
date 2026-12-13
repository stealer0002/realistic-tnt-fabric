# QA: notebook map click and drag (26.4)

Bug seen in game (2026-12-13, 26.4 port): in the Tactical Notebook, dragging the map does nothing.

Cause: 26.4 removed `MouseHandler.isLeftPressed`. The port read `keyAttack.isDown` instead, but
`HoloPanelController.onStartTick` clears `keyAttack` every tick (so a panel click doesn't also swing),
so the "button held" flag was only true for one tick and every drag ended at once.
Fix: `isLeftHeld` asks SDL for the real left button state (`SDL_GetMouseState(null, null)`, bit 0 — zero per-tick buffer allocation; `HoloPanelController.kt:160-163`, commits `2a86091`, `746490e`).

## Steps
1. Creative world, give yourself the Tactical Notebook and open it (right click).
2. Point at the map, hold left click and move the mouse for ~2 s.
3. Release. Then click once on the map without moving.
4. Press `+` / `-` and drag again.

## Pass
- Step 2: the map pans while the button is held and stops when released.
- Step 3: a plain click picks a target (marker moves), it does not pan.
- Step 4: drag still works after zooming. No swing/attack animation while clicking the panel.
