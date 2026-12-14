package dev.realistictnt.client

import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.math.Axis
import dev.realistictnt.B36BomberEntity
import net.minecraft.client.renderer.MultiBufferSource
import net.minecraft.client.renderer.entity.EntityRenderer
import net.minecraft.client.renderer.entity.EntityRendererProvider
import net.minecraft.client.renderer.texture.OverlayTexture
import net.minecraft.resources.ResourceLocation

/**
 * Draws the Convair B-36 Peacemaker delivering the Mk 16.
 */
class B36Renderer(context: EntityRendererProvider.Context) : EntityRenderer<B36BomberEntity>(context) {

	private val model: B36Model = B36Model(context.bakeLayer(B36Model.LAYER))

	init {
		shadowRadius = 0.0f
	}

	override fun getTextureLocation(entity: B36BomberEntity): ResourceLocation = B36Model.TEXTURE

	override fun render(
		entity: B36BomberEntity,
		entityYaw: Float,
		partialTick: Float,
		poseStack: PoseStack,
		bufferSource: MultiBufferSource,
		packedLight: Int,
	) {
		poseStack.pushPose()
		// Model nose is +Z; forward for entity yaw is (-sin yaw, cos yaw).
		poseStack.mulPose(Axis.YP.rotationDegrees(-entity.planeYaw()))
		poseStack.pushPose()
		poseStack.scale(-B36Model.UNITS_PER_METRE, -B36Model.UNITS_PER_METRE, B36Model.UNITS_PER_METRE)
		model.setupAnim(entity, 0.0f, 0.0f, entity.tickCount + partialTick, 0.0f, 0.0f)
		model.renderToBuffer(
			poseStack,
			bufferSource.getBuffer(model.renderType(B36Model.TEXTURE)),
			packedLight,
			OverlayTexture.NO_OVERLAY,
		)
		poseStack.popPose()
		poseStack.popPose()
		super.render(entity, entityYaw, partialTick, poseStack, bufferSource, packedLight)
	}
}
