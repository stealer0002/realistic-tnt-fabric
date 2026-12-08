package dev.realistictnt

import dev.realistictnt.core.LodMath
import dev.realistictnt.core.StrikeTargeting
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking
import net.minecraft.core.QuartPos
import net.minecraft.network.RegistryFriendlyByteBuf
import net.minecraft.network.codec.StreamCodec
import net.minecraft.network.protocol.common.custom.CustomPacketPayload
import net.minecraft.resources.Identifier
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.tags.BiomeTags
import net.minecraft.world.level.levelgen.Heightmap
import net.minecraft.world.level.material.MapColor
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/** Notebook asks for one coarse terrain tile. */
data class LodTileRequestPayload(val dimension: String, val step: Int, val tx: Int, val tz: Int) : CustomPacketPayload {
	override fun type(): CustomPacketPayload.Type<LodTileRequestPayload> = TYPE

	companion object {
		val TYPE: CustomPacketPayload.Type<LodTileRequestPayload> =
			CustomPacketPayload.Type(Identifier.fromNamespaceAndPath(RealisticTnt.MOD_ID, "lod_tile_request"))

		val CODEC: StreamCodec<RegistryFriendlyByteBuf, LodTileRequestPayload> = StreamCodec.of(
			{ buf, p ->
				buf.writeUtf(p.dimension)
				buf.writeVarInt(p.step)
				buf.writeInt(p.tx)
				buf.writeInt(p.tz)
			},
			{ buf -> LodTileRequestPayload(buf.readUtf(128), buf.readVarInt(), buf.readInt(), buf.readInt()) },
		)
	}
}

/** One coarse terrain tile: [LodMath.TILE] squared map colour bytes (MapColor packed ids), row by row. */
class LodTilePayload(val dimension: String, val step: Int, val tx: Int, val tz: Int, val colors: ByteArray) : CustomPacketPayload {
	override fun type(): CustomPacketPayload.Type<LodTilePayload> = TYPE

	companion object {
		private const val BYTES = LodMath.TILE * LodMath.TILE

		val TYPE: CustomPacketPayload.Type<LodTilePayload> =
			CustomPacketPayload.Type(Identifier.fromNamespaceAndPath(RealisticTnt.MOD_ID, "lod_tile"))

		val CODEC: StreamCodec<RegistryFriendlyByteBuf, LodTilePayload> = StreamCodec.of(
			{ buf, p ->
				buf.writeUtf(p.dimension)
				buf.writeVarInt(p.step)
				buf.writeInt(p.tx)
				buf.writeInt(p.tz)
				buf.writeBytes(p.colors, 0, BYTES)
			},
			{ buf ->
				val dim = buf.readUtf(128)
				val step = buf.readVarInt()
				val tx = buf.readInt()
				val tz = buf.readInt()
				val colors = ByteArray(BYTES)
				buf.readBytes(colors)
				LodTilePayload(dim, step, tx, tz, colors)
			},
		)
	}
}

/**
 * Serves coarse terrain tiles for the notebook map from the world generator's noise, on one
 * background thread, so the player can pick targets kilometres away without any chunk being
 * generated or loaded.
 *
 * shortcut: shows generated terrain only (no builds, trees or craters); the explored map covers what
 * the player has seen. Upgrade to reading saved chunks' heightmaps if that gap matters.
 */
object LodMap {
	/** Tiles a player may have queued at once; extra requests are dropped (the client asks again later). */
	private const val MAX_PENDING = 24
	private const val CACHE_TILES = 2048

