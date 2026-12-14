package dev.realistictnt.client.holo

import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.blaze3d.vertex.VertexConsumer
import dev.realistictnt.client.UiPalette
import net.minecraft.client.gui.Font
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.Minecraft
import net.minecraft.client.renderer.LightTexture
import net.minecraft.client.renderer.MultiBufferSource
import net.minecraft.client.renderer.RenderType
import net.minecraft.client.renderer.texture.OverlayTexture
import net.minecraft.resources.ResourceLocation
import net.minecraft.client.resources.sounds.SimpleSoundInstance
import net.minecraft.sounds.SoundEvents

import net.minecraft.world.phys.Vec3
import org.joml.Matrix4f
import org.joml.Vector3f
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.roundToInt

/**
 * Geometry of every holographic panel. One panel pixel is 1/128 of a block, so a 288 x 216 px
 * panel is 2.25 x 1.69 blocks. Panel-local coordinates are pixels with the origin at the top-left
 * corner and y pointing down.
 */
object HoloLayout {
	const val WIDTH_PX = 288
	const val HEIGHT_PX = 216
	val PX_BLOCKS: Float = 1.0f / 128.0f
	val WIDTH_BLOCKS: Float = WIDTH_PX * PX_BLOCKS
	val HEIGHT_BLOCKS: Float = HEIGHT_PX * PX_BLOCKS
	const val OPEN_DISTANCE = 2.2
	const val MIN_OPEN_DISTANCE = 1.2
	const val MAX_OPEN_RANGE = 6.0
	const val MAX_HIT_DISTANCE = 10.0f
	/** Open animation: scale and alpha go from the start value to 1 over this many client ticks. */
	const val OPEN_TICKS = 4f
	const val OPEN_SCALE_FROM = 0.85f
	/** A click flashes the region it hit for this many client ticks. */
	const val FLASH_TICKS = 4L
}

/** Colours used by the panels. Values with an alpha of 0x80 or more are negative as Int, hence toInt(). */
object HoloColors {
	val BG = UiPalette.PANEL_BG
	val HEADER_BG = 0xC0103040.toInt()
	val CARD_BG = 0xB0101C28.toInt()
	val CYAN = UiPalette.CYAN
	val CYAN_DIM = 0x8038E0FF.toInt()
	val AMBER = UiPalette.AMBER
	val TEXT = UiPalette.TEXT
	val DIM = UiPalette.DIM
	val GREEN = UiPalette.SAFE
	val RED = UiPalette.LETHAL
	val EDGE = UiPalette.EDGE
	val BTN = 0xE0183A4D.toInt()
	val BTN_RED = 0xE0B02A2A.toInt()
	val BTN_ORANGE = 0xE0B5651D.toInt()
	val BTN_CONFIRM = 0xE04A3010.toInt()
	val BTN_DISABLED = 0xA0283038.toInt()
	val ROW_HOT = 0x6038E0FF.toInt()
	val ROW_FLASH = 0xC0A8F0FF.toInt()
	/** Hover outline: bright white, so the hovered region stands out from the cyan frame. */
	val HOVER = 0xFFFFFFFF.toInt()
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
	/** Stable name used by the QA harness to find the region. */
	val label: String,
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
abstract class HoloPanel(open val title: String, val origin: Vec3, facing: Vec3) {
	val normal: Vec3 = Vec3(facing.x, 0.0, facing.z).normalize()
	private val yaw: Float = atan2(normal.x, normal.z).toFloat()

	val regions: ArrayList<HoloRegion> = ArrayList()

	/** Index into [regions] of the region under the crosshair, or -1. */
	var hoveredIndex: Int = -1

	/** Client ticks since the panel opened. Drives the open animation and timed UI state. */
	var tick: Long = 0L
		private set

	private var flashIndex: Int = -1
	private var flashUntil: Long = 0L

	/** Panel size in panel pixels. Panels that need more room override these. */
	open val widthPx: Int get() = HoloLayout.WIDTH_PX
	open val heightPx: Int get() = HoloLayout.HEIGHT_PX

	/** Draws the panel and registers regions. The caller clears [regions] first. */
	abstract fun build(ui: HoloUi)

	/** Extra validity check, called every tick. Return false to close the panel. */
	open fun stillValid(level: ClientLevel): Boolean = true

	/** Called once per client tick while the panel is open, after [tick] has advanced. */
	open fun onTick() {}

	/** Called on the client tick thread (outside world rendering) to upload any pending GPU textures. */
	open fun prepareRender() {}

	/**
	 * Called once per client tick after clicks are handled, with the crosshair hit on the panel (null when
	 * off it) and whether the left mouse button is held. Lets a panel follow a drag.
	 */
	open fun onPointer(hit: HoloHit?, leftDown: Boolean) {}

	open fun onClose() {}

	/** Called once by the controller right after this panel becomes the open one. */
	open fun onOpen() {}

	/** Sound event id of the anthem that plays while this panel is open, or null for none. */
	open fun anthemSoundId(): String? = null

	/** Advances [tick] and runs [onTick]. Called by the controller once per client tick. */
	fun advanceTick() {
		tick++
		onTick()
	}

