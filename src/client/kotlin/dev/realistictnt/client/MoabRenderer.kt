package dev.realistictnt.client

import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.math.Axis
import dev.realistictnt.MoabBlock
import dev.realistictnt.MoabEntity
import dev.realistictnt.MoabPart
import dev.realistictnt.ModContent
import net.minecraft.client.renderer.MultiBufferSource
import net.minecraft.client.renderer.block.BlockRenderDispatcher
import net.minecraft.client.renderer.entity.EntityRenderer
import net.minecraft.client.renderer.entity.EntityRendererProvider
import net.minecraft.client.renderer.texture.OverlayTexture
import net.minecraft.client.renderer.texture.TextureAtlas
import net.minecraft.core.Direction
import net.minecraft.resources.ResourceLocation
import net.minecraft.world.level.block.state.BlockState

/**
 * Renders the 3-block Ivy Mike device: a finless, domed steel cylinder. Placed bombs sit horizontally
 * with TNT swell/flash. An air drop lies on its cradle while the extraction chute pulls it out of the
 * ramp, then pitches nose-down on freefall with an optional small drogue. The shape comes from the
 * block models; the freefall (_AIR) models are the same hull, centred on the pitch pivot.
 */
class MoabRenderer(context: EntityRendererProvider.Context) : EntityRenderer<MoabEntity>(context) {
	private val blockRenderer: BlockRenderDispatcher = context.blockRenderDispatcher
	private val parts = MoabDeliveryParts(blockRenderer)

	init {
		shadowRadius = 0.7f
	}

	override fun getTextureLocation(entity: MoabEntity): ResourceLocation = TextureAtlas.LOCATION_BLOCKS

	override fun render(
		entity: MoabEntity,
		entityYaw: Float,
		partialTick: Float,
		poseStack: PoseStack,
		bufferSource: MultiBufferSource,
		packedLight: Int,
	) {
		val aerial = entity.isAerial()
		val freefall = entity.stage() == MoabEntity.Stage.FREEFALL
		val pitch = entity.pitchFraction().coerceIn(0.0f, 1.0f)
		val parachute = entity.hasParachute()
		val fuse = (entity.fuse().toFloat() - partialTick).coerceAtLeast(0.0f)
		val yaw = entity.bombYaw()

		// Always orient block models with Direction.NORTH so we apply continuous entity yaw rotation.
		val base = ModContent.MOAB.defaultBlockState().setValue(MoabBlock.FACING, Direction.NORTH)
		val useFins = aerial && freefall
		val noseState = base.setValue(MoabBlock.PART, if (useFins) MoabPart.NOSE_AIR else MoabPart.NOSE)
		val coreState = base.setValue(MoabBlock.PART, if (useFins) MoabPart.CORE_AIR else MoabPart.CORE)
		val tailState = base.setValue(MoabBlock.PART, if (useFins) MoabPart.TAIL_AIR else MoabPart.TAIL)
		val chuteState = base.setValue(MoabBlock.PART, MoabPart.PARACHUTE)

		poseStack.pushPose()
		// Block models orient nose toward -Z (NORTH, yaw=180), so 180 - yaw maps yaw to world XZ.
		// In this frame -Z is the nose (the heading) and +Z is aft, toward the ramp.
		poseStack.mulPose(Axis.YP.rotationDegrees(180.0f - yaw))

		if (aerial) {
			poseStack.pushPose()
			poseStack.translate(0.0f, 0.5f + pitch, 0.0f)
			poseStack.mulPose(Axis.XP.rotationDegrees(-90.0f * pitch))
			poseStack.translate(-0.5f, -0.5f, -0.5f)
			renderHullParts(noseState, coreState, tailState, poseStack, bufferSource, packedLight, lit = false)
			poseStack.popPose()

			if (freefall) {
				if (parachute) {
					// Small stabilising drogue above the tail, which points up once the bomb is nose-down.
					poseStack.pushPose()
					poseStack.translate(0.0f, 2.9f, 0.0f)
					poseStack.scale(0.6f, 0.6f, 0.6f)
					poseStack.translate(-0.5f, 0.0f, -0.5f)
					blockRenderer.renderSingleBlock(chuteState, poseStack, bufferSource, packedLight, OverlayTexture.NO_OVERLAY)
					poseStack.popPose()
				}
			} else {
				renderExtraction(chuteState, poseStack, bufferSource, packedLight)
			}
		} else {
			if (fuse < 10.0f) {
				val swell = MoabDeliveryParts.tntSwellScale(fuse)
				poseStack.scale(swell, swell, swell)
			}
			poseStack.translate(-0.5f, 0.0f, -0.5f)
			renderHullParts(
				noseState,
				coreState,
				tailState,
				poseStack,
				bufferSource,
				packedLight,
				lit = MoabDeliveryParts.isTntLit(fuse),
			)
		}

		poseStack.popPose()
		super.render(entity, entityYaw, partialTick, poseStack, bufferSource, packedLight)
	}

	/**
	 * Cradle pallet under the bomb, and the extraction chute trailing aft with its rigging. The bomb's
	 * entity origin is the bottom of its hull; the hull spans y 0..1 and z -1.5..1.5 (nose at -Z).
	 */
	private fun renderExtraction(
		chuteState: BlockState,
		poseStack: PoseStack,
		bufferSource: MultiBufferSource,
		light: Int,
	) {
		parts.renderBox(parts.metal, poseStack, bufferSource, light, 0.0f, -0.06f, 0.0f, 1.3f, 0.12f, 3.5f)
		val canopyCenter = floatArrayOf(0.0f, 3.2f, 5.6f)
		parts.renderStrut(parts.metal, poseStack, bufferSource, light, floatArrayOf(-0.5f, 0.9f, 1.4f), canopyCenter.withX(-0.9f), 0.05f)
		parts.renderStrut(parts.metal, poseStack, bufferSource, light, floatArrayOf(0.5f, 0.9f, 1.4f), canopyCenter.withX(0.9f), 0.05f)
		poseStack.pushPose()
		poseStack.translate(canopyCenter[0], canopyCenter[1], canopyCenter[2])
		poseStack.scale(1.4f, 1.4f, 1.4f)
		poseStack.translate(-0.5f, 0.0f, -0.5f)
		blockRenderer.renderSingleBlock(chuteState, poseStack, bufferSource, light, OverlayTexture.NO_OVERLAY)
		poseStack.popPose()
	}

	private fun FloatArray.withX(x: Float): FloatArray = floatArrayOf(x, this[1], this[2])

	private fun renderHullParts(
		noseState: BlockState,
		coreState: BlockState,
		tailState: BlockState,
		poseStack: PoseStack,
		bufferSource: MultiBufferSource,
		packedLight: Int,
		lit: Boolean,
	) {
		MoabDeliveryParts.renderBlockPart(blockRenderer, coreState, poseStack, bufferSource, packedLight, lit, 0.0f)
		MoabDeliveryParts.renderBlockPart(blockRenderer, noseState, poseStack, bufferSource, packedLight, lit, -1.0f)
		MoabDeliveryParts.renderBlockPart(blockRenderer, tailState, poseStack, bufferSource, packedLight, lit, 1.0f)
	}
}
