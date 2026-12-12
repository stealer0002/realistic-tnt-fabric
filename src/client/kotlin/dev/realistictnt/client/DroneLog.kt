package dev.realistictnt.client

import com.mojang.blaze3d.platform.NativeImage
import dev.realistictnt.DroneEntity
import dev.realistictnt.RealisticTnt
import dev.realistictnt.core.DroneKind
import net.minecraft.client.Minecraft
import net.minecraft.client.Screenshot
import net.minecraft.client.renderer.texture.DynamicTexture
import net.minecraft.network.chat.Component
import net.minecraft.resources.Identifier
import java.io.File
import java.util.concurrent.CompletableFuture
import kotlin.math.abs

/** Bound the field log to one client level. Only explicitly shared marks leave this client. */
internal object DroneLog {
	data class Mark(val x: Int, val z: Int, val color: Int, val label: String)
	data class Photo(val texture: Identifier, val x: Int, val z: Int)
	val marks = ArrayDeque<Mark>()
	val photos = ArrayDeque<Photo>()
	private val route = LongArray(256)
	private var cursor = 0
	private var size = 0
	private var generation = 0
	private var photoIndex = 0

	fun clear() {
		generation++
		cursor = 0
		size = 0
		marks.clear()
		for (p in photos) Minecraft.getInstance().textureManager.release(p.texture)
		photos.clear()
	}

	fun trace(d: DroneEntity, ticks: Int, reading: String) {
		if (ticks % (if (d.kind == DroneKind.CARTOGRAPHER) 5 else 20) == 0) {
			val point = (d.blockX.toLong() shl 32) or (d.blockZ.toLong() and 0xffffffffL)
			if (size == 0 || route[(cursor + route.lastIndex) % route.size] != point) {
				route[cursor] = point
				cursor = (cursor + 1) % route.size
				if (size < route.size) size++
			}
		}
		if (d.kind == DroneKind.ENVIRONMENT && ticks % 100 == 0) {
			add(d.blockX, d.blockZ, if (d.fallout > 0) 0xFF694A else 0xADFF56, reading)
		}
	}

	fun points(draw: (Int, Int) -> Unit) {
		for (i in 0 until size) draw((route[i] shr 32).toInt(), route[i].toInt())
	}

	fun add(x: Int, z: Int, color: Int, label: String) {
		if (marks.size == 32) marks.removeFirst()
		marks.addLast(Mark(x, z, color or 0xff000000.toInt(), label))
	}

	fun nearest(x: Double, z: Double, radius: Double): Mark? {
		var best: Mark? = null
		var limit = radius
		for (mark in marks) {
			val delta = maxOf(abs(mark.x + .5 - x), abs(mark.z + .5 - z))
			if (delta <= limit) {
				limit = delta
				best = mark
			}
		}
		return best
	}

	fun capture(mc: Minecraft, d: DroneEntity) {
		val session = generation
		val x = d.blockX
		val z = d.blockZ
		val filename = "drone_${x}_${d.blockY}_${z}_${System.currentTimeMillis()}.png"
		val file = File(File(mc.gameDirectory, "screenshots"), filename)
		Screenshot.takeScreenshot(mc.gameRenderer.mainRenderTarget()) { pixels ->
			val preview = NativeImage(320, 180, false)
			pixels.resizeSubRectTo(0, 0, pixels.width, pixels.height, preview)
			CompletableFuture.runAsync {
				pixels.use {
					file.parentFile.mkdirs()
					it.writeToFile(file)
				}
			}.whenComplete { _, error ->
				mc.execute {
					if (generation != session || error != null) {
						preview.close()
						if (error != null) mc.player?.sendOverlayMessage(Component.translatable("screenshot.failure", filename))
						return@execute
					}
					val id = Identifier.fromNamespaceAndPath(RealisticTnt.MOD_ID, "drone_photo_${photoIndex++ % 2}")
					if (photos.size == 2) mc.textureManager.release(photos.removeFirst().texture)
					mc.textureManager.register(id, DynamicTexture({ "drone_photo" }, preview))
					photos.addLast(Photo(id, x, z))
					add(x, z, 0x7EEFFF, Component.translatable("realistic_tnt.drone.photos").string)
					mc.player?.sendOverlayMessage(Component.literal(filename))
				}
			}
		}
	}
}
