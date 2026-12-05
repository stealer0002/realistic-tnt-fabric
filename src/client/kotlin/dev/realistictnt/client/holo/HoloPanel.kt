package dev.realistictnt.client.holo

import com.mojang.blaze3d.vertex.PoseStack
import net.minecraft.client.gui.Font
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.Minecraft
import net.minecraft.client.renderer.SubmitNodeCollector
import net.minecraft.client.resources.sounds.SimpleSoundInstance
import net.minecraft.sounds.SoundEvents
import net.minecraft.util.LightCoordsUtil

import net.minecraft.world.phys.Vec3
import org.joml.Matrix4f
import org.joml.Vector3f
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.roundToInt

/**
 * Geometry of every holographic panel. One panel pixel is 1/160 of a block, so a 288 x 208 px
 * panel is 1.8 x 1.3 blocks. Panel-local coordinates are pixels with the origin at the top-left
 * corner and y pointing down.
 */
object HoloLayout {
	const val WIDTH_PX = 288
	const val HEIGHT_PX = 208
	val PX_BLOCKS: Float = 1.0f / 160.0f
	val WIDTH_BLOCKS: Float = WIDTH_PX * PX_BLOCKS
	val HEIGHT_BLOCKS: Float = HEIGHT_PX * PX_BLOCKS
	const val OPEN_DISTANCE = 2.2
	const val MIN_OPEN_DISTANCE = 1.2
	const val MAX_OPEN_RANGE = 6.0
	const val MAX_HIT_DISTANCE = 10.0f
}

/** Colours used by the panels. Values with an alpha of 0x80 or more are negative as Int, hence toInt(). */
object HoloColors {
	val BG = 0xD0060D16.toInt()
	val HEADER_BG = 0xC0103040.toInt()
	val CARD_BG = 0xB0101C28.toInt()
	val CYAN = 0xFF38E0FF.toInt()
	val CYAN_DIM = 0x8038E0FF.toInt()
	val AMBER = 0xFFFFB13B.toInt()
	val TEXT = 0xFFE4F6FF.toInt()
	val DIM = 0xFF7F95A6.toInt()
	val GREEN = 0xFF57F59A.toInt()
	val RED = 0xFFFF6565.toInt()
	val EDGE = 0xFF2D4A5C.toInt()
	val BTN = 0xE0183A4D.toInt()
	val BTN_RED = 0xE0B02A2A.toInt()
	val BTN_ORANGE = 0xE0B5651D.toInt()
	val BTN_DISABLED = 0xA0283038.toInt()
	val ROW_HOT = 0x6038E0FF.toInt()
	val CURSOR = 0xFFFFFFFF.toInt()

	fun brighten(color: Int, amount: Float): Int {
		val a = color ushr 24
		val r = (color shr 16) and 0xFF
		val g = (color shr 8) and 0xFF
		val b = color and 0xFF
		val nr = (r + (255 - r) * amount).roundToInt()
		val ng = (g + (255 - g) * amount).roundToInt()
		val nb = (b + (255 - b) * amount).roundToInt()
		return (a shl 24) or (nr shl 16) or (ng shl 8) or nb
	}
}

/** A clickable rectangle in panel pixels. [onClick] receives the mouse button (0 = left, 1 = right). */
class HoloRegion(
	val x: Int,
	val y: Int,
	val w: Int,
	val h: Int,
	val enabled: Boolean,
	val onClick: (Int) -> Unit,
) {
	fun contains(px: Float, py: Float): Boolean =
		px >= x && px < x + w && py >= y && py < y + h
}

/** A ray hit on a panel: panel-pixel position and distance in blocks from the ray origin. */
class HoloHit(val x: Float, val y: Float, val distance: Float)

/**
 * Base class for a world-space holographic panel. The panel is a fixed vertical plane in the world.
 * Its [origin] is the centre of the plane and [normal] is a horizontal unit vector that points
 * from the panel back toward the player who opened it.
 *
 * Each frame [build] is called to draw the panel and register its clickable regions. Regions are
 * registered in draw order, so a later region wins a hit test over an earlier one.
 */
abstract class HoloPanel(val title: String, val origin: Vec3, facing: Vec3) {
	val normal: Vec3 = Vec3(facing.x, 0.0, facing.z).normalize()
	private val yaw: Float = atan2(normal.x, normal.z).toFloat()

