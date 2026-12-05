package dev.realistictnt.client

import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.math.Axis
import dev.realistictnt.CargoPlaneEntity
import net.minecraft.client.renderer.SubmitNodeCollector
import net.minecraft.client.renderer.entity.EntityRenderer
import net.minecraft.client.renderer.entity.EntityRendererProvider
import net.minecraft.client.renderer.entity.state.EntityRenderState
import net.minecraft.client.renderer.state.level.CameraRenderState
import com.mojang.blaze3d.vertex.VertexConsumer
import net.minecraft.client.renderer.rendertype.RenderTypes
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
		poseStack.pushPose()
		// Standard entity-model flip: model Y is down, and the model is built at 4 units per metre.
		poseStack.scale(-CargoPlaneModel.UNITS_PER_METRE, -CargoPlaneModel.UNITS_PER_METRE, CargoPlaneModel.UNITS_PER_METRE)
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
		submitPropDiscs(state, poseStack, submitNodeCollector)
		poseStack.popPose()
		super.submit(state, poseStack, submitNodeCollector, cameraState)
	}

	/** Translucent motion-blur discs in front of the four propellers (plane space, metres). */
	private fun submitPropDiscs(state: CargoPlaneRenderState, poseStack: PoseStack, collector: SubmitNodeCollector) {
		val r = CargoPlaneModel.PROP_RADIUS + 0.1f
		val u0 = CargoPlaneModel.DISC_U / 512.0f
		val u1 = (CargoPlaneModel.DISC_U + CargoPlaneModel.DISC_SIZE) / 512.0f
		val v0 = CargoPlaneModel.DISC_V / 512.0f
		val v1 = (CargoPlaneModel.DISC_V + CargoPlaneModel.DISC_SIZE) / 512.0f
		val light = state.lightCoords
		collector.submitCustomGeometry(poseStack, RenderTypes.entityTranslucent(CargoPlaneModel.TEXTURE)) { p, vc ->
			for (ex in CargoPlaneModel.ENGINE_X) {
				val y = CargoPlaneModel.ENGINE_Y
				val z = CargoPlaneModel.PROP_Z + 0.15f
				discVertex(vc, p, ex - r, y - r, z, u0, v1, light)
				discVertex(vc, p, ex + r, y - r, z, u1, v1, light)
				discVertex(vc, p, ex + r, y + r, z, u1, v0, light)
				discVertex(vc, p, ex - r, y + r, z, u0, v0, light)
			}
		}
	}

	private fun discVertex(vc: VertexConsumer, p: PoseStack.Pose, x: Float, y: Float, z: Float, u: Float, v: Float, light: Int) {
		vc.addVertex(p, x, y, z)
			.setColor(-1)
			.setUv(u, v)
			.setOverlay(OverlayTexture.NO_OVERLAY)
			.setLight(light)
			.setNormal(p, 0f, 0f, 1f)
	}
}
