# Flight log, shared marks and photo cleanup

1. Start the [dedicated setup](drones.md). Put Pilot and Observer on the same vanilla scoreboard team. Set wind to zero for an exact hover and give Pilot a notebook.
2. Name a Cartographer on an anvil, dye it and fly 20 blocks. Press M, then J. Check that only J adds a pin for Observer. Remove Observer from the team and repeat at another location.
3. Press N while looking at a landmark. Change the scene and press N again after two seconds. Press V, open the map with K and click the pin. Hover over a coloured mark and open Photos. Return with the arrow.
4. Take a third photo. Repeat the gallery check, then disconnect while the gallery contains previews. Inspect the client log for `Failed to close texture`, `Rendersystem called from wrong thread` and `drone_photo`. Older builds attempted to release the two previews on Netty.
5. Rejoin and fly past radio range. Find the last signal on the map. Change dimension and check for stale markers.

Pass when only teammates get shared marks, the pin selects the exact recorded block, and the map shows the dotted flight path. The two most recent previews show their X/Z, older originals remain in screenshots with XYZ filenames, and no photograph is sent to Observer. Require clean preview shutdown and no markers carried into another level.
