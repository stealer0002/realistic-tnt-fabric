package dev.realistictnt.client

import com.mojang.blaze3d.vertex.ByteBufferBuilder
import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.blaze3d.vertex.VertexConsumer
import dev.realistictnt.RealisticTnt
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext
import net.minecraft.client.renderer.LightTexture
import net.minecraft.client.renderer.MultiBufferSource
import net.minecraft.client.renderer.RenderType
import net.minecraft.client.renderer.texture.OverlayTexture
import net.minecraft.resources.ResourceLocation
import java.util.UUID
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Continuous condensation trails. Each engine keeps a history of one sample per client tick; the
 * trail is drawn as a camera-facing strip through those samples, so it never breaks into puffs.
 * A trail is born about 12 m behind the engine, starts about a block wide and bright, then widens,
 * wobbles, merges with its neighbour into one broad band and fades. Trails outlive their plane.
 */
object ContrailRibbonRenderer {
	const val LIFE_TICKS: Int = 640
	private const val MAX_RANGE: Double = 1400.0
	private const val MAX_SAMPLES: Int = LIFE_TICKS + 8
	private val TEXTURE: ResourceLocation = ResourceLocation.fromNamespaceAndPath(RealisticTnt.MOD_ID, "textures/entity/contrail_ribbon.png")
	private val PAIR_CENTRE: FloatArray = floatArrayOf(-8.5f, -8.5f, 8.5f, 8.5f)

	/** One tick of one engine: centre-line point (the engine's x offset is applied later), the plane's lateral axis. */
	private class Sample(val x: Double, val y: Double, val z: Double, val tick: Long, val px: Double, val pz: Double)

	private class Trail(
		val engineX: FloatArray,
		val pairCentre: FloatArray,
		val widthScale: Double,
	) {
		val samples: Array<ArrayList<Sample>> = Array(engineX.size) { ArrayList() }
		var lastTick: Long = 0
	}

	private const val BUFFER_CAPACITY_BYTES: Int = 65536
	private val trails: MutableMap<UUID, Trail> = HashMap()
	private var clock: Long = 0
	private var byteBuffer: ByteBufferBuilder? = null
	private var dedicatedBuffers: MultiBufferSource.BufferSource? = null

	private fun buffers(): MultiBufferSource.BufferSource {
		val existing = dedicatedBuffers
		if (existing != null) return existing
		val bb = ByteBufferBuilder(BUFFER_CAPACITY_BYTES)
		val buf = MultiBufferSource.immediate(bb)
		byteBuffer = bb
		dedicatedBuffers = buf
		return buf
	}

	fun clear() {
		trails.clear()
		close()
	}

	fun close() {
		dedicatedBuffers = null
		byteBuffer?.close()
		byteBuffer = null
	}

	/** Called every client tick for each live aircraft with its exhaust centre-line points (one per engine). */
	fun record(
		id: UUID,
		points: Array<DoubleArray>,
		px: Double,
		pz: Double,
		engineX: FloatArray = CargoPlaneModel.ENGINE_X,
		pairCentre: FloatArray = PAIR_CENTRE,
		widthScale: Double = 1.0,
	) {
		val trail = trails.getOrPut(id) { Trail(engineX, pairCentre, widthScale) }
		trail.lastTick = clock
		for (e in trail.engineX.indices) {
			val list = trail.samples[e]
			val p = points[e.coerceAtMost(points.lastIndex)]
			list.add(Sample(p[0], p[1], p[2], clock, px, pz))
			if (list.size > MAX_SAMPLES) list.removeAt(0)
		}
	}

	fun tick() {
		clock++
		val it = trails.values.iterator()
		while (it.hasNext()) {
			val t = it.next()
			var empty = true
			for (list in t.samples) {
				while (list.isNotEmpty() && clock - list[0].tick > LIFE_TICKS) list.removeAt(0)
				if (list.isNotEmpty()) empty = false
			}
			if (empty) it.remove()
		}
	}

	private fun smooth(a: Double, b: Double, x: Double): Double {
		val t = ((x - a) / (b - a)).coerceIn(0.0, 1.0)
		return t * t * (3.0 - 2.0 * t)
	}

	fun onWorldRender(ctx: WorldRenderContext) {
		if (trails.isEmpty()) return
		val pose = ctx.matrixStack() ?: return
		val consumers = buffers()
		val partial = ctx.tickCounter().getGameTimeDeltaPartialTick(false).toDouble()
		val cam = ctx.camera().position
		val now = clock.toDouble() + partial
		val snapshot = trails.values.toList()
		pose.pushPose()
		try {
			val vc = consumers.getBuffer(RenderType.breezeWind(TEXTURE, 0.0f, 0.0f))
			val p = pose.last()
			for (trail in snapshot) {
				for (e in trail.engineX.indices) {
					drawStrip(
						vc, p, trail.samples[e], e,
						trail.engineX[e].toDouble(),
						trail.pairCentre[e].toDouble(),
						trail.widthScale,
						now, cam.x, cam.y, cam.z,
					)
				}
			}
			consumers.endBatch()
		} finally {
			pose.popPose()
		}
	}

