package dev.realistictnt.client.holo

import dev.realistictnt.client.ClientPerfProfiler
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.Minecraft

/**
 * Draws the open panel from the level's COLLECT_SUBMITS hook. The pose stack at that point carries
 * only the camera rotation, so each panel is placed by translating by (origin - camera), exactly as
 * vanilla block entities are. The same [HoloPanel.worldMatrix] is used for hover testing.
 *
 * The open animation scales the drawing from [HoloLayout.OPEN_SCALE_FROM] to 1 about the panel
 * centre and fades it in over [HoloLayout.OPEN_TICKS] ticks. It is render-only: hit testing uses the
 * final size.
 */
object HoloPanelRenderer {
	fun onCollectSubmits(ctx: LevelRenderContext) {
		val panel = HoloPanelController.current ?: return
		val t0 = System.nanoTime()
		try {
			val mc = Minecraft.getInstance()
			val player = mc.player ?: return
			val cam = ctx.levelState().cameraRenderState.pos
			val partial = mc.deltaTracker.getGameTimeDeltaPartialTick(false)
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
			val pose = ctx.poseStack()
			pose.pushPose()
			pose.mulPose(panel.worldMatrix(cam))
			pose.translate(w, h, 0f)
			pose.scale(scale, scale, 1f)
			pose.translate(-w, -h, 0f)
			val ui = HoloUi(panel, mc.font, pose, ctx.submitNodeCollector(), eased)
			panel.regions.clear()
			panel.build(ui)
			if (hit != null) ui.cursor(hit.x, hit.y)
			pose.popPose()
		} finally {
			ClientPerfProfiler.recordHoloPanelNs(System.nanoTime() - t0)
		}
	}
}
