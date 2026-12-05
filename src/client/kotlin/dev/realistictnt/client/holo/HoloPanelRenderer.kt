package dev.realistictnt.client.holo

import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.Minecraft

/**
 * Draws the open panel from the level's COLLECT_SUBMITS hook. The pose stack at that point carries
 * only the camera rotation, so each panel is placed by translating by (origin - camera), exactly as
 * vanilla block entities are. The same [HoloPanel.worldMatrix] is used for hover testing.
 */
object HoloPanelRenderer {
	fun onCollectSubmits(ctx: LevelRenderContext) {
		val panel = HoloPanelController.current ?: return
		val mc = Minecraft.getInstance()
		val player = mc.player ?: return
		val cam = ctx.levelState().cameraRenderState.pos
		val partial = mc.deltaTracker.getGameTimeDeltaPartialTick(false)
		val eye = player.getEyePosition(partial)
		val dir = player.getViewVector(partial)

		val hit = panel.hit(eye, dir, cam)
		panel.hoveredIndex = if (hit != null) panel.regionAt(hit.x, hit.y) else -1

		val pose = ctx.poseStack()
		pose.pushPose()
		pose.mulPose(panel.worldMatrix(cam))
		val ui = HoloUi(panel, mc.font, pose, ctx.submitNodeCollector())
		panel.regions.clear()
		panel.build(ui)
		if (hit != null) ui.cursor(hit.x, hit.y)
		pose.popPose()
	}
}
