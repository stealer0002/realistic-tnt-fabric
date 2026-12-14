package dev.realistictnt.client

import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.blaze3d.vertex.VertexConsumer
import com.mojang.math.Axis
import dev.realistictnt.StukaEntity
import net.minecraft.client.renderer.MultiBufferSource
import net.minecraft.client.renderer.RenderType
import net.minecraft.client.renderer.entity.EntityRenderer
import net.minecraft.client.renderer.entity.EntityRendererProvider
import net.minecraft.client.renderer.texture.OverlayTexture
import net.minecraft.resources.ResourceLocation

/**
 * Draws the Junkers Ju 87 B Stuka dive bomber with synced yaw, dive pitch, roll-in bank,
 * animated dive brakes, spinning 3-blade propeller, and motion-blur disc.
 */
class StukaRenderer(context: EntityRendererProvider.Context) : EntityRenderer<StukaEntity>(context) {

	private val model: StukaModel = StukaModel(context.bakeLayer(StukaModel.LAYER))

	init {
		shadowRadius = 0.0f
	}

	override fun getTextureLocation(entity: StukaEntity): ResourceLocation = StukaModel.TEXTURE

	override fun render(
		entity: StukaEntity,
		entityYaw: Float,
		partialTick: Float,
		poseStack: PoseStack,
		bufferSource: MultiBufferSource,
		packedLight: Int,
	) {
		poseStack.pushPose()
		// Model nose is +Z; +XP pitches +Z downward (matching positive StukaEntity.pitchDeg);
		// +ZP rolls around the pitched fuselage axis.
		poseStack.mulPose(Axis.YP.rotationDegrees(-entity.planeYaw()))
		poseStack.mulPose(Axis.XP.rotationDegrees(entity.pitchDeg()))
		poseStack.mulPose(Axis.ZP.rotationDegrees(entity.rollDeg()))
		poseStack.pushPose()
		poseStack.scale(-StukaModel.UNITS_PER_METRE, -StukaModel.UNITS_PER_METRE, StukaModel.UNITS_PER_METRE)
		model.setupAnim(entity, 0.0f, 0.0f, entity.tickCount + partialTick, 0.0f, 0.0f)
		model.renderToBuffer(
			poseStack,
			bufferSource.getBuffer(model.renderType(StukaModel.TEXTURE)),
			packedLight,
			OverlayTexture.NO_OVERLAY,
		)
		poseStack.popPose()
		renderPropDisc(poseStack, bufferSource, packedLight)
		poseStack.popPose()
		super.render(entity, entityYaw, partialTick, poseStack, bufferSource, packedLight)
	}

	private fun renderPropDisc(poseStack: PoseStack, bufferSource: MultiBufferSource, light: Int) {
		val r = StukaModel.PROP_RADIUS + 0.1f
		val u0 = StukaModel.DISC_U / 512.0f
		val u1 = (StukaModel.DISC_U + StukaModel.DISC_SIZE) / 512.0f
		val v0 = StukaModel.DISC_V / 512.0f
		val v1 = (StukaModel.DISC_V + StukaModel.DISC_SIZE) / 512.0f
		val y = 0.05f
		val z = StukaModel.PROP_Z + 0.05f
		val vc = bufferSource.getBuffer(RenderType.entityTranslucent(StukaModel.TEXTURE))
		val p = poseStack.last()
		discVertex(vc, p, -r, y - r, z, u0, v1, light)
		discVertex(vc, p, r, y - r, z, u1, v1, light)
		discVertex(vc, p, r, y + r, z, u1, v0, light)
		discVertex(vc, p, -r, y + r, z, u0, v0, light)
	}

	private fun discVertex(
		vc: VertexConsumer,
		p: PoseStack.Pose,
		x: Float,
		y: Float,
		z: Float,
		u: Float,
		v: Float,
		light: Int,
	) {
		vc.addVertex(p, x, y, z)
			.setColor(-1)
			.setUv(u, v)
			.setOverlay(OverlayTexture.NO_OVERLAY)
			.setLight(light)
			.setNormal(p, 0f, 0f, 1f)
	}
}