	private val worker = Executors.newSingleThreadExecutor { r ->
		Thread(r, "RealisticTNT LOD map").apply {
			isDaemon = true
			priority = Thread.MIN_PRIORITY
		}
	}
	private val pending = ConcurrentHashMap<UUID, AtomicInteger>()
	private val cache = object : LinkedHashMap<String, ByteArray>(256, 0.75f, true) {
		override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ByteArray>): Boolean = size > CACHE_TILES
	}

	fun init() {
		PayloadTypeRegistry.serverboundPlay().register(LodTileRequestPayload.TYPE, LodTileRequestPayload.CODEC)
		PayloadTypeRegistry.clientboundPlay().register(LodTilePayload.TYPE, LodTilePayload.CODEC)
		ServerPlayNetworking.registerGlobalReceiver(LodTileRequestPayload.TYPE) { payload, context ->
			context.server().execute { request(context.player(), payload) }
		}
	}

	private fun request(player: ServerPlayer, p: LodTileRequestPayload) {
		val level = player.level()
		if (p.dimension != WorldOps.dimensionId(level) || p.step !in LodMath.STEPS) return
		// Nether-like dimensions have a roof, so the noise height says nothing useful about the surface.
		if (level.dimensionType().hasCeiling()) return
		val span = LodMath.span(p.step).toDouble()
		val cx = (p.tx + 0.5) * span
		val cz = (p.tz + 0.5) * span
		if (!StrikeTargeting.coordsValid(cx, cz) || !level.worldBorder.isWithinBounds(cx, cz)) return
		ModNetworking.resolveRemoteStack(player, false) ?: return
		val key = "${p.dimension}|${p.step}|${p.tx}|${p.tz}"
		synchronized(cache) { cache[key] }?.let {
			ServerPlayNetworking.send(player, LodTilePayload(p.dimension, p.step, p.tx, p.tz, it))
			return
		}
		val count = pending.computeIfAbsent(player.uuid) { AtomicInteger() }
		if (count.incrementAndGet() > MAX_PENDING) {
			count.decrementAndGet()
			return
		}
		val server = level.server
		val uuid = player.uuid
		worker.execute {
			try {
				val colors = sample(level, p.step, p.tx, p.tz)
				synchronized(cache) { cache[key] = colors }
				server.execute {
					val target = server.playerList.getPlayer(uuid) ?: return@execute
					ServerPlayNetworking.send(target, LodTilePayload(p.dimension, p.step, p.tx, p.tz, colors))
				}
			} catch (e: Exception) {
				RealisticTnt.LOGGER.warn("LOD tile ${p.tx},${p.tz} failed: ${e.message}")
			} finally {
				count.decrementAndGet()
			}
		}
	}

	/** Runs on the worker: worldgen noise sampling is thread-safe, vanilla runs it off-thread too. */
	private fun sample(level: ServerLevel, step: Int, tx: Int, tz: Int): ByteArray {
		val gen = level.chunkSource.generator
		val rs = level.chunkSource.randomState()
		val sea = gen.seaLevel
		val n = LodMath.TILE
		val x0 = tx * LodMath.span(step)
		val z0 = tz * LodMath.span(step)
		// One extra row to the north for the slope shading of the first row.
		val heights = IntArray(n * (n + 1))
		for (row in 0..n) for (col in 0 until n) {
			heights[row * n + col] = gen.getBaseHeight(x0 + col * step, z0 + (row - 1) * step, Heightmap.Types.WORLD_SURFACE_WG, level, rs)
		}
		val out = ByteArray(n * n)
		for (row in 0 until n) for (col in 0 until n) {
			val x = x0 + col * step
			val z = z0 + row * step
			val h = heights[(row + 1) * n + col]
			val biome = gen.biomeSource.getNoiseBiome(QuartPos.fromBlock(x), QuartPos.fromBlock(h), QuartPos.fromBlock(z), rs.sampler())
			val (color, shade) = when {
				h < sea || biome.`is`(BiomeTags.IS_OCEAN) || biome.`is`(BiomeTags.IS_RIVER) ->
					MapColor.WATER to LodMath.waterShade(sea - h)
				biome.`is`(BiomeTags.IS_BADLANDS) -> MapColor.COLOR_ORANGE to LodMath.shade(h, heights[row * n + col])
				biome.`is`(BiomeTags.IS_BEACH) -> MapColor.SAND to 1
				h > sea + 110 || biome.`is`(BiomeTags.SPAWNS_SNOW_FOXES) -> MapColor.SNOW to LodMath.shade(h, heights[row * n + col])
				biome.`is`(BiomeTags.SNOW_GOLEM_MELTS) && !biome.`is`(BiomeTags.IS_SAVANNA) -> MapColor.SAND to LodMath.shade(h, heights[row * n + col])
				biome.`is`(BiomeTags.IS_FOREST) || biome.`is`(BiomeTags.IS_TAIGA) || biome.`is`(BiomeTags.IS_JUNGLE) ->
					MapColor.PLANT to LodMath.shade(h, heights[row * n + col])
				else -> MapColor.GRASS to LodMath.shade(h, heights[row * n + col])
			}
			out[row * n + col] = (color.id * 4 + shade).toByte()
		}
		return out
	}

	fun onServerStopping() {
		synchronized(cache) { cache.clear() }
		pending.clear()
	}
}
