package dev.realistictnt.client

import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.math.Axis
import dev.realistictnt.CargoPlaneEntity
import net.minecraft.client.renderer.SubmitNodeCollector
import net.minecraft.client.renderer.entity.EntityRenderer
import net.minecraft.client.renderer.entity.EntityRendererProvider
import net.minecraft.client.renderer.entity.state.EntityRenderState
import net.minecraft.client.renderer.state.level.CameraRenderState
import net.minecraft.client.renderer.texture.OverlayTexture
import net.minecraft.world.phys.AABB

class CargoPlaneRenderState : EntityRenderState() {
	var yawDeg: Float = 0.0f
	var rampOpen: Float = 0.0f
}

/**
 * Draws the MC-130 model. The model is in metres, so the pose stack is scaled by 16 to turn
 * those units into blocks (ModelPart divides by 16 for pixel units).
 */
class CargoPlaneRenderer(context: EntityRendererProvider.Context) :
	EntityRenderer<CargoPlaneEntity, CargoPlaneRenderState>(context) {

	private val model: CargoPlaneModel = CargoPlaneModel(context.bakeLayer(CargoPlaneModel.LAYER))

	init {
		shadowRadius = 0.0f
	}

	override fun createRenderState(): CargoPlaneRenderState = CargoPlaneRenderState()

	/** The plane is 40 m wide; inflate so it is not culled when only a wing or the tail is on screen. */
	override fun getBoundingBoxForCulling(entity: CargoPlaneEntity, partialTick: Float): AABB =
		super.getBoundingBoxForCulling(entity, partialTick).inflate(30.0, 20.0, 30.0)

	override fun extractRenderState(entity: CargoPlaneEntity, state: CargoPlaneRenderState, partialTick: Float) {
		super.extractRenderState(entity, state, partialTick)
		state.yawDeg = entity.planeYaw()
		state.rampOpen = entity.rampOpen()
		state.ageInTicks = entity.tickCount + partialTick
	}

	override fun submit(
		state: CargoPlaneRenderState,
		poseStack: PoseStack,
		submitNodeCollector: SubmitNodeCollector,
		cameraState: CameraRenderState,
	) {
		poseStack.pushPose()
		// Model nose is +Z. Forward for entity yaw is (-sin yaw, cos yaw), which is +Z rotated by -yaw.
		poseStack.rotateDegrees(Axis.YP, -state.yawDeg)
		poseStack.scale(16.0f, 16.0f, 16.0f)
		model.setupAnim(state)
		submitNodeCollector.submitModel(
			model,
			state,
			poseStack,
			model.renderType(CargoPlaneModel.TEXTURE),
			state.lightCoords,
			OverlayTexture.NO_OVERLAY,
			state.outlineColor,
		)
		poseStack.popPose()
		super.submit(state, poseStack, submitNodeCollector, cameraState)
	}
}
