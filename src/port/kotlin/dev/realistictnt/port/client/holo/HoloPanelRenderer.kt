package dev.realistictnt.port.client.holo

import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext
import net.minecraft.client.Minecraft
import net.minecraft.client.renderer.MultiBufferSource

/**
 * Draws the open world-space holographic panel during WorldRenderEvents.AFTER_TRANSLUCENT.
 */
object HoloPanelRenderer {
	fun onAfterTranslucent(ctx: WorldRenderContext) {
		val panel = HoloPanelController.current ?: return
		val mc = Minecraft.getInstance()
		val player = mc.player ?: return
		val pose = ctx.matrixStack() ?: return
		val consumers = ctx.consumers() ?: return
		val cam = ctx.camera().position
		val partial = ctx.tickCounter().getGameTimeDeltaPartialTick(false)
		val eye = player.getEyePosition(partial)
		val dir = player.getViewVector(partial)

		val hit = panel.hit(eye, dir, cam)
		panel.hoveredIndex = if (hit != null) panel.regionAt(hit.x, hit.y) else -1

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
		val ui = HoloUi(panel, mc.font, pose, consumers, eased)
		panel.regions.clear()
		panel.build(ui)
		if (hit != null) ui.cursor(hit.x, hit.y)
		if (consumers is MultiBufferSource.BufferSource) {
			consumers.endBatch()
		}
		pose.popPose()
	}
}
