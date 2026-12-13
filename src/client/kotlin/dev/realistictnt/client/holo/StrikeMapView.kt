package dev.realistictnt.client.holo

import com.mojang.blaze3d.platform.NativeImage
import dev.realistictnt.RealisticTnt
import dev.realistictnt.client.FalloutMapClient
import dev.realistictnt.core.FalloutMath
import dev.realistictnt.core.ExploredMapCache
import dev.realistictnt.core.LodMath
import dev.realistictnt.core.StrikePreview
import net.minecraft.client.Minecraft
import net.minecraft.client.renderer.texture.ExternalTextureProvider
import net.minecraft.client.renderer.texture.TextureResources
import net.minecraft.resources.Identifier
import net.minecraft.world.level.material.MapColor
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * Top-down map inside the notebook panel, drawn from [ExploredMap] in vanilla map colours. Left-drag
 * pans, a left click without dragging picks the target, +/- buttons zoom. Drawn into one shared
 * GPU texture that is redrawn only when the view or the explored data changes.
 */
class StrikeMapView(var centerX: Double, var centerZ: Double) {
	/** Index into [ZOOMS]: blocks per map texel. */
	var zoom: Int = 1
		private set

	private var pressX = 0f
	private var pressY = 0f
	private var pressCenterX = 0.0
	private var pressCenterZ = 0.0
	private var pressing = false
	private var dragged = false

	private var drawnCenterX = Double.NaN
	private var drawnCenterZ = Double.NaN
	private var drawnZoom = -1
	private var drawnCacheRef: ExploredMapCache? = null
	private var drawnRevision = -1L
	private var drawnTick = 0L
	private var drawnFallout = -1L
	private var drawnLod = -1L

	val blocksPerTexel: Int get() = ZOOMS[zoom]

	/** World blocks per panel pixel. */
	private val blocksPerPx: Double get() = blocksPerTexel * TEX.toDouble() / SIZE_PX

	fun zoomBy(dir: Int) {
		zoom = (zoom - dir).coerceIn(0, ZOOMS.size - 1)
	}

	/** World X/Z under panel pixel (px, py) of a map drawn at (x0, y0). */
	fun worldAt(x0: Int, y0: Int, px: Float, py: Float): Pair<Double, Double> =
		(centerX + (px - x0 - SIZE_PX / 2.0) * blocksPerPx) to (centerZ + (py - y0 - SIZE_PX / 2.0) * blocksPerPx)

	/** Panel pixel of world (x, z), or null when outside the map. */
	private fun pixelOf(x0: Int, y0: Int, wx: Double, wz: Double): Pair<Int, Int>? {
		val px = x0 + SIZE_PX / 2.0 + (wx - centerX) / blocksPerPx
		val py = y0 + SIZE_PX / 2.0 + (wz - centerZ) / blocksPerPx
		if (px < x0 || py < y0 || px >= x0 + SIZE_PX || py >= y0 + SIZE_PX) return null
		return px.roundToInt() to py.roundToInt()
	}

	/** Points the view at world (x, z). */
	fun centerOn(x: Double, z: Double) {
		centerX = x
		centerZ = z
	}

	/** True when panel pixel (px, py) is on a map drawn at (x0, y0). */
	fun contains(x0: Int, y0: Int, px: Float, py: Float): Boolean =
		px >= x0 && py >= y0 && px < x0 + SIZE_PX && py < y0 + SIZE_PX

	/** Zooms in as far as possible while a circle of [radius] blocks still fills at most 80 % of the map. */
	fun fitRadius(radius: Double) {
		zoom = ZOOMS.indices.firstOrNull { ZOOMS[it] * TEX.toDouble() >= radius * 2.5 } ?: ZOOMS.size - 1
	}

	/** The map was pressed with the left button at panel pixel (px, py). */
	fun press(px: Float, py: Float) {
		pressing = true
		dragged = false
		pressX = px
		pressY = py
		pressCenterX = centerX
		pressCenterZ = centerZ
	}