	/** Starts the click flash on region [index]. */
	fun flash(index: Int) {
		flashIndex = index
		flashUntil = tick + HoloLayout.FLASH_TICKS
	}

	fun isFlashing(index: Int): Boolean = index == flashIndex && tick < flashUntil

	/**
	 * Panel-local to world transform, expressed relative to [ref] (the camera position when
	 * rendering, the eye position when handling input). Local x is the player's right, local +z
	 * faces the player, and local y points down in pixel space.
	 */
	fun worldMatrix(ref: Vec3): Matrix4f = Matrix4f()
		.translate((origin.x - ref.x).toFloat(), (origin.y - ref.y).toFloat(), (origin.z - ref.z).toFloat())
		.rotateY(yaw)
		.translate(-widthPx * HoloLayout.PX_BLOCKS / 2f, heightPx * HoloLayout.PX_BLOCKS / 2f, 0f)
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
		if (px < 0f || px > widthPx || py < 0f || py > heightPx) return null
		return HoloHit(px, py, t)
	}

	fun regionAt(px: Float, py: Float): Int {
		for (i in regions.indices.reversed()) {
			if (regions[i].contains(px, py)) return i
		}
		return -1
	}

	/** Index of the region registered with [label] in the last build, or -1. */
	fun findRegion(label: String): Int = regions.indexOfFirst { it.label == label }

	fun addRegion(x: Int, y: Int, w: Int, h: Int, enabled: Boolean, label: String, onClick: (Int) -> Unit): Int {
		regions.add(HoloRegion(x, y, w, h, enabled, label, onClick))
		return regions.size - 1
	}
}

/**
 * Immediate-mode drawing helper for a panel. All primitives are submitted through a dedicated
 * [MultiBufferSource] using depth-tested, full-bright entity/text render types. Layers are
 * separated by a small push toward the viewer. [alpha] (0..1) fades everything drawn through
 * this helper, used by the open animation.
 */
