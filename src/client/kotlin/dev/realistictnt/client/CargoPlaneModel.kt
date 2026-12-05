package dev.realistictnt.client

import dev.realistictnt.RealisticTnt
import net.minecraft.client.model.EntityModel
import net.minecraft.client.model.geom.ModelLayerLocation
import net.minecraft.client.model.geom.ModelPart
import net.minecraft.client.model.geom.PartPose
import net.minecraft.client.model.geom.builders.CubeListBuilder
import net.minecraft.client.model.geom.builders.LayerDefinition
import net.minecraft.client.model.geom.builders.MeshDefinition
import net.minecraft.client.renderer.rendertype.RenderTypes
import net.minecraft.resources.Identifier
import kotlin.math.PI

/**
 * Code-defined MC-130 (Combat Talon II) model.
 *
 * Units are metres: 1 model unit = 1 block once the renderer scales by 16 (see CargoPlaneRenderer).
 * Nose points to +Z, the fuselage axis is the origin, the high wing sits on top of the fuselage,
 * the four Allison T56 nacelles hang under the wing with four-blade props, the T-tail is at -Z and
 * the rear cargo ramp is hinged at the bottom of the tail.
 */
class CargoPlaneModel(root: ModelPart) : EntityModel<CargoPlaneRenderState>(root, RenderTypes::entitySolid) {
	private val ramp: ModelPart = root.getChild("ramp")
	private val props: List<ModelPart> = listOf(
		root.getChild("prop0"),
		root.getChild("prop1"),
		root.getChild("prop2"),
		root.getChild("prop3"),
	)

	override fun setupAnim(state: CargoPlaneRenderState) {
		super.setupAnim(state)
		// Four-blade props, 1 revolution roughly every 0.6 s at full speed.
		val spin = state.ageInTicks * PROP_SPIN_RAD_PER_TICK
		for (prop in props) {
			prop.zRot = spin
		}
		// The ramp hinges down: a negative x rotation drops the free end below the tail.
		ramp.xRot = -RAMP_OPEN_RAD * state.rampOpen
	}

	companion object {
		val LAYER: ModelLayerLocation = ModelLayerLocation(
			Identifier.fromNamespaceAndPath(RealisticTnt.MOD_ID, "cargo_plane"),
			"main",
		)

		val TEXTURE: Identifier = Identifier.fromNamespaceAndPath(RealisticTnt.MOD_ID, "textures/entity/cargo_plane.png")

		private const val PROP_SPIN_RAD_PER_TICK: Float = 0.9f
		private val RAMP_OPEN_RAD: Float = (PI * 0.36).toFloat()

		/** Nacelle centre x positions and the nacelle centre height below the wing. */
		private val ENGINE_X: List<Float> = listOf(-11.5f, -5.5f, 5.5f, 11.5f)
		private const val ENGINE_Y: Float = 0.3f
		private const val PROP_Z: Float = 9.3f

		fun createLayerDefinition(): LayerDefinition {
			val mesh = MeshDefinition()
			val root = mesh.root

			// Fuselage, nose and tail cone.
			root.addOrReplaceChild(
				"fuselage",
				CubeListBuilder.create().texOffs(0, 0).addBox(-1.8f, -1.9f, -10.0f, 3.6f, 3.8f, 22.0f),
				PartPose.ZERO,
			)
			root.addOrReplaceChild(
				"nose",
				CubeListBuilder.create().texOffs(0, 30).addBox(-1.4f, -1.6f, 12.0f, 2.8f, 3.2f, 2.9f),
				PartPose.ZERO,
			)
			root.addOrReplaceChild(
				"cockpit",
				CubeListBuilder.create().texOffs(60, 30).addBox(-1.35f, 1.2f, 11.9f, 2.7f, 0.6f, 1.6f),
				PartPose.ZERO,
			)
			root.addOrReplaceChild(
				"tail_cone",
				CubeListBuilder.create().texOffs(0, 70).addBox(-1.1f, -1.5f, -14.9f, 2.2f, 3.0f, 4.9f),
				PartPose.ZERO,
			)

			// High wing across the top of the fuselage, 40.4 m span.
			root.addOrReplaceChild(
				"wing",
				CubeListBuilder.create().texOffs(0, 110).addBox(-20.2f, 1.8f, -3.0f, 40.4f, 0.45f, 6.0f),
				PartPose.ZERO,
			)

			// T-tail: vertical fin and horizontal stabiliser.
			root.addOrReplaceChild(
				"fin",
				CubeListBuilder.create().texOffs(60, 80).addBox(-0.3f, 1.5f, -14.9f, 0.6f, 7.8f, 4.4f),
				PartPose.ZERO,
			)
			root.addOrReplaceChild(
				"stabiliser",
				CubeListBuilder.create().texOffs(60, 100).addBox(-6.4f, 0.9f, -14.2f, 12.8f, 0.4f, 3.6f),
				PartPose.ZERO,
			)

			// Main landing-gear sponsons on both sides, under the fuselage.
			root.addOrReplaceChild(
				"sponson_r",
				CubeListBuilder.create().texOffs(160, 40).addBox(1.2f, -2.5f, -4.0f, 2.2f, 0.7f, 5.5f),
				PartPose.ZERO,
			)
			root.addOrReplaceChild(
				"sponson_l",
				CubeListBuilder.create().texOffs(160, 40).addBox(-3.4f, -2.5f, -4.0f, 2.2f, 0.7f, 5.5f),
				PartPose.ZERO,
			)

			// Rear cargo ramp, hinged at the bottom edge of the tail. Extends toward -Z from the hinge.
			root.addOrReplaceChild(
				"ramp",
				CubeListBuilder.create().texOffs(160, 0).addBox(-1.5f, -0.12f, -5.2f, 3.0f, 0.24f, 5.2f),
				PartPose.offset(0.0f, -1.85f, -10.0f),
			)

			// Four engine nacelles, each with a four-blade prop at the nacelle nose.
			for ((index, engineX) in ENGINE_X.withIndex()) {
				root.addOrReplaceChild(
					"nacelle$index",
					CubeListBuilder.create().texOffs(100, 0).addBox(engineX - 0.9f, ENGINE_Y - 0.9f, 2.5f, 1.8f, 1.8f, 6.8f),
					PartPose.ZERO,
				)
				root.addOrReplaceChild(
					"prop$index",
					CubeListBuilder.create()
						.texOffs(120, 50).addBox(-0.2f, -2.3f, -0.1f, 0.4f, 4.6f, 0.2f)
						.texOffs(120, 60).addBox(-2.3f, -0.2f, -0.1f, 4.6f, 0.4f, 0.2f)
						.texOffs(120, 70).addBox(-0.35f, -0.35f, -0.45f, 0.7f, 0.7f, 0.7f),
					PartPose.offset(engineX, ENGINE_Y, PROP_Z),
				)
			}

			return LayerDefinition.create(mesh, 256, 256)
		}
	}
}