	val regions: ArrayList<HoloRegion> = ArrayList()

	/** Index into [regions] of the region under the crosshair, or -1. */
	var hoveredIndex: Int = -1

	/** Draws the panel and registers regions. The caller clears [regions] first. */
	abstract fun build(ui: HoloUi)

	/** Extra validity check, called every tick. Return false to close the panel. */
	open fun stillValid(level: ClientLevel): Boolean = true

	open fun onClose() {}

	/**
	 * Panel-local to world transform, expressed relative to [ref] (the camera position when
	 * rendering, the eye position when handling input). Local x is the player's right, local +z
	 * faces the player, and local y points down in pixel space.
	 */
	fun worldMatrix(ref: Vec3): Matrix4f = Matrix4f()
		.translate((origin.x - ref.x).toFloat(), (origin.y - ref.y).toFloat(), (origin.z - ref.z).toFloat())
		.rotateY(yaw)
		.translate(-HoloLayout.WIDTH_BLOCKS / 2f, HoloLayout.HEIGHT_BLOCKS / 2f, 0f)
		.scale(HoloLayout.PX_BLOCKS, -HoloLayout.PX_BLOCKS, HoloLayout.PX_BLOCKS)

	/**
	 * Intersects the ray [eye] + t * [dir] with the panel plane. The intersection is taken in
	 * panel-local space through the inverse of [worldMatrix], so the hit point is exactly where the
	 * panel is drawn. Only hits from the front face (the player's side) within range count.
	 */
	fun hit(eye: Vec3, dir: Vec3, ref: Vec3): HoloHit? {
		if (dir.dot(normal) >= -1e-4) return null
		val inv = worldMatrix(ref).invert()
		val a = inv.transformPosition(
			(eye.x - ref.x).toFloat(), (eye.y - ref.y).toFloat(), (eye.z - ref.z).toFloat(), Vector3f(),
		)
		val b = inv.transformPosition(
			(eye.x + dir.x - ref.x).toFloat(), (eye.y + dir.y - ref.y).toFloat(), (eye.z + dir.z - ref.z).toFloat(),
			Vector3f(),
		)
		val dz = b.z - a.z
		if (abs(dz) < 1e-7f) return null
		val t = -a.z / dz
		if (t <= 0f || t > HoloLayout.MAX_HIT_DISTANCE) return null
		val px = a.x + t * (b.x - a.x)
		val py = a.y + t * (b.y - a.y)
		if (px < 0f || px > HoloLayout.WIDTH_PX || py < 0f || py > HoloLayout.HEIGHT_PX) return null
		return HoloHit(px, py, t)
	}

	fun regionAt(px: Float, py: Float): Int {
		for (i in regions.indices.reversed()) {
			if (regions[i].contains(px, py)) return i
		}
		return -1
	}

	fun addRegion(x: Int, y: Int, w: Int, h: Int, enabled: Boolean, onClick: (Int) -> Unit): Int {
		regions.add(HoloRegion(x, y, w, h, enabled, onClick))
		return regions.size - 1
	}
}

/**
 * Immediate-mode drawing helper for a panel. All primitives are submitted through the level's
 * [SubmitNodeCollector], using the same text-background and text pipelines as vanilla world text,
 * so they are depth-tested and full-bright. Layers are separated by a small push toward the viewer.
 */