class HoloUi(
	private val panel: HoloPanel,
	private val font: Font,
	private val pose: PoseStack,
	private val buffers: MultiBufferSource,
	private val alpha: Float = 1f,
	private val highContrast: Boolean = false,
) {
	enum class Align { LEFT, CENTER, RIGHT }

	fun width(s: String): Int = font.width(s)

	private fun tint(color: Int): Int {
		if (alpha >= 1f) return color
		val a = ((color ushr 24) * alpha).roundToInt().coerceIn(0, 255)
		return (a shl 24) or (color and 0xFFFFFF)
	}

	fun fill(x: Int, y: Int, w: Int, h: Int, color: Int, z: Float = Z_FILL) {
		if (w <= 0 || h <= 0) return
		val c = tint(color)
		pose.pushPose()
		pose.translate(0f, 0f, z)
		// A translucent entity quad, not vanilla's text background: Iris shaderpacks draw the text background
		// before their sky/deferred passes without depth, so it vanished wherever sky was behind the panel.
		val p = pose.last()
		val vc = buffers.getBuffer(RenderType.entityTranslucent(WHITE))
		val x0 = x.toFloat()
		val y0 = y.toFloat()
		val x1 = (x + w).toFloat()
		val y1 = (y + h).toFloat()
		imageVertex(vc, p, x0, y0, 0f, 0f, c)
		imageVertex(vc, p, x0, y1, 0f, 1f, c)
		imageVertex(vc, p, x1, y1, 1f, 1f, c)
		imageVertex(vc, p, x1, y0, 1f, 0f, c)
		pose.popPose()
	}

	fun frameRect(x: Int, y: Int, w: Int, h: Int, t: Int, color: Int, z: Float = Z_FILL) {
		fill(x, y, w, t, color, z)
		fill(x, y + h - t, w, t, color, z)
		fill(x, y, t, h, color, z)
		fill(x + w - t, y, t, h, color, z)
	}

	/** Text with a drop shadow for contrast on bright skies. [bold] draws it twice, 1 px apart. */
	fun text(x: Int, y: Int, s: String, color: Int, align: Align = Align.LEFT, bold: Boolean = false) {
		val w = font.width(s)
		val dx = when (align) {
			Align.LEFT -> 0
			Align.CENTER -> -w / 2
			Align.RIGHT -> -w
		}
		drawText(x + dx, y, s, color)
		if (bold) drawText(x + dx + 1, y, s, color)
	}

	private fun drawText(x: Int, y: Int, s: String, color: Int) {
		pose.pushPose()
		pose.translate(0f, 0f, Z_TEXT)
		font.drawInBatch(
			net.minecraft.network.chat.Component.literal(s).visualOrderText,
			x.toFloat(),
			y.toFloat(),
			tint(color),
			true,
			pose.last().pose(),
			buffers,
			Font.DisplayMode.NORMAL,
			0,
			LightTexture.FULL_BRIGHT,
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
		val w = panel.widthPx
		val h = panel.heightPx
		val background = if (highContrast) 0xF5060D16.toInt() else HoloColors.BG
		fill(0, 0, w, h, background, 0f)
		frameRect(0, 0, w, h, 1, HoloColors.CYAN, 0f)
		// Corner brackets give it a HUD look.
		fill(0, 0, 10, 2, HoloColors.AMBER, Z_FILL)
		fill(0, 0, 2, 10, HoloColors.AMBER, Z_FILL)
		fill(w - 10, h - 2, 10, 2, HoloColors.AMBER, Z_FILL)
		fill(w - 2, h - 10, 2, 10, HoloColors.AMBER, Z_FILL)
		fill(1, 1, w - 2, 20, HoloColors.HEADER_BG, Z_ROW)
		text(10, 7, title, HoloColors.AMBER)
		fill(1, 21, w - 2, 1, HoloColors.CYAN_DIM)
		button(w - 21, 4, 16, 14, "X", HoloColors.BTN_RED, id = "close") { HoloPanelController.close() }
	}

	/**
	 * A row region with a hover highlight: a tinted fill and a bright 1 px outline. A flashing row
	 * (just clicked) is drawn with a brighter fill for [HoloLayout.FLASH_TICKS] ticks.
	 * Click handlers receive the mouse button.
	 */
	fun row(x: Int, y: Int, w: Int, h: Int, id: String, onClick: (Int) -> Unit) {
		val idx = panel.addRegion(x, y, w, h, true, id, onClick)
		val hot = idx == panel.hoveredIndex
		if (panel.isFlashing(idx)) {
			fill(x, y, w, h, HoloColors.ROW_FLASH, Z_ROW)
		} else if (hot) {
			fill(x, y, w, h, HoloColors.ROW_HOT, Z_ROW)
		}
		if (hot) frameRect(x, y, w, h, 1, HoloColors.HOVER, Z_HOVER)
	}

	/**
	 * A button. Hover brightens the fill and draws a bright outline. A disabled button is grey and
	 * ignores clicks. [id] is the region name used by the QA harness (defaults to [label]).
	 */
	fun button(
		x: Int,
		y: Int,
		w: Int,
		h: Int,
		label: String,
		base: Int,
		enabled: Boolean = true,
		id: String = "",
		textColor: Int = HoloColors.TEXT,
		bold: Boolean = false,
		onClick: (Int) -> Unit,
	) {
		val idx = panel.addRegion(x, y, w, h, enabled, id.ifEmpty { label }, onClick)
		val hot = enabled && idx == panel.hoveredIndex
		val fillColor = when {
			!enabled -> HoloColors.BTN_DISABLED
			panel.isFlashing(idx) -> HoloColors.brighten(base, 0.6f)
			hot -> HoloColors.brighten(base, 0.3f)
			else -> base
		}
		fill(x, y, w, h, fillColor)
		frameRect(x, y, w, h, 1, HoloColors.EDGE)
		if (hot) frameRect(x, y, w, h, 1, HoloColors.HOVER, Z_HOVER)
		val color = if (enabled) textColor else HoloColors.DIM
		text(x + w / 2, y + (h - 9) / 2 + 1, label, color, Align.CENTER, bold)
	}

	/**
	 * A full-bright textured quad covering (x, y, w, h) in panel pixels. [texture] is a full path such
	 * as textures/gui/moab_thumb.png. Drawn through a cutout entity render type, so it is depth-tested.
	 */
	fun image(x: Int, y: Int, w: Int, h: Int, texture: ResourceLocation) {
		val color = tint(0xFFFFFFFF.toInt())
		pose.pushPose()
		pose.translate(0f, 0f, Z_HOVER)
		val p = pose.last()
		val vc = buffers.getBuffer(RenderType.entityCutout(texture))
		val x0 = x.toFloat()
		val y0 = y.toFloat()
		val x1 = (x + w).toFloat()
		val y1 = (y + h).toFloat()
		imageVertex(vc, p, x0, y0, 0f, 0f, color)
		imageVertex(vc, p, x0, y1, 0f, 1f, color)
		imageVertex(vc, p, x1, y1, 1f, 1f, color)
		imageVertex(vc, p, x1, y0, 1f, 0f, color)
		pose.popPose()
	}

	private fun imageVertex(vc: VertexConsumer, p: PoseStack.Pose, x: Float, y: Float, u: Float, v: Float, color: Int) {
		vc.addVertex(p, x, y, 0f)
			.setColor(color)
			.setUv(u, v)
			.setOverlay(OverlayTexture.NO_OVERLAY)
			.setLight(LightTexture.FULL_BRIGHT)
			.setNormal(p, 0f, 0f, 1f)
	}

	fun cursor(x: Float, y: Float) {
		val cx = x.roundToInt()
		val cy = y.roundToInt()
		fill(cx - 3, cy - 3, 7, 7, HoloColors.CURSOR, Z_CURSOR)
		fill(cx - 2, cy - 2, 5, 5, HoloColors.CYAN, Z_CURSOR)
	}

	companion object {
		private val WHITE: ResourceLocation = ResourceLocation.fromNamespaceAndPath("realistic_tnt", "textures/misc/holo_white.png")
		const val Z_ROW = 0.1f
		const val Z_FILL = 0.2f
		const val Z_HOVER = 0.3f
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
