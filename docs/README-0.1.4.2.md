![Two blasts side by side: before 0.1.4.2 a hard seam cut the clouds, now they merge into one](https://raw.githubusercontent.com/stealer0002/realistic-tnt-fabric/master/docs/media/0.1.4.2/twin_blasts_before_after.png)

# Realistic TNT 0.1.4.2: Shaderpack & Stability Update

Realistic TNT `0.1.4.2` is a fix release on top of `0.1.4.1` for **Fabric**, **Minecraft 26.3** and **Java 25**. Same dependencies as `0.1.4.1` (`fabric-loader >= 0.20.1`, `fabric-api 0.167.0+26.3`, `fabric-language-kotlin 1.14.2+kotlin.2.4.21`; Mod Menu optional).

The theme: it now plays well with **Iris shaderpacks** (Complementary, Bliss, Solas) and with **performance mods** (C2ME, Lithium, ScalableLux, FerriteCore). Most of these bugs were found by running the mod for real on a dedicated server and a shaderpack client, not by reading code. Saves from 0.1.4.1 load as they are.

![32 fixes in 0.1.4.2, by area](https://raw.githubusercontent.com/stealer0002/realistic-tnt-fabric/master/docs/media/0.1.4.2/fixes_by_area.png)

## Shaderpacks and visuals

- **Simultaneous blasts now have depth.** Two blasts side by side were drawn in spawn order, so a cloud far behind could paint over the smoke in front. Each pixel now draws the blasts back to front.
- **Nearby clouds merge.** Blasts close to each other become one group: their mushroom clouds are marched as one volume and their dust and rings blend, with no hard seam where they meet.
- **The shock pushes other clouds.** A blast's shockwave now shoves the drifting clouds of other blasts as it passes, on top of the wind.
- **Smoke no longer shows through mountains.** Terrain farther than about 400 blocks counted as sky, so mushroom clouds and dust were drawn over far hills.
- **Shockwave effects no longer die with Complementary or Bliss.** A null sky colour on the first blast frame turned the post-processing off for the whole session. It falls back to a plain sky colour now.
- **NaN guards in the shader.** A bad frame falls back to the plain image instead of a broken one (defensive fix for rare black-screen reports).
- **Pack clouds react to blasts on Iris 1.12.** The uniforms that let shaderpack clouds feel the blast were never registered on Iris 1.12.
- **No more split gbuffer pass with a shaderpack on.** The mod used to copy depth in the middle of Iris' world pass; with a pack it now uses Iris' own depth.
- **Mushroom clouds follow the pack's sun tilt** (`sunPathRotation`), so they are lit from the right side.
- **Holo panels keep their background with shaderpacks** (notebook, assembly table), even with sky behind them.
- **Nuclear winter sky clears properly after the Nether or the End.** A winter that ended while you were in another dimension stayed dark until relog.

## Lighting, chunks and performance mods

- **Black blocks after a blast are gone.** Big craters could stay pitch black. Sky light now reaches the crater floor.
- **Wrong light is no longer saved with the world.** A blasted chunk that unloaded before its relight ran is relit from scratch the next time it loads.
- **Ghost light.** Torches, lanterns and glowstone destroyed by a blast no longer keep lighting the empty air.
- **No more "Async chunk modification" with C2ME.** The relight touched chunk state from the light thread. Tested with Lithium, C2ME, ScalableLux and FerriteCore: 0 warnings (was 6 on the server and 191 on the client).

![C2ME warnings in QA: 197 before the fix, 0 after](https://raw.githubusercontent.com/stealer0002/realistic-tnt-fabric/master/docs/media/0.1.4.2/c2me_warnings.png)

## Explosions

- **Chests spill their items.** Chests, barrels and furnaces caught in a crater or the shock dropped nothing; their contents now spill like a vanilla explosion.
- **Spectators are left alone,** and creative players who are flying are not thrown by the shock (they still get the screen shake).
- **A TNT chain can't cut a nuke short.** With the 24-blast cap full, the oldest small blast goes first, never a big one still sweeping its shock.
- **`/tnt` past the world border** now says "outside the world border".

## Fallout

- **Armor stands** no longer take radiation, break or mutate.
- **Mutation keeps name tags.** A named pet that mutates keeps its name.
- **Turning FALLOUT off in the config** now pauses fallout that was already in the world (it stays saved).

## Notebook, detonator and strikes

- **The detonator respects `tntExplodes`.** With TNT disabled on the server it refuses, like the notebook strike already did.
- **Detonator links outside the world border** are skipped instead of loading far chunks.
- **Quit-to-title no longer breaks the notebook.** After reopening a world in singleplayer/LAN, the fallout map and target preload kept refusing, and LAN guests saw "Next strike in ~3600s".
- **The map marks a strike only after the server launches it,** so refused strikes don't show up.
- **Strike checks your bombs before loading the target chunk.**
- **Bomb Assembly Table:** three recipe columns, so the Mk 16 and Tactical Notebook cards fit and can be clicked.
- **Notebook Cooldown row removed;** the server's `STRIKE_COOLDOWN_SECS` already spaces strikes.

## Client and models

- **Camera shake follows vanilla's Distortion Effects slider,** so motion-sensitive players can turn it off.
- **MOAB cradle** shows its name instead of a raw key.
- **Aircraft models fixed:** B-36 and Tu-16 tail fins no longer float, the Tu-16 fin star no longer repeats, and the Ju 87 and C-130 gaps and off-centre parts are closed.

## Known limits

- Grouped clouds cost about 20% FPS in the worst case (Bliss, side view, two big clouds). Single blasts cost the same as before.
- Craters that already went black in older versions stay dark until those chunks are rebuilt; new blasts are fixed.

## Credits

Original mod and Java/Fabric port by **stealer0002**, with help from **Gemini 4 Neon**. Air-raid siren "Thunderbolt in Fast Wail" by mordeby (Freesound #635164, CC0).
