package dev.realistictnt.client.holo

import dev.realistictnt.LodTilePayload
import dev.realistictnt.LodTileRequestPayload
import dev.realistictnt.core.LodMath
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking

/**
 * Coarse terrain tiles from the server ([dev.realistictnt.LodMap]) that fill the unexplored parts of
 * the notebook map. Kept for the game session in one dimension, cleared on disconnect.
 */
object LodMapClient {
	/** New tile requests per call (called once a tick while the map is open). */
	private const val REQUESTS_PER_TICK = 4

	/** Ticks before a tile that never arrived is asked for again (the server drops requests when busy). */
	private const val RETRY_TICKS = 100L
	private const val MAX_TILES = 4096

	private var dimension = ""
	private val tiles = object : LinkedHashMap<Long, ByteArray>(256, 0.75f, true) {
		override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, ByteArray>): Boolean = size > MAX_TILES
	}
	private val asked = HashMap<Long, Long>()

	/** Bumped when a tile arrives, so the map knows to redraw. */
	var revision = 0L
		private set

	fun onPayload(p: LodTilePayload) {
		if (p.dimension != dimension || p.step !in LodMath.STEPS) return
		val k = LodMath.key(p.step, p.tx, p.tz)
		tiles[k] = p.colors
		asked.remove(k)
		revision++
	}

	/** Packed map colour at block (x, z) from the tile set for [step], or 0 when not loaded yet. */
	fun colorAt(x: Int, z: Int, step: Int): Int {
		val span = LodMath.span(step)
		val tx = Math.floorDiv(x, span)
		val tz = Math.floorDiv(z, span)
		val t = tiles[LodMath.key(step, tx, tz)] ?: return 0
		val col = (x - tx * span) / step
		val row = (z - tz * span) / step
		return t[row * LodMath.TILE + col].toInt() and 0xFF
	}

	/** Asks for the missing tiles of a view, nearest the centre first, a few per tick. */
	fun request(dim: String, centerX: Double, centerZ: Double, halfSpan: Double, step: Int, tick: Long) {
		if (dim != dimension) clear(dim)
		if (!ClientPlayNetworking.canSend(LodTileRequestPayload.TYPE)) return
		val t0x = LodMath.tileOf(centerX - halfSpan, step)
		val t1x = LodMath.tileOf(centerX + halfSpan, step)
		val t0z = LodMath.tileOf(centerZ - halfSpan, step)
		val t1z = LodMath.tileOf(centerZ + halfSpan, step)
		val ctx = LodMath.tileOf(centerX, step)
		val ctz = LodMath.tileOf(centerZ, step)
		val missing = ArrayList<Pair<Int, Int>>()
		for (tz in t0z..t1z) for (tx in t0x..t1x) {
			val k = LodMath.key(step, tx, tz)
			if (k in tiles) continue
			val at = asked[k]
			if (at != null && tick - at < RETRY_TICKS) continue
			missing += tx to tz
		}
		missing.sortBy { (tx, tz) -> (tx - ctx) * (tx - ctx) + (tz - ctz) * (tz - ctz) }
		for ((tx, tz) in missing.take(REQUESTS_PER_TICK)) {
			asked[LodMath.key(step, tx, tz)] = tick
			ClientPlayNetworking.send(LodTileRequestPayload(dimension, step, tx, tz))
		}
	}

	fun clear(dim: String = "") {
		dimension = dim
		tiles.clear()
		asked.clear()
		revision++
	}
}
