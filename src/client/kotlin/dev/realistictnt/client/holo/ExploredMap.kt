package dev.realistictnt.client.holo

import dev.realistictnt.RealisticTnt
import dev.realistictnt.client.ClientPerfProfiler
import dev.realistictnt.core.ExploredMapCache
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.BlockPos
import net.minecraft.world.level.chunk.LevelChunk
import net.minecraft.world.level.chunk.status.ChunkStatus
import net.minecraft.world.level.levelgen.Heightmap
import net.minecraft.world.level.material.MapColor
import net.minecraft.world.level.storage.LevelResource
import java.nio.file.Files
import java.nio.file.Path

/**
 * Client-side explored-map memory behind the notebook map. Every chunk the client loads or unloads is
 * sampled into an [ExploredMapCache] (top block colour per column, vanilla map shading), one cache per
 * world and dimension, saved under <game dir>/realistic_tnt/map_cache/<world>/<dimension>.bin.
 * Sampling on unload keeps craters and other changes made while the chunk was loaded.
 */
object ExploredMap {
	private const val MAX_CHUNKS_PER_TICK = 8

	var cache: ExploredMapCache = ExploredMapCache()
		private set
	private var file: Path? = null
	private var savedRevision: Long = 0L
	private var lastLevel: ClientLevel? = null

	private val scratchHeights = IntArray(ExploredMapCache.CHUNK_BYTES)
	private val scratchColors = ByteArray(ExploredMapCache.CHUNK_BYTES)
	private val pendingChunks = ArrayDeque<Long>()
	private val pendingSet = HashSet<Long>()
	private var pendingLevel: ClientLevel? = null

	/** World + dimension of the open cache, e.g. "New_World/minecraft_overworld". */
	val key: String get() = file?.let { "${it.parent.fileName}/${it.fileName}" } ?: ""

	/** The cache for [level], switching (and saving the previous one) when the world or dimension changed. */
	fun forLevel(level: ClientLevel): ExploredMapCache {
		// Resolved once per level, so a teardown order (server cleared before level) cannot switch files.
		if (level === lastLevel) return cache
		lastLevel = level
		val next = fileFor(level)
		if (next != file) {
			save()
			file = next
			cache = load(next)
			savedRevision = cache.revision
		}
		return cache
	}

	fun disconnect() {
		clearPending()
		save()
		lastLevel = null
		file = null
		cache = ExploredMapCache()
	}

	fun onLevelChange() {
		clearPending()
	}

	fun onChunkLoad(level: ClientLevel, chunk: LevelChunk) {
		if (level !== Minecraft.getInstance().level) return
		enqueueChunk(level, chunk.pos.x, chunk.pos.z)
	}

	fun onChunkUnload(level: ClientLevel, chunk: LevelChunk) {
		val t0 = System.nanoTime()
		try {
			val k = ExploredMapCache.key(chunk.pos.x, chunk.pos.z)
			pendingSet.remove(k)
			sample(level, chunk)
		} finally {
			ClientPerfProfiler.recordExploredMapNs(System.nanoTime() - t0)
		}
	}

	/** Re-samples the loaded chunks within [radius] chunks of the player, so recent changes show. */
	fun refreshAround(level: ClientLevel, chunkX: Int, chunkZ: Int, radius: Int) {
		if (level !== Minecraft.getInstance().level) return
		val t0 = System.nanoTime()
		try {
			if (radius <= 0) {
				val chunk = level.chunkSource.getChunk(chunkX, chunkZ, ChunkStatus.FULL, false)
				if (chunk != null) sample(level, chunk)
				return
			}
			for (dx in -radius..radius) {
				for (dz in -radius..radius) {
					enqueueChunk(level, chunkX + dx, chunkZ + dz)
				}
			}
			drainQueue(level, MAX_CHUNKS_PER_TICK)
		} finally {
			ClientPerfProfiler.recordExploredMapNs(System.nanoTime() - t0)
		}
	}

	/** Drains up to [MAX_CHUNKS_PER_TICK] queued chunk-map samples so mass chunk loads never stall frames. */
	fun onClientTick(client: Minecraft) {
		val level = client.level ?: return
		if (pendingChunks.isEmpty()) return
		if (pendingLevel !== level) {
			clearPending()
			return
		}
		val t0 = System.nanoTime()
		try {
			drainQueue(level, MAX_CHUNKS_PER_TICK)
		} finally {
			ClientPerfProfiler.recordExploredMapNs(System.nanoTime() - t0)
		}
	}

