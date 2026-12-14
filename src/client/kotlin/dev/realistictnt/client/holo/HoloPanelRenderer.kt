package dev.realistictnt.client.holo

import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.blaze3d.vertex.ByteBufferBuilder
import com.mojang.blaze3d.vertex.PoseStack
import dev.realistictnt.client.IrisCloudCompat
import net.minecraft.client.gui.GuiGraphics
import net.minecraft.world.phys.Vec3
import org.joml.Matrix4f
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext
import net.minecraft.client.Minecraft
import net.minecraft.client.renderer.MultiBufferSource

/**
 * Captures the open panel at AFTER_TRANSLUCENT. With Iris the notebook is drawn after world compositing.
 * Uses a dedicated BufferSource
 * so shared world render batches are never flushed prematurely. The pose stack at that point
 * carries only the camera rotation, so each panel is placed by translating by (origin - camera),
 * exactly as vanilla block entities are. The same [HoloPanel.worldMatrix] is used for hover testing.
 *
 * The open animation scales the drawing from [HoloLayout.OPEN_SCALE_FROM] to 1 about the panel
 * centre and fades it in over [HoloLayout.OPEN_TICKS] ticks. It is render-only: hit testing uses the
 * final size.
 */
object HoloPanelRenderer {
	private const val BUFFER_CAPACITY_BYTES = 65536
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

	private data class Frame(
		val panel: HoloPanel, val pose: PoseStack, val cam: Vec3, val partial: Float,
		val projection: Matrix4f, val modelView: Matrix4f,
	)
	private var pending: Frame? = null

	fun onAfterTranslucent(ctx: WorldRenderContext) {
		pending = null
		val panel = HoloPanelController.current ?: return
		val mc = Minecraft.getInstance()
		if (mc.screen != null || mc.isPaused || mc.player == null) return
		val pose = ctx.matrixStack() ?: return
		val cam = ctx.camera().position
		val partial = ctx.tickCounter().getGameTimeDeltaPartialTick(false)
		if (panel is TacticalRemotePanel && !mc.options.hideGui && IrisCloudCompat.active()) {
			// Bliss can replace translucent geometry over sky. Keep the camera transform, never the live stack.
			val copy = PoseStack()
			copy.last().pose().set(pose.last().pose())
			copy.last().normal().set(pose.last().normal())
			pending = Frame(panel, copy, cam, partial, notebookProjection(ctx.projectionMatrix()),
				Matrix4f(RenderSystem.getModelViewMatrix()))
			return
		}
		draw(panel, pose, cam, partial, false)
	}

	// Preserve x/y/w for ray picking, mapping world depth to the nearest eighth of GUI depth.
	fun notebookProjection(world: Matrix4f): Matrix4f =
		Matrix4f().translation(0f, 0f, -0.875f).scale(1f, 1f, 0.125f).mul(world)

	fun onHud(gui: GuiGraphics) {
		val frame = pending ?: return
		pending = null
		val mc = Minecraft.getInstance()
		if (frame.panel !== HoloPanelController.current || mc.screen != null || mc.isPaused) return
		gui.flush()
		val projection = Matrix4f(RenderSystem.getProjectionMatrix())
		val sorting = RenderSystem.getVertexSorting()
		val stack = RenderSystem.getModelViewStack()
		stack.pushMatrix()
		try {
			stack.set(frame.modelView)
			RenderSystem.applyModelViewMatrix()
			// Sort planar UI layers by local Z, just like other HUD elements.
			RenderSystem.setProjectionMatrix(frame.projection, sorting)
			draw(frame.panel, frame.pose, frame.cam, frame.partial, true)
		} finally {
			stack.popMatrix()
			RenderSystem.applyModelViewMatrix()
			RenderSystem.setProjectionMatrix(projection, sorting)
		}
	}

	private fun draw(panel: HoloPanel, pose: PoseStack, cam: Vec3, partial: Float, highContrast: Boolean) {
		val mc = Minecraft.getInstance()
		val player = mc.player ?: return
		val consumers = buffers()
		val eye = player.getEyePosition(partial)
		val dir = player.getViewVector(partial)

		val hit = panel.hit(eye, dir, cam)
		panel.hoveredIndex = if (hit != null) panel.regionAt(hit.x, hit.y) else -1

		// Open animation: smoothstep from 0 to 1 over OPEN_TICKS, applied to scale and alpha.
		val progress = ((panel.tick.toFloat() + partial) / HoloLayout.OPEN_TICKS).coerceIn(0f, 1f)
		val eased = progress * progress * (3f - 2f * progress)
		val scale = HoloLayout.OPEN_SCALE_FROM + (1f - HoloLayout.OPEN_SCALE_FROM) * eased

		val w = panel.widthPx / 2f
		val h = panel.heightPx / 2f
		pose.pushPose()
		pose.mulPose(panel.worldMatrix(cam))
		pose.translate(w, h, 0f)
		pose.scale(scale, scale, 1f)
		pose.translate(-w, -h, 0f)
		try {
			val ui = HoloUi(panel, mc.font, pose, consumers, eased, highContrast)
			panel.regions.clear()
			panel.build(ui)
			if (hit != null) ui.cursor(hit.x, hit.y)
			consumers.endBatch()
		} finally {
			pose.popPose()
		}
	}

	fun close() {
		pending = null
		dedicatedBuffers = null
		byteBuffer?.close()
		byteBuffer = null
	}
}
