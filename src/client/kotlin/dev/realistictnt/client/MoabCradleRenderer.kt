package dev.realistictnt.client

import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.math.Axis
import dev.realistictnt.MoabCradleEntity
import dev.realistictnt.MoabPart
import dev.realistictnt.ModContent
import dev.realistictnt.ThreeBlockOrdnanceBlock
import dev.realistictnt.core.OrdnanceRegistry
import net.minecraft.client.renderer.MultiBufferSource
import net.minecraft.client.renderer.block.BlockRenderDispatcher
import net.minecraft.client.renderer.entity.EntityRenderer
import net.minecraft.client.renderer.entity.EntityRendererProvider
import net.minecraft.client.renderer.texture.OverlayTexture
import net.minecraft.client.renderer.texture.TextureAtlas
import net.minecraft.core.Direction
import net.minecraft.resources.ResourceLocation

/**
 * The empty MOAB cradle left under its extraction chute after separation: a flat pallet with the
 * canopy hanging above it on rigging struts.
 */
class MoabCradleRenderer(context: EntityRendererProvider.Context) : EntityRenderer<MoabCradleEntity>(context) {
	private val blockRenderer: BlockRenderDispatcher = context.blockRenderDispatcher
	private val parts = MoabDeliveryParts(blockRenderer)

	init {
		shadowRadius = 1.2f
	}

	override fun getTextureLocation(entity: MoabCradleEntity): ResourceLocation = TextureAtlas.LOCATION_BLOCKS

	override fun render(
		entity: MoabCradleEntity,
		entityYaw: Float,
		partialTick: Float,
		poseStack: PoseStack,
		bufferSource: MultiBufferSource,
		packedLight: Int,
	) {
		val block = when (entity.ordnanceId) {
			OrdnanceRegistry.TROCANO.id -> ModContent.TROCANO
			OrdnanceRegistry.RDS37.id -> ModContent.RDS37
			OrdnanceRegistry.CASTLE_BRAVO.id -> ModContent.CASTLE_BRAVO
			OrdnanceRegistry.GBU43.id -> ModContent.GBU43
			else -> ModContent.MOAB
		}
		val chuteState = block.defaultBlockState()
			.setValue(ThreeBlockOrdnanceBlock.FACING, Direction.NORTH)
			.setValue(ThreeBlockOrdnanceBlock.PART, MoabPart.PARACHUTE)

		poseStack.pushPose()
		// Same convention as the bomb: local -Z is the heading, +Z is aft.
		poseStack.mulPose(Axis.YP.rotationDegrees(180.0f - entity.cradleYaw()))
		// Pallet: a flat frame with the bomb's footprint, bottom at the entity origin.
		parts.renderBox(parts.metal, poseStack, bufferSource, packedLight, 0.0f, 0.06f, 0.0f, 1.3f, 0.12f, 3.5f)
		// Canopy above the pallet, on four struts from the pallet corners.
		val canopyY = 6.0f
		for (sx in listOf(-1.0f, 1.0f)) {
			for (sz in listOf(-1.0f, 1.0f)) {
				parts.renderStrut(
					parts.metal, poseStack, bufferSource, packedLight,
					floatArrayOf(0.65f * sx, 0.12f, 1.75f * sz),
					floatArrayOf(0.9f * sx, canopyY - 0.1f, 0.0f),
					0.05f,
				)
			}
		}
		poseStack.pushPose()
		poseStack.translate(0.0f, canopyY, 0.0f)
		poseStack.scale(1.4f, 1.4f, 1.4f)
		poseStack.translate(-0.5f, 0.0f, -0.5f)
		blockRenderer.renderSingleBlock(chuteState, poseStack, bufferSource, packedLight, OverlayTexture.NO_OVERLAY)
		poseStack.popPose()

		poseStack.popPose()
		super.render(entity, entityYaw, partialTick, poseStack, bufferSource, packedLight)
	}
}
