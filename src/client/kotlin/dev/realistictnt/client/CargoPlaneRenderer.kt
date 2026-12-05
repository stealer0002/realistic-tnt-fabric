package dev.realistictnt.client

import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.blaze3d.vertex.VertexConsumer
import com.mojang.math.Axis
import dev.realistictnt.CargoPlaneEntity
import dev.realistictnt.RealisticTnt
import dev.realistictnt.core.OrdnanceRegistry
import net.minecraft.client.renderer.SubmitNodeCollector
import net.minecraft.client.renderer.entity.EntityRenderer
import net.minecraft.client.renderer.entity.EntityRendererProvider
import net.minecraft.client.renderer.entity.state.EntityRenderState
import net.minecraft.client.renderer.rendertype.RenderTypes
import net.minecraft.client.renderer.state.level.CameraRenderState
import net.minecraft.client.renderer.texture.OverlayTexture
import net.minecraft.resources.Identifier
import net.minecraft.world.phys.AABB

class CargoPlaneRenderState : EntityRenderState() {
	var yawDeg: Float = 0.0f
	var rampOpen: Float = 0.0f
	var texture: Identifier = CargoPlaneModel.TEXTURE
}

/**
 * Draws the C-130 model (USAF MC-130 or FAB C-130 depending on [CargoPlaneEntity.ordnanceId]).
 * The model is in metres, so the pose stack is scaled by 4 to turn model units into blocks.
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
		state.texture = if (entity.ordnanceId() == OrdnanceRegistry.TROCANO.id) FAB_TEXTURE else CargoPlaneModel.TEXTURE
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
			model.renderType(state.texture),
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
		collector.submitCustomGeometry(poseStack, RenderTypes.entityTranslucent(state.texture)) { p, vc ->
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

	companion object {
		private val FAB_TEXTURE: Identifier =
			Identifier.fromNamespaceAndPath(RealisticTnt.MOD_ID, "textures/entity/cargo_plane_fab.png")
	}
}
