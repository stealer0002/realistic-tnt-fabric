package dev.realistictnt.client

import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.math.Axis
import dev.realistictnt.Tu16BomberEntity
import net.minecraft.client.renderer.SubmitNodeCollector
import net.minecraft.client.renderer.entity.EntityRenderer
import net.minecraft.client.renderer.entity.EntityRendererProvider
import net.minecraft.client.renderer.state.level.CameraRenderState
import net.minecraft.client.renderer.texture.OverlayTexture
import net.minecraft.world.phys.AABB

/**
 * Draws the Tupolev Tu-16 Badger jet bomber delivering the RDS-37.
 */
class Tu16Renderer(context: EntityRendererProvider.Context) :
	EntityRenderer<Tu16BomberEntity, Tu16RenderState>(context) {

	private val model: Tu16Model = Tu16Model(context.bakeLayer(Tu16Model.LAYER))

	init {
		shadowRadius = 0.0f
	}

	override fun createRenderState(): Tu16RenderState = Tu16RenderState()

	override fun getBoundingBoxForCulling(entity: Tu16BomberEntity, partialTick: Float): AABB =
		super.getBoundingBoxForCulling(entity, partialTick).inflate(30.0, 20.0, 30.0)

	override fun extractRenderState(entity: Tu16BomberEntity, state: Tu16RenderState, partialTick: Float) {
		super.extractRenderState(entity, state, partialTick)
		state.yawDeg = entity.planeYaw()
		state.ageInTicks = entity.tickCount + partialTick
	}

	override fun submit(
		state: Tu16RenderState,
		poseStack: PoseStack,
		submitNodeCollector: SubmitNodeCollector,
		cameraState: CameraRenderState,
	) {
		poseStack.pushPose()
		// Model nose is +Z; forward for entity yaw is (-sin yaw, cos yaw).
		poseStack.rotateDegrees(Axis.YP, -state.yawDeg)
		poseStack.pushPose()
		poseStack.scale(-Tu16Model.UNITS_PER_METRE, -Tu16Model.UNITS_PER_METRE, Tu16Model.UNITS_PER_METRE)
		model.setupAnim(state)
		submitNodeCollector.submitModel(
			model,
			state,
			poseStack,
			model.renderType(Tu16Model.TEXTURE),
			state.lightCoords,
			OverlayTexture.NO_OVERLAY,
			state.outlineColor,
		)
		poseStack.popPose()
		poseStack.popPose()
		super.submit(state, poseStack, submitNodeCollector, cameraState)
	}
}
