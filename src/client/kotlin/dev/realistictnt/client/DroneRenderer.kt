package dev.realistictnt.client

import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.math.Axis
import dev.realistictnt.DroneEntity
import dev.realistictnt.RealisticTnt
import net.minecraft.client.model.EntityModel
import net.minecraft.client.model.geom.ModelLayerLocation
import net.minecraft.client.model.geom.ModelPart
import net.minecraft.client.model.geom.PartPose
import net.minecraft.client.model.geom.builders.CubeListBuilder
import net.minecraft.client.model.geom.builders.LayerDefinition
import net.minecraft.client.model.geom.builders.MeshDefinition
import net.minecraft.client.renderer.SubmitNodeCollector
import net.minecraft.client.renderer.entity.EntityRenderer
import net.minecraft.client.renderer.entity.EntityRendererProvider
import net.minecraft.client.renderer.entity.state.EntityRenderState
import net.minecraft.client.renderer.rendertype.RenderTypes
import net.minecraft.client.renderer.state.level.CameraRenderState
import net.minecraft.client.renderer.texture.OverlayTexture
import net.minecraft.resources.Identifier

class DroneRenderState : EntityRenderState() {
	var yaw = 0f
	var spin = 0f
	var hidden = false
}

private class DroneModel(root: ModelPart) : EntityModel<DroneRenderState>(root, RenderTypes::entitySolid) {
	private val rotors = Array(4) { root.getChild("rotor$it") }

	override fun setupAnim(state: DroneRenderState) {
		super.setupAnim(state)
		for (i in rotors.indices) rotors[i].yRot = if (i == 1 || i == 2) -state.spin else state.spin
	}
}

class DroneRenderer(context: EntityRendererProvider.Context) : EntityRenderer<DroneEntity, DroneRenderState>(context) {
	private val model = DroneModel(context.bakeLayer(LAYER))

	override fun createRenderState() = DroneRenderState()

	override fun extractRenderState(entity: DroneEntity, state: DroneRenderState, partialTick: Float) {
		super.extractRenderState(entity, state, partialTick)
		state.yaw = entity.yRot
		state.spin = if (entity.flying) (entity.tickCount + partialTick) * 1.15f else 0f
		state.hidden = entity === DroneClient.drone
	}

	override fun submit(state: DroneRenderState, poseStack: PoseStack, collector: SubmitNodeCollector, camera: CameraRenderState) {
		if (state.hidden) return
		poseStack.pushPose()
		poseStack.rotateDegrees(Axis.YP, -state.yaw)
		poseStack.scale(-1f, -1f, 1f)
		collector.submitModel(model, state, poseStack, model.renderType(TEXTURE), state.lightCoords,
			OverlayTexture.NO_OVERLAY, state.outlineColor)
		poseStack.popPose()
		super.submit(state, poseStack, collector, camera)
	}

	companion object {
		val LAYER = ModelLayerLocation(Identifier.fromNamespaceAndPath(RealisticTnt.MOD_ID, "drone"), "main")
		private val TEXTURE = Identifier.fromNamespaceAndPath(RealisticTnt.MOD_ID, "textures/entity/drone.png")

		fun layer(): LayerDefinition {
			val mesh = MeshDefinition()
			val hull = CubeListBuilder.create()
				.texOffs(0, 0).addBox(-2f, -4f, -2f, 4f, 3f, 4f)
				.texOffs(0, 12).addBox(-1f, -3f, 2f, 2f, 2f, 1f)
			for (i in 0..3) {
				val x = if (i and 1 == 0) -4.5f else 4.5f
				val z = if (i < 2) -4f else 4f
				hull.texOffs(0, 7).addBox(minOf(x, 0f), -3f, z / 2 - 0.5f, 5f, 1f, 1f)
					.texOffs(8, 10).addBox(x - 0.5f, -4f, minOf(z, z / 2) - 0.5f, 1f, 2f, 3f)
					.texOffs(0, 8).addBox(x - 0.5f, -2f, z - 0.5f, 1f, 2f, 1f)
				mesh.root.addOrReplaceChild("rotor$i",
					CubeListBuilder.create().texOffs(0, 9).addBox(-3f, -0.5f, -0.5f, 6f, 0.5f, 1f),
					PartPose.offset(x, -4f, z))
			}
			mesh.root.addOrReplaceChild("hull", hull, PartPose.ZERO)
			return LayerDefinition.create(mesh, 16, 16)
		}
	}
}
