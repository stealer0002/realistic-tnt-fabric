package dev.realistictnt.client

import dev.realistictnt.CargoPlaneEntity
import dev.realistictnt.RealisticTnt
import net.minecraft.client.model.HierarchicalModel
import net.minecraft.client.model.geom.ModelLayerLocation
import net.minecraft.client.model.geom.ModelPart
import net.minecraft.client.model.geom.PartPose
import net.minecraft.client.model.geom.builders.CubeListBuilder
import net.minecraft.client.model.geom.builders.LayerDefinition
import net.minecraft.client.model.geom.builders.MeshDefinition
import net.minecraft.client.model.geom.builders.PartDefinition
import net.minecraft.client.renderer.RenderType
import net.minecraft.resources.ResourceLocation

/**
 * Code-defined MC-130 (Combat Talon II) model, a C-130 Hercules: 29.8 m long, 40.4 m span, high
 * straight wing, four nacelles with four-blade props, stepped flight deck and radome, sponsons,
 * upswept rear fuselage with a hinged cargo ramp, tall fin and a low tailplane.
 *
 * The geometry and the 512x512 texture atlas are generated together by one script, so every
 * texOffs below matches the painted faces. The model is built at 4 units per metre and the
 * renderer draws it with scale(-4, -4, 4) (the usual entity-model flip), so 1 metre = 1 block.
 */
class CargoPlaneModel(private val root: ModelPart) : HierarchicalModel<CargoPlaneEntity>(RenderType::entitySolid) {
	private val ramp: ModelPart = root.getChild("ramp")
	private val props: List<ModelPart> = (0..3).map { root.getChild("prop$it") }

	override fun root(): ModelPart = root

	override fun setupAnim(
		entity: CargoPlaneEntity,
		limbSwing: Float,
		limbSwingAmount: Float,
		ageInTicks: Float,
		netHeadYaw: Float,
		headPitch: Float,
	) {
		val spin = ageInTicks * PROP_SPIN_RAD_PER_TICK
		for ((i, prop) in props.withIndex()) {
			// Neighbouring engines turn in opposite directions, as on the real aircraft.
			prop.zRot = if (i % 2 == 0) spin else -spin
		}
		// Model Y is down: a positive x rotation drops the free (rear) end of the ramp.
		ramp.xRot = RAMP_CLOSED_RAD + (RAMP_OPEN_RAD - RAMP_CLOSED_RAD) * entity.rampOpen()
	}

	private class Box(val u: Int, val v: Int, val x: Float, val y: Float, val z: Float, val w: Int, val h: Int, val d: Int)

