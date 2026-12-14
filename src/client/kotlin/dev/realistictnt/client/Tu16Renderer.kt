package dev.realistictnt.client

import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.math.Axis
import dev.realistictnt.Tu16BomberEntity
import net.minecraft.client.renderer.MultiBufferSource
import net.minecraft.client.renderer.entity.EntityRenderer
import net.minecraft.client.renderer.entity.EntityRendererProvider
import net.minecraft.client.renderer.texture.OverlayTexture
import net.minecraft.resources.ResourceLocation

/**
 * Draws the Tupolev Tu-16 Badger jet bomber delivering the RDS-37.
 */
class Tu16Renderer(context: EntityRendererProvider.Context) : EntityRenderer<Tu16BomberEntity>(context) {

	private val model: Tu16Model = Tu16Model(context.bakeLayer(Tu16Model.LAYER))

	init {
		shadowRadius = 0.0f
	}

	override fun getTextureLocation(entity: Tu16BomberEntity): ResourceLocation = Tu16Model.TEXTURE

	override fun render(
		entity: Tu16BomberEntity,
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
		poseStack.scale(-Tu16Model.UNITS_PER_METRE, -Tu16Model.UNITS_PER_METRE, Tu16Model.UNITS_PER_METRE)
		model.setupAnim(entity, 0.0f, 0.0f, entity.tickCount + partialTick, 0.0f, 0.0f)
		model.renderToBuffer(
			poseStack,
			bufferSource.getBuffer(model.renderType(Tu16Model.TEXTURE)),
			packedLight,
			OverlayTexture.NO_OVERLAY,
		)
		poseStack.popPose()
		poseStack.popPose()
		super.render(entity, entityYaw, partialTick, poseStack, bufferSource, packedLight)
	}
}
