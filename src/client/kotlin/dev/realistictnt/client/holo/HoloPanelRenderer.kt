package dev.realistictnt.client.holo

import com.mojang.blaze3d.vertex.ByteBufferBuilder
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext
import net.minecraft.client.Minecraft
import net.minecraft.client.renderer.MultiBufferSource

/**
 * Draws the open panel from WorldRenderEvents.AFTER_TRANSLUCENT using a dedicated BufferSource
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

	fun onAfterTranslucent(ctx: WorldRenderContext) {
		val panel = HoloPanelController.current ?: return
		val mc = Minecraft.getInstance()
		if (mc.screen != null || mc.isPaused) return
		val player = mc.player ?: return
		val pose = ctx.matrixStack() ?: return
		val consumers = buffers()
		val cam = ctx.camera().position
		val partial = ctx.tickCounter().getGameTimeDeltaPartialTick(false)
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
			val ui = HoloUi(panel, mc.font, pose, consumers, eased)
			panel.regions.clear()
			panel.build(ui)
			if (hit != null) ui.cursor(hit.x, hit.y)
			consumers.endBatch()
		} finally {
			pose.popPose()
		}
	}

	fun close() {
		dedicatedBuffers = null
		byteBuffer?.close()
		byteBuffer = null
	}
}
