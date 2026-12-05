package dev.realistictnt.core

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/**
 * Explored-map memory for the Tactical Notebook: for each chunk the player has had loaded, the
 * vanilla map colour byte (MapColor packed id, 0 = nothing) of the top block of each of its 16 x 16
 * columns, indexed [z * 16 + x]. Least recently used chunks are dropped past [maxChunks].
 *
 * shortcut: 32768 chunks (about 8 MB, a 2.9 km square), upgrade to region files on disk if players
 * need whole-world maps.
 */
class ExploredMapCache(val maxChunks: Int = DEFAULT_MAX_CHUNKS) {
	private val chunks = object : LinkedHashMap<Long, ByteArray>(256, 0.75f, true) {
		override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, ByteArray>): Boolean = size > maxChunks
	}

	val size: Int get() = chunks.size

	/** Bumped on every change, so a view can tell when to redraw. */
	var revision: Long = 0L
		private set

	fun put(chunkX: Int, chunkZ: Int, colors: ByteArray) {
		require(colors.size == CHUNK_BYTES) { "need $CHUNK_BYTES colours, got ${colors.size}" }
		val k = key(chunkX, chunkZ)
		if (chunks[k]?.contentEquals(colors) == true) return
		chunks[k] = colors.copyOf()
		revision++
	}

	/** Colours of a chunk, or null when it was never explored. Counts as a use for the LRU order. */
	fun get(chunkX: Int, chunkZ: Int): ByteArray? = chunks[key(chunkX, chunkZ)]

	/** Colour byte of block column (x, z), or 0 when its chunk was never explored. */
	fun colorAt(x: Int, z: Int): Byte {
		val c = get(x shr 4, z shr 4) ?: return 0
		return c[(z and 15) * 16 + (x and 15)]
	}

	fun clear() {
		chunks.clear()
		revision++
	}

	/** Writes the cache, oldest first so the LRU order survives a reload. */
	fun encode(out: OutputStream) {
		val gzip = GZIPOutputStream(out)
		val data = DataOutputStream(gzip)
		data.writeInt(MAGIC)
		data.writeInt(VERSION)
		data.writeInt(chunks.size)
		for ((k, colors) in chunks) {
			data.writeLong(k)
			data.write(colors)
		}
		data.flush()
		gzip.finish()
	}

	companion object {
		const val CHUNK_BYTES: Int = 256
		const val DEFAULT_MAX_CHUNKS: Int = 32768
		private const val MAGIC: Int = 0x52544D50 // "RTMP"
		private const val VERSION: Int = 1

		fun key(chunkX: Int, chunkZ: Int): Long =
			(chunkX.toLong() and 0xFFFFFFFFL) or ((chunkZ.toLong() and 0xFFFFFFFFL) shl 32)

		/** Reads a cache written by [encode]. A missing, truncated or foreign file gives an empty cache. */
		fun decode(input: InputStream, maxChunks: Int = DEFAULT_MAX_CHUNKS): ExploredMapCache {
			val cache = ExploredMapCache(maxChunks)
			try {
				val data = DataInputStream(GZIPInputStream(input))
				if (data.readInt() != MAGIC || data.readInt() != VERSION) return cache
				val count = data.readInt()
				if (count !in 0..DEFAULT_MAX_CHUNKS) return cache
				repeat(count) {
					val k = data.readLong()
					val colors = ByteArray(CHUNK_BYTES)
					data.readFully(colors)
					cache.chunks[k] = colors
				}
				// Read through the gzip trailer so truncated files and checksum errors are rejected.
				if (data.read() != -1) cache.chunks.clear()
			} catch (_: Exception) {
				cache.chunks.clear()
			}
			cache.revision++
			return cache
		}
	}
}
