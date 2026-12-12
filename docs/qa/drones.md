# Camera drone QA

Use Minecraft 26.3, Fabric and Java 25. Install the same jar on both sides. Use a disposable flat world with cheats, clear weather, daytime and at least eight chunks of view and simulation distance. Add Mod Menu to test the config screen. For a development client use `./gradlew runClient`.

```mcfunction
/give @s realistic_tnt:drone
/give @s realistic_tnt:drone_controller
/give @s realistic_tnt:tactical_remote
/weather clear
```

## Placement and flight

1. In survival, right-click the top of a solid block with the drone. Expect a single parked drone and consumption of one item. A side face or obstructed space must not consume the item. Also check both recipes in the crafting table and the Realistic TNT creative tab.
2. Right-click the drone with the controller. Check that the camera is inside the drone, the hand and vanilla HUD disappear and no rotor blocks the camera. Look around with the mouse. Fly with WASD, Space and Shift. Turn through north (0°), east (90°) and south (180°). Fly into a wall and a ceiling. Check collisions and diagonal speed.
3. Verify the central crosshair, REC elapsed minutes and seconds, world Y altitude, speed in blocks/s, battery percentage, four signal bars and straight-line pilot distance. Hover with no input and watch the wind drift. Compare clear weather with a thunderstorm.
4. Try attack, use and pick block during flight. The pilot should do none of these. Esc must restore the original view without opening the pause menu. Repeat with V, inventory, switching away from the controller and custom bindings in Controls. The drone descends after release.
5. Reconnect to the same drone and check that charge carries over. Save and reopen the world. The drone should still have its charge and no pilot. Sneak and right-click to recover the drone. Redeploy it for a full charge.

## Range, weather and shock

1. In Mods → Realistic TNT → Config → Drones set range to 40, battery to 60 and noise to 1. Save and place a fresh drone. Start near ground level and fly straight away. Beyond 32 blocks expect fewer bars, grain and occasional block artifacts. Beyond 40 the camera returns and the drone lands. Retrieve it on foot.
2. Set battery to 20 and range to 96. On a fresh charge at 20 TPS expect roughly 20 seconds in clear weather. Repeat over open ground after `/weather rain` in a rainy biome. Expect about 10 seconds. Repeat under a broad roof for normal drain. At zero the drone lands and refuses to reconnect until recovered and redeployed.
3. Have another player trigger a small in-game TNT explosion near a hovering drone, with the pilot outside the blast. Check that the drone loses power and descends as the visible shock front reaches it. Repeat outside the shock radius and check that flight continues.
4. Disable drones. Placement and linking must fail, while a parked drone can still be picked up. Reset the section, save and reopen it. Check defaults of enabled, 180 seconds, 96 blocks and 0.5 noise.

## Notebook and video

1. Fly over a known landmark in explored terrain. Press M and note the displayed X/Z beneath the drone. Fly elsewhere, exit and open the Tactical Notebook with K. Look for a green drone symbol and the separate amber pin. Pan and zoom. Click the pin and verify the exact recorded coordinates. Marking alone must leave existing selections unchanged. A new mark replaces the old one. Changing dimension or disconnecting clears it.
2. Toggle H over lava and water. The white-hot palette should brighten warm colours. This is a colour effect with no thermal sensing through walls. Set noise to zero to remove interference. Exit and check the world has normal colour again.
3. Repeat with vanilla rendering, Sodium, then Iris with a compatible shaderpack enabled. Toggle the pack, resize, reload resources and check for shader errors, stale overlays and interference with existing shock and winter effects. Check both English and Brazilian Portuguese.

## Multiplayer and performance

1. Set the server range to 40 and the client range to 96. Two players try the same drone. Only one can fly. The observer sees the drone move and the pilot remain at the controls. The pilot can still take damage and die. Check that the observer cannot pick up an occupied drone.
2. Test death, disconnect, dimension transfer, losing the controller and unloading the entity. Each should release control. Rejoin and reconnect. Test a short simulation distance with a larger radio range. At the simulation boundary flight must end without loading distant terrain.
3. Repeat with Lithium and C2ME. Profile a minute of hovering and a minute of parked drones. Check for chunk thread errors, sustained ticket growth and recurring mod allocations. Compare with an idle world. The flight loop reuses wind and position buffers. Network updates and Minecraft movement still incur engine costs.