	companion object {
		val LAYER: ModelLayerLocation = ModelLayerLocation(
			ResourceLocation.fromNamespaceAndPath(RealisticTnt.MOD_ID, "cargo_plane"),
			"main",
		)

		val TEXTURE: ResourceLocation = ResourceLocation.fromNamespaceAndPath(RealisticTnt.MOD_ID, "textures/entity/cargo_plane.png")

		const val UNITS_PER_METRE: Float = 4.0f
		private const val PROP_SPIN_RAD_PER_TICK: Float = 0.9f
		private const val RAMP_CLOSED_RAD: Float = -0.32f
		private const val RAMP_OPEN_RAD: Float = 0.6f

		/** Engine centres in metres (x), their height and the propeller plane, used by the renderer and trails. */
		val ENGINE_X: FloatArray = floatArrayOf(-11.5f, -5.5f, 5.5f, 11.5f)
		const val ENGINE_Y: Float = 0.65f
		const val PROP_Z: Float = 7.0f
		const val PROP_RADIUS: Float = 2.05f

		/** The blur-disc region of the atlas (pixels). */
		const val DISC_U: Int = 448
		const val DISC_V: Int = 0
		const val DISC_SIZE: Int = 64

		private fun part(parent: PartDefinition, name: String, u: Int, v: Int, x: Float, y: Float, z: Float, w: Int, h: Int, d: Int) {
			parent.addOrReplaceChild(
				name,
				CubeListBuilder.create().texOffs(u, v).addBox(x, y, z, w.toFloat(), h.toFloat(), d.toFloat()),
				PartPose.ZERO,
			)
		}

		private fun group(parent: PartDefinition, name: String, ox: Float, oy: Float, oz: Float, boxes: List<Box>) {
			val builder = CubeListBuilder.create()
			for (b in boxes) {
				builder.texOffs(b.u, b.v).addBox(b.x, b.y, b.z, b.w.toFloat(), b.h.toFloat(), b.d.toFloat())
			}
			parent.addOrReplaceChild(name, builder, PartPose.offset(ox, oy, oz))
		}

		fun createLayerDefinition(): LayerDefinition {
			val mesh = MeshDefinition()
			val root = mesh.root
			part(root, "f_mid", 0, 0, -7.0f, -6.2f, -40f, 14, 12, 70)
			part(root, "f_top", 168, 0, -4.8f, -7.8f, -40f, 10, 2, 68)
			part(root, "f_bot", 0, 82, -4.8f, 5.6f, -40f, 10, 2, 68)
			part(root, "spons", 156, 82, -9.0f, 1.6f, -35.2f, 2, 6, 31)
			part(root, "spons_m", 222, 82, 7.0f, 1.6f, -35.2f, 2, 6, 31)
			part(root, "spons_cap", 50, 187, -7.8f, 7.6f, -33.6f, 3, 1, 28)
			part(root, "spons_cap_m", 112, 187, 4.8f, 7.6f, -33.6f, 3, 1, 28)
			part(root, "n1", 102, 218, -6.4f, -6.2f, 30.4f, 13, 12, 10)
			part(root, "n1_bot", 238, 261, -5.2f, 5.6f, 30.4f, 10, 2, 10)
			part(root, "cock", 140, 261, -4.4f, -9.4f, 32.0f, 9, 3, 11)
			part(root, "cock_f", 240, 276, -4.2f, -7.8f, 43.2f, 8, 3, 2)
			part(root, "n2", 354, 218, -5.4f, -4.8f, 40.0f, 11, 10, 10)
			part(root, "n3", 180, 261, -4.0f, -3.0f, 49.6f, 8, 7, 6)
			part(root, "radome", 72, 276, -2.4f, -2.2f, 55.6f, 5, 5, 3)
			part(root, "radome_t", 302, 276, -0.8f, -0.4f, 58.6f, 2, 2, 2)
			part(root, "flir", 260, 276, -0.8f, 3.2f, 46.4f, 2, 2, 3)
			part(root, "probe", 278, 261, -0.6f, -10.0f, 36.0f, 1, 1, 11)
			part(root, "a1", 220, 241, -5.8f, -7.2f, -46.4f, 12, 12, 6)
			part(root, "a2", 388, 241, -4.8f, -6.6f, -52.4f, 10, 9, 6)
			part(root, "a3", 208, 261, -4.0f, -6.0f, -59.6f, 8, 6, 7)
			part(root, "w_c", 216, 187, -20.0f, -7.6f, -10.4f, 40, 2, 23)
			part(root, "w_fair", 136, 241, -12.0f, -8.8f, -8.0f, 24, 1, 18)
			part(root, "w_in", 342, 187, -50.0f, -7.6f, -9.6f, 30, 2, 21)
			part(root, "w_in_m", 0, 218, 20.0f, -7.6f, -9.6f, 30, 2, 21)
			part(root, "w_mid", 0, 241, -66.0f, -7.8f, -8.4f, 16, 2, 18)
			part(root, "w_mid_m", 68, 241, 50.0f, -7.8f, -8.4f, 16, 2, 18)
			part(root, "w_tip", 0, 261, -81.0f, -7.0f, -8.0f, 15, 1, 14)
			part(root, "w_tip_m", 58, 261, 66.0f, -7.0f, -8.0f, 15, 1, 14)
			part(root, "pod_a_r", 266, 218, -35.4f, -4.8f, -1.6f, 4, 3, 18)
			part(root, "pod_b_r", 148, 218, -35.2f, -5.0f, -1.6f, 3, 4, 18)
			part(root, "pod_a_l", 310, 218, 31.4f, -4.8f, -1.6f, 4, 3, 18)
			part(root, "pod_b_l", 190, 218, 32.2f, -5.0f, -1.6f, 3, 4, 18)
			part(root, "nac_a0", 132, 152, 43.0f, -4.8f, -3.2f, 6, 4, 29)
			part(root, "nac_b0", 288, 82, 43.8f, -5.6f, -3.2f, 4, 6, 29)
			part(root, "chin0", 422, 261, 43.8f, -0.8f, 17.6f, 4, 2, 8)
			part(root, "spin0", 192, 276, 44.0f, -4.6f, 25.6f, 4, 4, 2)
			part(root, "spint0", 310, 276, 45.12f, -3.48f, 27.6f, 2, 2, 2)
			part(root, "exh0", 88, 276, 42.4f, -3.2f, -1.6f, 7, 1, 6)
			part(root, "nac_a1", 202, 152, 19.0f, -4.8f, -3.2f, 6, 4, 29)
			part(root, "nac_b1", 354, 82, 19.8f, -5.6f, -3.2f, 4, 6, 29)
			part(root, "chin1", 0, 276, 19.8f, -0.8f, 17.6f, 4, 2, 8)
			part(root, "spin1", 204, 276, 20.0f, -4.6f, 25.6f, 4, 4, 2)
			part(root, "spint1", 318, 276, 21.12f, -3.48f, 27.6f, 2, 2, 2)
			part(root, "exh1", 114, 276, 18.4f, -3.2f, -1.6f, 7, 1, 6)
			part(root, "nac_a2", 272, 152, -25.0f, -4.8f, -3.2f, 6, 4, 29)
			part(root, "nac_b2", 0, 152, -24.2f, -5.6f, -3.2f, 4, 6, 29)
			part(root, "chin2", 24, 276, -24.2f, -0.8f, 17.6f, 4, 2, 8)
			part(root, "spin2", 216, 276, -24.0f, -4.6f, 25.6f, 4, 4, 2)
			part(root, "spint2", 326, 276, -22.88f, -3.48f, 27.6f, 2, 2, 2)
			part(root, "exh2", 140, 276, -25.6f, -3.2f, -1.6f, 7, 1, 6)
			part(root, "nac_a3", 342, 152, -49.0f, -4.8f, -3.2f, 6, 4, 29)
			part(root, "nac_b3", 66, 152, -48.2f, -5.6f, -3.2f, 4, 6, 29)
			part(root, "chin3", 48, 276, -48.2f, -0.8f, 17.6f, 4, 2, 8)
			part(root, "spin3", 228, 276, -48.0f, -4.6f, 25.6f, 4, 4, 2)
			part(root, "spint3", 334, 276, -46.88f, -3.48f, 27.6f, 2, 2, 2)
			part(root, "exh3", 166, 276, -49.6f, -3.2f, -1.6f, 7, 1, 6)
			part(root, "fin1", 0, 187, -1.0f, -14.2f, -58.4f, 2, 8, 23)
			part(root, "fin2", 174, 187, -1.0f, -22.4f, -58.4f, 2, 8, 19)
			part(root, "fin3", 232, 218, -1.0f, -29.4f, -58.4f, 2, 7, 15)
			part(root, "fin4", 116, 261, -1.0f, -34.4f, -58.0f, 2, 5, 10)
			part(root, "stab_c", 312, 241, -12.0f, -5.4f, -58.4f, 24, 2, 14)
			part(root, "stab_o", 302, 261, -32.0f, -4.6f, -58.4f, 20, 1, 10)
			part(root, "stab_o_m", 362, 261, 12.0f, -4.6f, -58.4f, 20, 1, 10)
			group(root, "prop0", 46.0f, -2.6f, 28.0f, listOf(
				Box(270, 276, -0.28f, -5.2f, -0.24f, 1, 4, 1),
				Box(342, 276, -0.44f, -7.8f, -0.24f, 1, 3, 1),
				Box(274, 276, -0.28f, 0.8f, -0.24f, 1, 4, 1),
				Box(346, 276, -0.44f, 5.2f, -0.24f, 1, 3, 1),
				Box(374, 276, -5.2f, -0.28f, -0.24f, 4, 1, 1),
				Box(384, 276, -7.8f, -0.44f, -0.24f, 3, 1, 1),
				Box(392, 276, 0.8f, -0.28f, -0.24f, 4, 1, 1),
				Box(402, 276, 5.2f, -0.44f, -0.24f, 3, 1, 1),
			))
			group(root, "prop1", 22.0f, -2.6f, 28.0f, listOf(
				Box(278, 276, -0.28f, -5.2f, -0.24f, 1, 4, 1),
				Box(350, 276, -0.44f, -7.8f, -0.24f, 1, 3, 1),
				Box(282, 276, -0.28f, 0.8f, -0.24f, 1, 4, 1),
				Box(354, 276, -0.44f, 5.2f, -0.24f, 1, 3, 1),
				Box(410, 276, -5.2f, -0.28f, -0.24f, 4, 1, 1),
				Box(420, 276, -7.8f, -0.44f, -0.24f, 3, 1, 1),
				Box(428, 276, 0.8f, -0.28f, -0.24f, 4, 1, 1),
				Box(438, 276, 5.2f, -0.44f, -0.24f, 3, 1, 1),
			))
			group(root, "prop2", -22.0f, -2.6f, 28.0f, listOf(
				Box(286, 276, -0.28f, -5.2f, -0.24f, 1, 4, 1),
				Box(358, 276, -0.44f, -7.8f, -0.24f, 1, 3, 1),
				Box(290, 276, -0.28f, 0.8f, -0.24f, 1, 4, 1),
				Box(362, 276, -0.44f, 5.2f, -0.24f, 1, 3, 1),
				Box(0, 286, -5.2f, -0.28f, -0.24f, 4, 1, 1),
				Box(10, 286, -7.8f, -0.44f, -0.24f, 3, 1, 1),
				Box(18, 286, 0.8f, -0.28f, -0.24f, 4, 1, 1),
				Box(28, 286, 5.2f, -0.44f, -0.24f, 3, 1, 1),
			))
			group(root, "prop3", -46.0f, -2.6f, 28.0f, listOf(
				Box(294, 276, -0.28f, -5.2f, -0.24f, 1, 4, 1),
				Box(366, 276, -0.44f, -7.8f, -0.24f, 1, 3, 1),
				Box(298, 276, -0.28f, 0.8f, -0.24f, 1, 4, 1),
				Box(370, 276, -0.44f, 5.2f, -0.24f, 1, 3, 1),
				Box(36, 286, -5.2f, -0.28f, -0.24f, 4, 1, 1),
				Box(46, 286, -7.8f, -0.44f, -0.24f, 3, 1, 1),
				Box(54, 286, 0.8f, -0.28f, -0.24f, 4, 1, 1),
				Box(64, 286, 5.2f, -0.44f, -0.24f, 3, 1, 1),
			))
			group(root, "ramp", 0f, 7.4f, -40f, listOf(Box(256, 241, -6.0f, -0.5f, -15.6f, 12, 1, 16)))

			return LayerDefinition.create(mesh, 512, 512)
		}
	}
}