	private fun enqueueChunk(level: ClientLevel, chunkX: Int, chunkZ: Int) {
		if (pendingLevel !== level) {
			clearPending()
			pendingLevel = level
		}
		val k = ExploredMapCache.key(chunkX, chunkZ)
		if (pendingSet.add(k)) {
			pendingChunks.addLast(k)
		}
	}

	private fun drainQueue(level: ClientLevel, budget: Int) {
		var processed = 0
		while (processed < budget && pendingChunks.isNotEmpty()) {
			val k = pendingChunks.removeFirst()
			if (!pendingSet.remove(k)) continue
			val cx = (k and 0xFFFFFFFFL).toInt()
			val cz = (k ushr 32).toInt()
			val chunk = level.chunkSource.getChunk(cx, cz, ChunkStatus.FULL, false)
			if (chunk != null) {
				sample(level, chunk)
				processed++
			}
		}
	}

	private fun clearPending() {
		pendingChunks.clear()
		pendingSet.clear()
		pendingLevel = null
	}

	private fun sample(level: ClientLevel, chunk: LevelChunk) {
		// Chunks of a level being left unload after the switch; sampling them would flip caches back and forth.
		if (level !== Minecraft.getInstance().level) return
		val target = forLevel(level)
		val baseX = chunk.pos.minBlockX
		val baseZ = chunk.pos.minBlockZ
		val heights = scratchHeights
		val colors = scratchColors
		colors.fill(0)
		val pos = BlockPos.MutableBlockPos()

		for (z in 0 until 16) {
			for (x in 0 until 16) {
				val i = z * 16 + x
				val y = chunk.getHeight(Heightmap.Types.WORLD_SURFACE, x, z)
				heights[i] = y
				if (y < level.minY) continue
				pos.set(baseX + x, y, baseZ + z)
				val color = chunk.getBlockState(pos).getMapColor(level, pos)
				if (color == MapColor.NONE) continue
				// Vanilla map shading: brighter where the ground rises toward the south, darker where it falls.
				val north = if (z > 0) heights[i - 16] else y
				val brightness = when {
					y > north -> MapColor.Brightness.HIGH
					y < north -> MapColor.Brightness.LOW
					else -> MapColor.Brightness.NORMAL
				}
				colors[i] = color.getPackedId(brightness)
			}
		}
		target.put(chunk.pos.x, chunk.pos.z, colors)
	}

	/** Writes the current cache if it changed since the last save. Called on disconnect, level change and exit. */
	fun save() {
		val path = file ?: return
		if (cache.revision == savedRevision) return
		try {
			Files.createDirectories(path.parent)
			val tmp = path.resolveSibling(path.fileName.toString() + ".tmp")
			Files.newOutputStream(tmp).use { cache.encode(it) }
			Files.move(tmp, path, java.nio.file.StandardCopyOption.REPLACE_EXISTING)
			savedRevision = cache.revision
		} catch (e: Exception) {
			RealisticTnt.LOGGER.warn("Could not save the notebook map to $path: ${e.message}")
		}
	}

	private fun load(path: Path): ExploredMapCache {
		if (!Files.isRegularFile(path)) return ExploredMapCache()
		return try {
			Files.newInputStream(path).use { ExploredMapCache.decode(it) }
		} catch (e: Exception) {
			ExploredMapCache()
		}
	}

	private fun fileFor(level: ClientLevel): Path {
		val mc = Minecraft.getInstance()
		val world = mc.singleplayerServer
			?.getWorldPath(LevelResource.ROOT)?.toAbsolutePath()?.normalize()?.fileName?.toString()
			?.let { "save:$it" }
			?: mc.currentServer?.ip?.let { "server:$it" }
			?: "unknown"
		val dim = level.dimension().identifier().toString()
		return mc.gameDirectory.toPath()
			.resolve("realistic_tnt").resolve("map_cache")
			.resolve(clean(world)).resolve(clean(dim) + ".bin")
	}

	private fun clean(s: String): String = java.util.HexFormat.of().formatHex(
		java.security.MessageDigest.getInstance("SHA-256").digest(s.toByteArray(Charsets.UTF_8))
	)
}
