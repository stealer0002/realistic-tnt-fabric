# Late terrain map responses after a world switch

In the original LodMap.kt:126–133, a job queued for one world can populate the tile
cache after onServerStopping clears it. The cache key has a dimension but no world
seed. A player who changes dimension can also receive an outdated response.

Queue many map tiles, leave the world while sampling is in flight, then open a
different seed and request the same region. Also change dimension during a request.
Use a generation counter under the cache lock and recheck player, level and item
on the server thread before sending. Accept when the next world receives only
its own terrain and no delayed packet reaches another dimension. Live QA pending.
