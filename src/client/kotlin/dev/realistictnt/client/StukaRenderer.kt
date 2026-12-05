package dev.realistictnt.client

import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.blaze3d.vertex.VertexConsumer
import com.mojang.math.Axis
import dev.realistictnt.StukaEntity
import net.minecraft.client.renderer.SubmitNodeCollector
import net.minecraft.client.renderer.entity.EntityRenderer
import net.minecraft.client.renderer.entity.EntityRendererProvider
import net.minecraft.client.renderer.rendertype.RenderTypes
import net.minecraft.client.renderer.state.level.CameraRenderState
import net.minecraft.client.renderer.texture.OverlayTexture
import net.minecraft.world.phys.AABB

/**
 * Draws the Junkers Ju 87 B Stuka dive bomber with synced yaw, dive pitch, roll-in bank,
 * animated dive brakes, spinning 3-blade propeller, and motion-blur disc.
 */
class StukaRenderer(context: EntityRendererProvider.Context) :
	EntityRenderer<StukaEntity, StukaRenderState>(context) {

	private val model: StukaModel = StukaModel(context.bakeLayer(StukaModel.LAYER))

	init {
		shadowRadius = 0.0f
	}

	override fun createRenderState(): StukaRenderState = StukaRenderState()

	override fun getBoundingBoxForCulling(entity: StukaEntity, partialTick: Float): AABB =
		super.getBoundingBoxForCulling(entity, partialTick).inflate(15.0, 15.0, 15.0)

	override fun extractRenderState(entity: StukaEntity, state: StukaRenderState, partialTick: Float) {
		super.extractRenderState(entity, state, partialTick)
		state.yawDeg = entity.planeYaw()
		state.pitchDeg = entity.pitchDeg()
		state.rollDeg = entity.rollDeg()
		state.diveBrakes = entity.diveBrakes()
		state.ageInTicks = entity.tickCount + partialTick
	}

	override fun submit(
		state: StukaRenderState,
		poseStack: PoseStack,
		submitNodeCollector: SubmitNodeCollector,
		cameraState: CameraRenderState,
	) {
		poseStack.pushPose()
		// Model nose is +Z; +XP pitches +Z downward (matching positive StukaEntity.pitchDeg);
		// +ZP rolls around the pitched fuselage axis.
		poseStack.rotateDegrees(Axis.YP, -state.yawDeg)
		poseStack.rotateDegrees(Axis.XP, state.pitchDeg)
		poseStack.rotateDegrees(Axis.ZP, state.rollDeg)
		poseStack.pushPose()
		poseStack.scale(-StukaModel.UNITS_PER_METRE, -StukaModel.UNITS_PER_METRE, StukaModel.UNITS_PER_METRE)
		model.setupAnim(state)
		submitNodeCollector.submitModel(
			model,
			state,
			poseStack,
			model.renderType(StukaModel.TEXTURE),
			state.lightCoords,
			OverlayTexture.NO_OVERLAY,
			state.outlineColor,
		)
		poseStack.popPose()
		submitPropDisc(state, poseStack, submitNodeCollector)
		poseStack.popPose()
		super.submit(state, poseStack, submitNodeCollector, cameraState)
	}

	private fun submitPropDisc(state: StukaRenderState, poseStack: PoseStack, collector: SubmitNodeCollector) {
		val r = StukaModel.PROP_RADIUS + 0.1f
		val u0 = StukaModel.DISC_U / 512.0f
		val u1 = (StukaModel.DISC_U + StukaModel.DISC_SIZE) / 512.0f
		val v0 = StukaModel.DISC_V / 512.0f
		val v1 = (StukaModel.DISC_V + StukaModel.DISC_SIZE) / 512.0f
		val light = state.lightCoords
		val y = 0.05f
		val z = StukaModel.PROP_Z + 0.05f
		collector.submitCustomGeometry(poseStack, RenderTypes.entityTranslucent(StukaModel.TEXTURE)) { p, vc ->
			discVertex(vc, p, -r, y - r, z, u0, v1, light)
			discVertex(vc, p, r, y - r, z, u1, v1, light)
			discVertex(vc, p, r, y + r, z, u1, v0, light)
			discVertex(vc, p, -r, y + r, z, u0, v0, light)
		}
	}

	private fun discVertex(
		vc: VertexConsumer,
		p: PoseStack.Pose,
		x: Float,
		y: Float,
		z: Float,
		u: Float,
		v: Float,
		light: Int,
	) {
		vc.addVertex(p, x, y, z)
			.setColor(-1)
			.setUv(u, v)
			.setOverlay(OverlayTexture.NO_OVERLAY)
			.setLight(light)
			.setNormal(p, 0f, 0f, 1f)
	}
}