class HoloUi(
	private val panel: HoloPanel,
	private val font: Font,
	private val pose: PoseStack,
	private val submit: SubmitNodeCollector,
) {
	enum class Align { LEFT, CENTER, RIGHT }

	fun width(s: String): Int = font.width(s)

	fun fill(x: Int, y: Int, w: Int, h: Int, color: Int, z: Float = Z_FILL) {
		if (w <= 0 || h <= 0) return
		pose.pushPose()
		pose.translate(0f, 0f, z)
		submit.submitTextBackground(
			pose,
			x.toFloat(), y.toFloat(), (x + w).toFloat(), (y + h).toFloat(),
			color,
			Font.DisplayMode.NORMAL,
			LightCoordsUtil.FULL_BRIGHT,
		)
		pose.popPose()
	}

	fun frameRect(x: Int, y: Int, w: Int, h: Int, t: Int, color: Int, z: Float = Z_FILL) {
		fill(x, y, w, t, color, z)
		fill(x, y + h - t, w, t, color, z)
		fill(x, y, t, h, color, z)
		fill(x + w - t, y, t, h, color, z)
	}

	fun text(x: Int, y: Int, s: String, color: Int, align: Align = Align.LEFT) {
		val w = font.width(s)
		val dx = when (align) {
			Align.LEFT -> 0
			Align.CENTER -> -w / 2
			Align.RIGHT -> -w
		}
		pose.pushPose()
		pose.translate(0f, 0f, Z_TEXT)
		submit.submitText(
			pose,
			(x + dx).toFloat(),
			y.toFloat(),
			net.minecraft.network.chat.Component.literal(s).visualOrderText,
			false,
			Font.DisplayMode.NORMAL,
			LightCoordsUtil.FULL_BRIGHT,
			color,
			0,
			0,
		)
		pose.popPose()
	}

	fun ellipsize(s: String, maxW: Int): String {
		if (font.width(s) <= maxW) return s
		var end = s.length
		while (end > 0 && font.width(s.substring(0, end) + "...") > maxW) end--
		return s.substring(0, end) + "..."
	}

	/** Standard panel chrome: background, border, title bar, and the [X] close button. */
	fun frame(title: String) {
		val w = HoloLayout.WIDTH_PX
		val h = HoloLayout.HEIGHT_PX
		fill(0, 0, w, h, HoloColors.BG, 0f)
		frameRect(0, 0, w, h, 1, HoloColors.CYAN, 0f)
		// Corner brackets give it a HUD look.
		fill(0, 0, 10, 2, HoloColors.AMBER, Z_FILL)
		fill(0, 0, 2, 10, HoloColors.AMBER, Z_FILL)
		fill(w - 10, h - 2, 10, 2, HoloColors.AMBER, Z_FILL)
		fill(w - 2, h - 10, 2, 10, HoloColors.AMBER, Z_FILL)
		fill(1, 1, w - 2, 20, HoloColors.HEADER_BG, Z_ROW)
		text(10, 7, title, HoloColors.AMBER)
		fill(1, 21, w - 2, 1, HoloColors.CYAN_DIM)
		button(w - 21, 4, 16, 14, "X", HoloColors.BTN_RED) { HoloPanelController.close() }
	}

	/** A row region with a hover highlight. Click handlers receive the mouse button. */
	fun row(x: Int, y: Int, w: Int, h: Int, onClick: (Int) -> Unit) {
		val idx = panel.addRegion(x, y, w, h, true, onClick)
		if (idx == panel.hoveredIndex) {
			fill(x, y, w, h, HoloColors.ROW_HOT, Z_ROW)
			frameRect(x, y, w, h, 1, HoloColors.CYAN, Z_ROW)
		}
	}

	fun button(
		x: Int,
		y: Int,
		w: Int,
		h: Int,
		label: String,
		base: Int,
		enabled: Boolean = true,
		onClick: (Int) -> Unit,
	) {
		val idx = panel.addRegion(x, y, w, h, enabled, onClick)
		val hot = enabled && idx == panel.hoveredIndex
		val fillColor = when {
			!enabled -> HoloColors.BTN_DISABLED
			hot -> HoloColors.brighten(base, 0.3f)
			else -> base
		}
		fill(x, y, w, h, fillColor)
		frameRect(x, y, w, h, 1, if (hot) HoloColors.CYAN else HoloColors.EDGE)
		text(x + w / 2, y + (h - 9) / 2 + 1, label, if (enabled) HoloColors.TEXT else HoloColors.DIM, Align.CENTER)
	}

	fun cursor(x: Float, y: Float) {
		val cx = x.roundToInt()
		val cy = y.roundToInt()
		fill(cx - 3, cy - 3, 7, 7, HoloColors.CURSOR, Z_CURSOR)
		fill(cx - 2, cy - 2, 5, 5, HoloColors.CYAN, Z_CURSOR)
	}

	companion object {
		const val Z_ROW = 0.1f
		const val Z_FILL = 0.2f
		const val Z_TEXT = 0.4f
		const val Z_CURSOR = 0.6f
	}
}

/** Click feedback. */
internal object HoloSounds {
	fun click() {
		Minecraft.getInstance().soundManager.play(
			SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0f)
		)
	}
}
