# QA: simultaneous blasts (depth + shock pushing other clouds)

Bug seen in game (2026-12-12): a MOAB and a Trocano set off side by side. When the Trocano's smoke moved in front
on screen, the MOAB mushroom (behind it) was drawn over the smoke.

Cause: `shockwave.fsh` composited the blasts in slot order, not back to front.
Fix: per pixel, the blasts are sorted by how far their column sits along the view ray and drawn far to near.
Also: a blast's shock now pushes the clouds of the other blasts outward (`CloudPushMath.pushStep`, client drift).

## Setup
- Flat creative world, clear weather, noon (`/time set noon`, `/weather clear`).
- Test once without a shaderpack, once with Iris + Complementary, once with Iris + Bliss.

## Steps
1. Place a `realistic_tnt:moab` block and, 40 blocks to its side, a `realistic_tnt:trocano` block.
2. Stand ~150 blocks away so the **Trocano is nearer** to you and the MOAB is behind it, a little to one side.
3. Light both (flint and steel / redstone on both at once).
4. Watch until both clouds rise. Take a screenshot when the Trocano smoke overlaps the MOAB mushroom.
5. Walk around to the opposite side (MOAB now nearer) and repeat.

## Pass
- Step 4: the nearer smoke covers the farther mushroom where they overlap. No "cut-out" of the far cloud over the near one.
- Step 5: same, the other way round.
- The smaller cloud visibly leans/drifts away from the bigger blast when its shock passes it.
- No black pixels, no flicker between the two orders as the camera turns.

## Automated part
`CloudPushMathTest.shockPassingANeighbourShovesItsCloudByTheFullPush` checks the push math. The GLSL sort is
not compiled by CI: this in-game run is the check.

## Merge check (added with the joint march)
- Where the two mushrooms touch, the smoke must blend into one mass (no hard edge where one cloud is pasted over the
  other). Look at the seam from the side and from below.
- FPS with both clouds on screen should stay close to one cloud alone (only overlapping pixels march both).