	/**
	 * Follows a drag. Returns the panel pixel of a click (press and release without dragging) once the
	 * button is released, else null.
	 */
	fun pointer(hit: HoloHit?, leftDown: Boolean): Pair<Float, Float>? {
		if (!pressing) return null
		if (hit != null) {
			val dx = hit.x - pressX
			val dy = hit.y - pressY
			if (abs(dx) > DRAG_PX || abs(dy) > DRAG_PX) dragged = true
			if (dragged) {
				centerX = pressCenterX - dx * blocksPerPx
				centerZ = pressCenterZ - dy * blocksPerPx
			}
		}
		if (leftDown) return null
		pressing = false
		return if (dragged) null else pressX to pressY
	}

	/** Draws the map at (x0, y0) with the player and [target] markers. */
	fun draw(ui: HoloUi, tick: Long, x0: Int, y0: Int, playerX: Double, playerZ: Double, target: Pair<Int, Int>?) {
		redraw(tick)
		ui.image(x0, y0, SIZE_PX, SIZE_PX, TEXTURE_ID)
		ui.frameRect(x0 - 1, y0 - 1, SIZE_PX + 2, SIZE_PX + 2, 1, HoloColors.CYAN_DIM)
		pixelOf(x0, y0, playerX, playerZ)?.let { (px, py) ->
			ui.fill(px - 2, py - 2, 5, 5, HoloColors.TEXT, HoloUi.Z_TEXT)
			ui.fill(px - 1, py - 1, 3, 3, HoloColors.CYAN, HoloUi.Z_TEXT + 0.05f)
		}
		drawPlume(ui, x0, y0)
		if (target != null) {
			pixelOf(x0, y0, target.first + 0.5, target.second + 0.5)?.let { (px, py) ->
				ui.fill(px - 5, py, 11, 1, HoloColors.RED, HoloUi.Z_TEXT)
				ui.fill(px, py - 5, 1, 11, HoloColors.RED, HoloUi.Z_TEXT)
				ui.frameRect(px - 3, py - 3, 7, 7, 1, HoloColors.RED, HoloUi.Z_TEXT)
			}
		}
	}

	/** Fallout puffs still in the air, as small violet markers, so the player sees where the cloud is heading. */
	private fun drawPlume(ui: HoloUi, x0: Int, y0: Int) {
		val puffs = FalloutMapClient.puffs
		var i = 0
		while (i + 2 < puffs.size) {
			pixelOf(x0, y0, puffs[i].toDouble(), puffs[i + 1].toDouble())?.let { (px, py) ->
				ui.fill(px - 1, py - 1, 3, 3, PUFF_COLOR, HoloUi.Z_TEXT)
			}
			i += 3
		}
	}

	/** Panel pixel of world (x, z) without clipping. */
	private fun rawPixel(x0: Int, y0: Int, wx: Double, wz: Double): Pair<Double, Double> =
		(x0 + SIZE_PX / 2.0 + (wx - centerX) / blocksPerPx) to (y0 + SIZE_PX / 2.0 + (wz - centerZ) / blocksPerPx)

	/**
	 * Damage rings around the target, dotted, clipped to the map. The windows ring is dashed so it
	 * reads as "glass only", not as damage.
	 */
	fun drawRings(ui: HoloUi, x0: Int, y0: Int, tx: Double, tz: Double, rings: List<StrikePreview.Ring>) {
		val (cx, cy) = rawPixel(x0, y0, tx, tz)
		for (ring in rings) {
			val r = ring.radius / blocksPerPx
			if (r < 1.5) {
				continue
			}
			val color = ringColor(ring.zone)
			val dashed = ring.zone == StrikePreview.Zone.GLASS
			val n = (2.0 * PI * r / 2.5).toInt().coerceIn(16, 400)
			for (i in 0 until n) {
				if (dashed && (i / 3) % 2 == 1) continue
				val a = 2.0 * PI * i / n
				val px = (cx + r * cos(a)).roundToInt()
				val py = (cy + r * sin(a)).roundToInt()
				if (px < x0 || py < y0 || px >= x0 + SIZE_PX || py >= y0 + SIZE_PX) continue
				ui.fill(px, py, 1, 1, color, HoloUi.Z_TEXT - 0.02f)
			}
		}
	}

