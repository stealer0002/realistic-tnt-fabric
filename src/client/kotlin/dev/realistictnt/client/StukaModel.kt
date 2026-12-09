package dev.realistictnt.client

import dev.realistictnt.RealisticTnt
import net.minecraft.client.model.EntityModel
import net.minecraft.client.model.geom.ModelLayerLocation
import net.minecraft.client.model.geom.ModelPart
import net.minecraft.client.model.geom.PartPose
import net.minecraft.client.model.geom.builders.CubeListBuilder
import net.minecraft.client.model.geom.builders.LayerDefinition
import net.minecraft.client.model.geom.builders.MeshDefinition
import net.minecraft.client.model.geom.builders.PartDefinition
import net.minecraft.client.renderer.entity.state.EntityRenderState
import net.minecraft.client.renderer.rendertype.RenderTypes
import net.minecraft.resources.Identifier

class StukaRenderState(
	var yawDeg: Float = 0f,
	var pitchDeg: Float = 0f,
	var rollDeg: Float = 0f,
	var diveBrakes: Float = 0f,
) : EntityRenderState()

/**
 * Code-defined Junkers Ju 87 B Stuka dive bomber (~11 m long, 14 m span, inverted gull wing,
 * fixed spatted gear, chin radiator, animated 3-blade propeller, and animated under-wing dive brakes).
 */
class StukaModel(root: ModelPart) : EntityModel<StukaRenderState>(root, RenderTypes::entitySolid) {
	private val prop: ModelPart = root.getChild("prop")
	private val brakeL: ModelPart = root.getChild("wing_in_l").getChild("wing_out_l").getChild("brake_l")
	private val brakeR: ModelPart = root.getChild("wing_in_r").getChild("wing_out_r").getChild("brake_r")

	override fun setupAnim(state: StukaRenderState) {
		super.setupAnim(state)
		prop.zRot = state.ageInTicks * PROP_SPIN_RAD_PER_TICK
		val brakeAngle = state.diveBrakes.coerceIn(0.0f, 1.0f) * (Math.PI.toFloat() / 2.0f)
		brakeL.xRot = brakeAngle
		brakeR.xRot = brakeAngle
	}

