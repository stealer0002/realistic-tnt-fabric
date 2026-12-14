package dev.realistictnt.client

import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.blaze3d.vertex.VertexConsumer
import com.mojang.math.Axis
import dev.realistictnt.CargoPlaneEntity
import dev.realistictnt.RealisticTnt
import dev.realistictnt.core.OrdnanceRegistry
import net.minecraft.client.renderer.MultiBufferSource
import net.minecraft.client.renderer.RenderType
import net.minecraft.client.renderer.entity.EntityRenderer
import net.minecraft.client.renderer.entity.EntityRendererProvider
import net.minecraft.client.renderer.texture.OverlayTexture
import net.minecraft.resources.ResourceLocation

/**
 * Draws the C-130 model (USAF MC-130 or FAB C-130 depending on [CargoPlaneEntity.ordnanceId]).
 * The model is in metres, so the pose stack is scaled by 4 to turn model units into blocks.
 */
class CargoPlaneRenderer(context: EntityRendererProvider.Context) : EntityRenderer<CargoPlaneEntity>(context) {

	private val model: CargoPlaneModel = CargoPlaneModel(context.bakeLayer(CargoPlaneModel.LAYER))

	init {
		shadowRadius = 0.0f
	}

	override fun getTextureLocation(entity: CargoPlaneEntity): ResourceLocation =
		if (entity.ordnanceId() == OrdnanceRegistry.TROCANO.id) FAB_TEXTURE else CargoPlaneModel.TEXTURE

	override fun render(
		entity: CargoPlaneEntity,
		entityYaw: Float,
		partialTick: Float,
		poseStack: PoseStack,
		bufferSource: MultiBufferSource,
		packedLight: Int,
	) {
		val texture = getTextureLocation(entity)
		val ageInTicks = entity.tickCount + partialTick
		poseStack.pushPose()
		// Model nose is +Z. Forward for entity yaw is (-sin yaw, cos yaw), which is +Z rotated by -yaw.
		poseStack.mulPose(Axis.YP.rotationDegrees(-entity.planeYaw()))
		poseStack.pushPose()
		// Standard entity-model flip: model Y is down, and the model is built at 4 units per metre.
		poseStack.scale(-CargoPlaneModel.UNITS_PER_METRE, -CargoPlaneModel.UNITS_PER_METRE, CargoPlaneModel.UNITS_PER_METRE)
		model.setupAnim(entity, 0.0f, 0.0f, ageInTicks, 0.0f, 0.0f)
		model.renderToBuffer(
			poseStack,
			bufferSource.getBuffer(model.renderType(texture)),
			packedLight,
			OverlayTexture.NO_OVERLAY,
		)
		poseStack.popPose()
		renderPropDiscs(texture, poseStack, bufferSource, packedLight)
		poseStack.popPose()
		super.render(entity, entityYaw, partialTick, poseStack, bufferSource, packedLight)
	}

	/** Translucent motion-blur discs in front of the four propellers (plane space, metres). */
	private fun renderPropDiscs(
		texture: ResourceLocation,
		poseStack: PoseStack,
		bufferSource: MultiBufferSource,
		light: Int,
	) {
		val r = CargoPlaneModel.PROP_RADIUS + 0.1f
		val u0 = CargoPlaneModel.DISC_U / 512.0f
		val u1 = (CargoPlaneModel.DISC_U + CargoPlaneModel.DISC_SIZE) / 512.0f
		val v0 = CargoPlaneModel.DISC_V / 512.0f
		val v1 = (CargoPlaneModel.DISC_V + CargoPlaneModel.DISC_SIZE) / 512.0f
		val vc = bufferSource.getBuffer(RenderType.entityTranslucent(texture))
		val p = poseStack.last()
		for (ex in CargoPlaneModel.ENGINE_X) {
			val y = CargoPlaneModel.ENGINE_Y
			val z = CargoPlaneModel.PROP_Z + 0.15f
			discVertex(vc, p, ex - r, y - r, z, u0, v1, light)
			discVertex(vc, p, ex + r, y - r, z, u1, v1, light)
			discVertex(vc, p, ex + r, y + r, z, u1, v0, light)
			discVertex(vc, p, ex - r, y + r, z, u0, v0, light)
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
		private val FAB_TEXTURE: ResourceLocation =
			ResourceLocation.fromNamespaceAndPath(RealisticTnt.MOD_ID, "textures/entity/cargo_plane_fab.png")
	}
}
