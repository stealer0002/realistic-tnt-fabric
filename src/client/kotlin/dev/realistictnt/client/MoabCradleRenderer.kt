package dev.realistictnt.client

import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.math.Axis
import dev.realistictnt.MoabCradleEntity
import dev.realistictnt.MoabPart
import dev.realistictnt.ModContent
import dev.realistictnt.ThreeBlockOrdnanceBlock
import dev.realistictnt.core.OrdnanceRegistry
import net.minecraft.client.renderer.SubmitNodeCollector
import net.minecraft.client.renderer.block.BlockModelRenderState
import net.minecraft.client.renderer.block.BlockModelResolver
import net.minecraft.client.renderer.entity.EntityRenderer
import net.minecraft.client.renderer.entity.EntityRendererProvider
import net.minecraft.client.renderer.entity.TntRenderer
import net.minecraft.client.renderer.entity.state.EntityRenderState
import net.minecraft.client.renderer.state.level.CameraRenderState
import net.minecraft.client.renderer.texture.OverlayTexture
import net.minecraft.core.Direction
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.phys.AABB

class MoabCradleRenderState : EntityRenderState() {
	var yaw: Float = 0.0f
	var ordnanceId: String = OrdnanceRegistry.MOAB.id
	val metalModel: BlockModelRenderState = BlockModelRenderState()
	val canopyModel: BlockModelRenderState = BlockModelRenderState()
}

/**
 * The empty MOAB cradle left under its extraction chute after separation: a flat pallet with the
 * canopy hanging above it on rigging struts.
 */
class MoabCradleRenderer(context: EntityRendererProvider.Context) : EntityRenderer<MoabCradleEntity, MoabCradleRenderState>(context) {
	private val blockModelResolver: BlockModelResolver = context.blockModelResolver
	private val parts = MoabDeliveryParts(blockModelResolver)

	init {
		shadowRadius = 1.2f
	}

	override fun createRenderState(): MoabCradleRenderState = MoabCradleRenderState()

	override fun getBoundingBoxForCulling(entity: MoabCradleEntity, partialTick: Float): AABB =
		super.getBoundingBoxForCulling(entity, partialTick).inflate(4.0, 8.0, 4.0)

	override fun extractRenderState(entity: MoabCradleEntity, state: MoabCradleRenderState, partialTick: Float) {
		super.extractRenderState(entity, state, partialTick)
		state.yaw = entity.cradleYaw()
		state.ordnanceId = entity.ordnanceId
		// The canopy must match the bomb that was dropped, or it visibly changes mid-drop.
		val block = when (entity.ordnanceId) {
			OrdnanceRegistry.TROCANO.id -> ModContent.TROCANO
			OrdnanceRegistry.RDS37.id -> ModContent.RDS37
			OrdnanceRegistry.CASTLE_BRAVO.id -> ModContent.CASTLE_BRAVO
			OrdnanceRegistry.GBU43.id -> ModContent.GBU43
			else -> ModContent.MOAB
		}
		val chute = block.defaultBlockState()
			.setValue(ThreeBlockOrdnanceBlock.FACING, Direction.NORTH)
			.setValue(ThreeBlockOrdnanceBlock.PART, MoabPart.PARACHUTE)
		blockModelResolver.update(state.metalModel, Blocks.IRON_BLOCK.defaultBlockState(), TntRenderer.BLOCK_DISPLAY_CONTEXT)
		blockModelResolver.update(state.canopyModel, chute, TntRenderer.BLOCK_DISPLAY_CONTEXT)
	}

	override fun submit(
		state: MoabCradleRenderState,
		poseStack: PoseStack,
		submitNodeCollector: SubmitNodeCollector,
		cameraState: CameraRenderState,
	) {
		poseStack.pushPose()
		// Same convention as the bomb: local -Z is the heading, +Z is aft.
		poseStack.rotateDegrees(Axis.YP, 180.0f - state.yaw)
		val light = state.lightCoords
		val outline = state.outlineColor
		// Pallet: a flat frame with the bomb's footprint, bottom at the entity origin.
		parts.submitBox(state.metalModel, poseStack, submitNodeCollector, light, outline, 0.0f, 0.06f, 0.0f, 1.3f, 0.12f, 3.5f)
		// Canopy above the pallet, on four struts from the pallet corners.
		val canopyY = 6.0f
		for (sx in listOf(-1.0f, 1.0f)) {
			for (sz in listOf(-1.0f, 1.0f)) {
				parts.submitStrut(
					state.metalModel, poseStack, submitNodeCollector, light, outline,
					floatArrayOf(0.65f * sx, 0.12f, 1.75f * sz),
					floatArrayOf(0.9f * sx, canopyY - 0.1f, 0.0f),
					0.05f,
				)
			}
		}
		if (!state.canopyModel.isEmpty) {
			poseStack.pushPose()
			poseStack.translate(0.0f, canopyY, 0.0f)
			poseStack.scale(1.4f, 1.4f, 1.4f)
			poseStack.translate(-0.5f, 0.0f, -0.5f)
			state.canopyModel.submit(poseStack, submitNodeCollector, light, OverlayTexture.NO_OVERLAY, outline)
			poseStack.popPose()
		}

		poseStack.popPose()
		super.submit(state, poseStack, submitNodeCollector, cameraState)
	}
}
