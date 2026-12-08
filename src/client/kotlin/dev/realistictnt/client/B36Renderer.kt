package dev.realistictnt.client

import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.math.Axis
import dev.realistictnt.B36BomberEntity
import net.minecraft.client.renderer.SubmitNodeCollector
import net.minecraft.client.renderer.entity.EntityRenderer
import net.minecraft.client.renderer.entity.EntityRendererProvider
import net.minecraft.client.renderer.state.level.CameraRenderState
import net.minecraft.client.renderer.texture.OverlayTexture
import net.minecraft.world.phys.AABB

/**
 * Draws the Convair B-36 Peacemaker delivering the Mk 16.
 */
class B36Renderer(context: EntityRendererProvider.Context) :
	EntityRenderer<B36BomberEntity, Tu16RenderState>(context) {

	private val model: B36Model = B36Model(context.bakeLayer(B36Model.LAYER))

	init {
		shadowRadius = 0.0f
	}

	override fun createRenderState(): Tu16RenderState = Tu16RenderState()

	override fun getBoundingBoxForCulling(entity: B36BomberEntity, partialTick: Float): AABB =
		super.getBoundingBoxForCulling(entity, partialTick).inflate(45.0, 20.0, 45.0)

	override fun extractRenderState(entity: B36BomberEntity, state: Tu16RenderState, partialTick: Float) {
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
		poseStack.scale(-B36Model.UNITS_PER_METRE, -B36Model.UNITS_PER_METRE, B36Model.UNITS_PER_METRE)
		model.setupAnim(state)
		submitNodeCollector.submitModel(
			model,
			state,
			poseStack,
			model.renderType(B36Model.TEXTURE),
			state.lightCoords,
			OverlayTexture.NO_OVERLAY,
			state.outlineColor,
		)
		poseStack.popPose()
		poseStack.popPose()
		super.submit(state, poseStack, submitNodeCollector, cameraState)
	}
}