	/** Predicted fallout plume: a dotted cone from the target, downwind, widening to the cloud radius. */
	fun drawPredictedPlume(ui: HoloUi, x0: Int, y0: Int, tx: Double, tz: Double, preview: StrikePreview.Preview, headingDeg: Double) {
		if (preview.plumeLength <= 0.0) return
		val (wx, wz) = StrikePreview.windVector(headingDeg)
		val len = preview.plumeLength
		val steps = (len / blocksPerPx / 4.0).toInt().coerceIn(8, 120)
		for (i in 0..steps) {
			val t = i.toDouble() / steps
			val along = len * t
			val half = preview.plumeRadius * (0.5 + 0.5 * t)
			val ax = tx + wx * along
			val az = tz + wz * along
			for (side in intArrayOf(-1, 0, 1)) {
				if (side == 0 && i % 2 == 1) continue
				val sx = ax - wz * half * side
				val sz = az + wx * half * side
				pixelOf(x0, y0, sx, sz)?.let { (px, py) ->
					ui.fill(px, py, 1, 1, if (side == 0) PLUME_AXIS else PLUME_EDGE, HoloUi.Z_TEXT - 0.03f)
				}
			}
		}
		// Arrow head at the far end of the axis.
		pixelOf(x0, y0, tx + wx * len, tz + wz * len)?.let { (px, py) ->
			ui.fill(px - 1, py - 1, 3, 3, PLUME_AXIS, HoloUi.Z_TEXT - 0.03f)
		}
	}

	/** Earlier strikes as small grey crosses with the ordnance code next to them. */
	fun drawHistory(ui: HoloUi, x0: Int, y0: Int, strikes: List<StrikeLog.Entry>) {
		for (s in strikes) {
			pixelOf(x0, y0, s.x + 0.5, s.z + 0.5)?.let { (px, py) ->
				for (d in -2..2) {
					ui.fill(px + d, py + d, 1, 1, HISTORY_COLOR, HoloUi.Z_TEXT - 0.01f)
					ui.fill(px + d, py - d, 1, 1, HISTORY_COLOR, HoloUi.Z_TEXT - 0.01f)
				}
			}
		}
	}

	/** Refills the texture when the view moved, or the explored data changed (at most twice a second). */
	private fun redraw(tick: Long) {
		val cache = ExploredMap.cache
		val viewChanged = centerX != drawnCenterX || centerZ != drawnCenterZ || zoom != drawnZoom ||
			cache !== drawnCacheRef || texture == null || FalloutMapClient.revision != drawnFallout ||
			LodMapClient.revision != drawnLod
		val dataChanged = cache.revision != drawnRevision && tick - drawnTick >= 10
		if (!viewChanged && !dataChanged) return
		val tex = texture()
		val image = tex.pixels
		val bpt = blocksPerTexel
		val minX = floor(centerX - TEX / 2.0 * bpt).toInt()
		val minZ = floor(centerZ - TEX / 2.0 * bpt).toInt()
		val fallout = FalloutMapClient.rates.isNotEmpty()
		val lodStep = LodMath.stepFor(bpt)
		for (ty in 0 until TEX) {
			for (tx in 0 until TEX) {
				val wx = minX + tx * bpt + bpt / 2
				val wz = minZ + ty * bpt + bpt / 2
				val packed = cache.colorAt(wx, wz).toInt() and 0xFF
				var out = if (packed == 0) UNEXPLORED else MapColor.getColorFromPackedId(packed)
				if (packed == 0) {
					// Unexplored: the generator's estimate, dimmed so the seen terrain still stands out.
					val lod = LodMapClient.colorAt(wx, wz, lodStep)
					if (lod != 0) out = blend(MapColor.getColorFromPackedId(lod), LOD_DIM)
				}
				if (out == 0) out = UNEXPLORED
				if (fallout) {
					val tint = FalloutMapClient.tint(FalloutMath.band(FalloutMapClient.rateAt(wx, wz).toDouble()))
					if (tint != 0) out = blend(out, tint)
				}
				image.setPixel(tx, ty, out)
			}
		}
		tex.upload()
		drawnCenterX = centerX
		drawnCenterZ = centerZ
		drawnZoom = zoom
		drawnCacheRef = cache
		drawnRevision = cache.revision
		drawnTick = tick
		drawnFallout = FalloutMapClient.revision
		drawnLod = LodMapClient.revision
	}