	companion object {
		val LAYER: ModelLayerLocation = ModelLayerLocation(
			Identifier.fromNamespaceAndPath(RealisticTnt.MOD_ID, "ju87"),
			"main",
		)

		val TEXTURE: Identifier = Identifier.fromNamespaceAndPath(RealisticTnt.MOD_ID, "textures/entity/ju87.png")

		const val UNITS_PER_METRE: Float = 4.0f
		private const val PROP_SPIN_RAD_PER_TICK: Float = 1.15f

		const val ENGINE_Y: Float = 0.0f
		const val EXHAUST_Z: Float = 3.2f
		const val PROP_Z: Float = 5.15f
		const val PROP_RADIUS: Float = 1.65f

		const val DISC_U: Int = 448
		const val DISC_V: Int = 0
		const val DISC_SIZE: Int = 64

		private fun part(
			parent: PartDefinition,
			name: String,
			u: Int, v: Int,
			x: Float, y: Float, z: Float,
			w: Int, h: Int, d: Int,
			pose: PartPose = PartPose.ZERO,
		): PartDefinition = parent.addOrReplaceChild(
			name,
			CubeListBuilder.create().texOffs(u, v).addBox(x, y, z, w.toFloat(), h.toFloat(), d.toFloat()),
			pose,
		)

		fun createLayerDefinition(): LayerDefinition {
			val mesh = MeshDefinition()
			val root = mesh.root
			part(root, "f_mid", 0, 0, -2.50f, -2.50f, -8.00f, 5, 5, 20, PartPose.ZERO)
			part(root, "cowl", 51, 0, -2.50f, -2.20f, 12.00f, 5, 4, 6, PartPose.ZERO)
			part(root, "rad", 74, 0, -2.00f, 1.50f, 11.00f, 4, 4, 7, PartPose.ZERO)
			part(root, "spin", 97, 0, -1.50f, -1.50f, 18.00f, 3, 3, 2, PartPose.ZERO)
			part(root, "spin_tip", 108, 0, -0.60f, -0.60f, 20.00f, 1, 1, 2, PartPose.ZERO)
			part(root, "canopy", 115, 0, -2.00f, -5.20f, -5.00f, 4, 3, 14, PartPose.ZERO)
			part(root, "a1", 152, 0, -2.00f, -2.20f, -15.00f, 4, 4, 7, PartPose.ZERO)
			part(root, "a2", 175, 0, -1.50f, -1.80f, -21.00f, 3, 3, 6, PartPose.ZERO)
			part(root, "stab_l", 194, 0, 2.00f, -1.00f, -20.00f, 12, 1, 6, PartPose.ZERO)
			part(root, "stab_r", 231, 0, -14.00f, -1.00f, -20.00f, 12, 1, 6, PartPose.ZERO)
			part(root, "fin1", 268, 0, -0.60f, -5.50f, -21.00f, 1, 4, 8, PartPose.ZERO)
			part(root, "fin2", 287, 0, -0.60f, -9.00f, -21.00f, 1, 4, 6, PartPose.ZERO)
			part(root, "fin3", 302, 0, -0.60f, -11.50f, -20.00f, 1, 3, 4, PartPose.ZERO)
			part(root, "wing_c", 313, 0, -3.00f, 0.50f, -2.00f, 6, 2, 11, PartPose.ZERO)
			val wingInL = part(root, "wing_in_l", 348, 0, 0.00f, -0.70f, -4.50f, 7, 2, 10, PartPose.offsetAndRotation(3.00f, 1.20f, 3.00f, 0.0000f, 0.0000f, 0.2600f))
			val wingInR = part(root, "wing_in_r", 383, 0, -7.00f, -0.70f, -4.50f, 7, 2, 10, PartPose.offsetAndRotation(-3.00f, 1.20f, 3.00f, 0.0000f, 0.0000f, -0.2600f))
			val wingOutL = part(wingInL, "wing_out_l", 0, 26, 0.00f, -0.70f, -4.00f, 18, 2, 9, PartPose.offsetAndRotation(7.00f, 0.00f, 0.00f, 0.0000f, 0.0000f, -0.4400f))
			val wingOutR = part(wingInR, "wing_out_r", 55, 26, -18.00f, -0.70f, -4.00f, 18, 2, 9, PartPose.offsetAndRotation(-7.00f, 0.00f, 0.00f, 0.0000f, 0.0000f, 0.4400f))
			part(wingOutL, "brake_l", 110, 26, -3.50f, -0.40f, -0.50f, 7, 1, 2, PartPose.offsetAndRotation(6.00f, 1.40f, 2.00f, 0.0000f, 0.0000f, 0.0000f))
			part(wingOutR, "brake_r", 129, 26, -3.50f, -0.40f, -0.50f, 7, 1, 2, PartPose.offsetAndRotation(-6.00f, 1.40f, 2.00f, 0.0000f, 0.0000f, 0.0000f))
			part(root, "gear_strut_l", 148, 26, 9.10f, 3.00f, 3.50f, 1, 5, 2, PartPose.ZERO)
			part(root, "gear_spat_l", 155, 26, 8.60f, 7.00f, 1.50f, 2, 3, 6, PartPose.ZERO)
			part(root, "gear_wheel_l", 172, 26, 8.60f, 8.80f, 3.00f, 2, 2, 3, PartPose.ZERO)
			part(root, "siren_leg_l", 183, 26, 9.30f, 4.50f, 5.50f, 1, 1, 2, PartPose.ZERO)
			part(root, "gear_strut_r", 190, 26, -10.10f, 3.00f, 3.50f, 1, 5, 2, PartPose.ZERO)
			part(root, "gear_spat_r", 197, 26, -10.60f, 7.00f, 1.50f, 2, 3, 6, PartPose.ZERO)
			part(root, "gear_wheel_r", 214, 26, -10.60f, 8.80f, 3.00f, 2, 2, 3, PartPose.ZERO)
			part(root, "siren_leg_r", 225, 26, -10.30f, 4.50f, 5.50f, 1, 1, 2, PartPose.ZERO)
			part(root, "bomb_rack", 232, 26, -0.80f, 2.50f, 0.00f, 2, 1, 6, PartPose.ZERO)
			val prop = root.addOrReplaceChild("prop", CubeListBuilder.create(), PartPose.offset(0.0f, -0.2f, 20.5f))
			part(prop, "blade_0", 249, 26, -0.50f, -6.50f, -0.40f, 1, 6, 1, PartPose.offsetAndRotation(0.00f, 0.00f, 0.00f, 0.0000f, 0.0000f, 0.0000f))
			part(prop, "blade_1", 254, 26, -0.50f, -6.50f, -0.40f, 1, 6, 1, PartPose.offsetAndRotation(0.00f, 0.00f, 0.00f, 0.0000f, 0.0000f, 2.0944f))
			part(prop, "blade_2", 259, 26, -0.50f, -6.50f, -0.40f, 1, 6, 1, PartPose.offsetAndRotation(0.00f, 0.00f, 0.00f, 0.0000f, 0.0000f, 4.1888f))
			return LayerDefinition.create(mesh, 512, 512)
		}
	}
}