	private val ox = DoubleArray(MAX_SAMPLES + 2)
	private val oy = DoubleArray(MAX_SAMPLES + 2)
	private val oz = DoubleArray(MAX_SAMPLES + 2)
	private val hw = DoubleArray(MAX_SAMPLES + 2)
	private val al = DoubleArray(MAX_SAMPLES + 2)

	private fun drawStrip(
		vc: VertexConsumer,
		p: PoseStack.Pose,
		list: ArrayList<Sample>,
		e: Int,
		engineX: Double,
		pairCentre: Double,
		widthScale: Double,
		now: Double,
		cx: Double,
		cy: Double,
		cz: Double,
	) {
		val n = list.size
		if (n < 2) return
		// Build world points oldest to newest.
		for (i in 0 until n) {
			val s = list[i]
			val age = now - s.tick
			val merge = smooth(30.0, 380.0, age)
			val lat = engineX + (pairCentre - engineX) * merge
			val tNorm = (age / LIFE_TICKS).coerceIn(0.0, 1.0)
			val wob = sin(s.tick * 0.071 + e * 1.9) * 0.9 * tNorm.pow(0.7) + sin(s.tick * 0.19 + e * 4.1) * 0.35 * tNorm
			val wobY = sin(s.tick * 0.053 + e * 0.7 + 1.3) * 0.7 * tNorm.pow(0.7)
			ox[i] = s.x + s.px * (lat + wob)
			oy[i] = s.y + wobY - 3.5 * smooth(0.0, 1.0, tNorm) // the wake slowly sinks
			oz[i] = s.z + s.pz * (lat + wob)
			val width = 1.5 + 9.5 * (1.0 - exp(-age / 170.0))
			hw[i] = width * 0.5 * 1.45 * widthScale
			val fadeIn = smooth(2.5, 8.0, age)
			val fadeOut = 1.0 - smooth(LIFE_TICKS * 0.5, LIFE_TICKS.toDouble(), age)
			val dens = 0.82 + 0.18 * sin(s.tick * 0.31 + e * 2.3) * sin(s.tick * 0.113 + 0.7)
			// Wider means thinner: keep the bands bright but let old, broad trail go wispy.
			al[i] = 1.0 * fadeIn * fadeOut * dens * (1.0 - 0.25 * tNorm)
		}
		var prevLx = 0.0; var prevLy = 0.0; var prevLz = 0.0
		var prevRx = 0.0; var prevRy = 0.0; var prevRz = 0.0
		var prevA = 0.0
		var havePrev = false
		for (i in 0 until n) {
			// Skip far-away parts of very long trails.
			val ddx = ox[i] - cx; val ddy = oy[i] - cy; val ddz = oz[i] - cz
			val dist2 = ddx * ddx + ddy * ddy + ddz * ddz
			if (dist2 > MAX_RANGE * MAX_RANGE) { havePrev = false; continue }
			val i0 = if (i > 0) i - 1 else i
			val i1 = if (i < n - 1) i + 1 else i
			var tx = ox[i1] - ox[i0]; var ty = oy[i1] - oy[i0]; var tz = oz[i1] - oz[i0]
			val tl = sqrt(tx * tx + ty * ty + tz * tz)
			if (tl < 1.0e-6) { havePrev = false; continue }
			tx /= tl; ty /= tl; tz /= tl
			// side = tangent x (point - camera), normalised.
			var sx = ty * ddz - tz * ddy
			var sy = tz * ddx - tx * ddz
			var sz = tx * ddy - ty * ddx
			val sl = sqrt(sx * sx + sy * sy + sz * sz)
			if (sl < 1.0e-6) { havePrev = false; continue }
			sx /= sl; sy /= sl; sz /= sl
			val lx = ox[i] - cx - sx * hw[i]; val ly = oy[i] - cy - sy * hw[i]; val lz = oz[i] - cz - sz * hw[i]
			val rx = ox[i] - cx + sx * hw[i]; val ry = oy[i] - cy + sy * hw[i]; val rz = oz[i] - cz + sz * hw[i]
			val a = al[i]
			if (havePrev && (a > 0.004 || prevA > 0.004)) {
				vertex(vc, p, prevLx, prevLy, prevLz, 0f, prevA)
				vertex(vc, p, prevRx, prevRy, prevRz, 1f, prevA)
				vertex(vc, p, rx, ry, rz, 1f, a)
				vertex(vc, p, lx, ly, lz, 0f, a)
			}
			prevLx = lx; prevLy = ly; prevLz = lz
			prevRx = rx; prevRy = ry; prevRz = rz
			prevA = a
			havePrev = true
		}
	}

	private fun vertex(vc: VertexConsumer, p: PoseStack.Pose, x: Double, y: Double, z: Double, u: Float, alpha: Double) {
		val a = (alpha * 255.0).toInt().coerceIn(0, 255)
		vc.addVertex(p, x.toFloat(), y.toFloat(), z.toFloat())
			.setColor((a shl 24) or 0x00F4F7FF)
			.setUv(u, 0.5f)
			.setOverlay(OverlayTexture.NO_OVERLAY)
			.setLight(LightTexture.FULL_BRIGHT)
			.setNormal(p, 0f, 1f, 0f)
	}
}