	companion object {
		/** Texels per side of the map texture. */
		const val TEX = 128

		/** Panel pixels per side of the drawn map. */
		const val SIZE_PX = 200

		/** Blocks per texel at each zoom step: the widest view is 16 km across. */
		val ZOOMS = intArrayOf(1, 2, 4, 8, 16, 32, 64, 128)

		private const val DRAG_PX = 3f
		private val PUFF_COLOR = 0xFFC060FF.toInt()
		private val PLUME_AXIS = 0xFFD070FF.toInt()
		private val PLUME_EDGE = 0xC0A050E0.toInt()
		private val HISTORY_COLOR = 0xFFB0B8C0.toInt()

		/** Ring colour of a damage zone, also used by the legend. */
		fun ringColor(zone: StrikePreview.Zone): Int = when (zone) {
			StrikePreview.Zone.CRATER -> 0xFFFF3030.toInt()
			StrikePreview.Zone.SCORCH -> 0xFFFF8A20.toInt()
			StrikePreview.Zone.BLAST -> 0xFFFFE040.toInt()
			StrikePreview.Zone.GLASS -> 0xFF70C8FF.toInt()
		}

		/** Alpha-blends ARGB [over] onto opaque ARGB [base]. */
		private fun blend(base: Int, over: Int): Int {
			val a = (over ushr 24) and 0xFF
			fun ch(shift: Int): Int {
				val b = (base ushr shift) and 0xFF
				val o = (over ushr shift) and 0xFF
				return (b * (255 - a) + o * a) / 255
			}
			return (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
		}
		private val UNEXPLORED = 0xFF0B1118.toInt()
		private val LOD_DIM = 0x600B1118
		private val TEXTURE_ID: Identifier = Identifier.fromNamespaceAndPath(RealisticTnt.MOD_ID, "dynamic/notebook_map")
		private var texture: MapTexture? = null

		private fun texture(): MapTexture = texture ?: MapTexture(NativeImage(TEX, TEX, false)).also { texture = it }

		/** Releases the shared CPU image and GPU texture on client shutdown (ExternalTextureProvider does not close them). */
		fun close() {
			texture?.close()
			texture = null
		}
	}

	/**
	 * 26.4 removed DynamicTexture: keep the pixels on the CPU and push them into one GPU texture registered
	 * with the texture manager under [TEXTURE_ID]. [ExternalTextureProvider.releaseTexture] is a no-op, so
	 * [StrikeMapView.close] frees both [gpu] and [pixels] on client shutdown.
	 */
	private class MapTexture(val pixels: NativeImage) {
		private var gpu: TextureResources? = null

		/** Makes the GPU texture once, then rewrites its pixels on each redraw (a new one per frame leaked while dragging). */
		fun upload() {
			val res = gpu
			if (res != null) {
				pixels.writeToGpuTexture(com.mojang.blaze3d.systems.RenderSystem.getDevice().createCommandEncoder(), res.texture())
				return
			}
			val made = TextureResources.from2dImage({ "notebook_map" }, pixels)
			gpu = made
			Minecraft.getInstance().textureManager.registerProvider(TEXTURE_ID, ExternalTextureProvider(made))
		}

		fun close() {
			gpu?.close()
			gpu = null
			pixels.close()
		}
	}
}
