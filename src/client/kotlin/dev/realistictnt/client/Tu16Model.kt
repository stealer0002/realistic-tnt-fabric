package dev.realistictnt.client

import dev.realistictnt.RealisticTnt
import dev.realistictnt.Tu16BomberEntity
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
 * Code-defined Tupolev Tu-16 Badger jet bomber (~35 m long, 33 m span, ~38 deg swept mid-wing,
 * twin wing-root jet nacelles, glazed nose and tail gunner cabin).
 */
class Tu16Model(private val root: ModelPart) : HierarchicalModel<Tu16BomberEntity>(RenderType::entitySolid) {
	override fun root(): ModelPart = root

	override fun setupAnim(
		entity: Tu16BomberEntity,
		limbSwing: Float,
		limbSwingAmount: Float,
		ageInTicks: Float,
		netHeadYaw: Float,
		headPitch: Float,
	) {
	}

	companion object {
		val LAYER: ModelLayerLocation = ModelLayerLocation(
			ResourceLocation.fromNamespaceAndPath(RealisticTnt.MOD_ID, "tu16"),
			"main",
		)

		val TEXTURE: ResourceLocation = ResourceLocation.fromNamespaceAndPath(RealisticTnt.MOD_ID, "textures/entity/tu16.png")

		const val UNITS_PER_METRE: Float = 4.0f
		val ENGINE_X: FloatArray = floatArrayOf(-2.5f, 2.5f)
		const val ENGINE_Y: Float = 0.0f
		const val EXHAUST_Z: Float = -5.25f

		private fun part(parent: PartDefinition, name: String, u: Int, v: Int, x: Float, y: Float, z: Float, w: Int, h: Int, d: Int) {
			parent.addOrReplaceChild(
				name,
				CubeListBuilder.create().texOffs(u, v).addBox(x, y, z, w.toFloat(), h.toFloat(), d.toFloat()),
				PartPose.ZERO,
			)
		}

		fun createLayerDefinition(): LayerDefinition {
			val mesh = MeshDefinition()
			val root = mesh.root
			part(root, "f_mid", 0, 0, -6.00f, -5.50f, -28.00f, 12, 11, 68)
			part(root, "f_top", 161, 0, -4.00f, -7.20f, -28.00f, 8, 2, 66)
			part(root, "f_bot", 310, 0, -4.00f, 5.00f, -28.00f, 8, 2, 66)
			part(root, "n1", 459, 0, -5.00f, -5.00f, 40.00f, 10, 10, 12)
			part(root, "cock", 0, 80, -4.00f, -8.20f, 41.00f, 8, 3, 12)
			part(root, "cock_f", 41, 80, -3.50f, -6.80f, 52.00f, 7, 3, 2)
			part(root, "n2", 60, 80, -4.00f, -4.00f, 52.00f, 8, 8, 9)
			part(root, "n_glass", 95, 80, -3.00f, -3.00f, 61.00f, 6, 6, 6)
			part(root, "n_tip", 120, 80, -1.50f, -1.50f, 67.00f, 3, 3, 2)
			part(root, "dorsal_turret", 131, 80, -2.00f, -8.80f, 12.00f, 4, 2, 5)
			part(root, "dorsal_gun", 150, 80, -0.50f, -8.00f, 7.00f, 1, 1, 5)
			part(root, "ventral_radome", 163, 80, -2.50f, 6.20f, 22.00f, 5, 2, 8)
			part(root, "a1", 190, 80, -5.00f, -5.20f, -40.00f, 10, 10, 12)
			part(root, "a2", 235, 80, -4.00f, -4.60f, -54.00f, 8, 8, 14)
			part(root, "a3", 280, 80, -3.00f, -4.00f, -66.00f, 6, 6, 12)
			part(root, "tail_gun", 317, 80, -2.00f, -3.20f, -72.00f, 4, 5, 6)
			part(root, "cannon_l", 338, 80, -1.30f, -1.50f, -77.00f, 1, 1, 5)
			part(root, "cannon_r", 351, 80, 0.30f, -1.50f, -77.00f, 1, 1, 5)
			part(root, "nac_l", 364, 80, 6.50f, -4.00f, -18.00f, 7, 7, 50)
			part(root, "inlet_l", 479, 80, 7.00f, -3.50f, 32.00f, 6, 6, 3)
			part(root, "exh_l", 0, 138, 7.50f, -3.00f, -21.00f, 5, 5, 3)
			part(root, "nac_r", 17, 138, -13.50f, -4.00f, -18.00f, 7, 7, 50)
			part(root, "inlet_r", 132, 138, -13.00f, -3.50f, 32.00f, 6, 6, 3)
			part(root, "exh_r", 151, 138, -12.50f, -3.00f, -21.00f, 5, 5, 3)
			part(root, "w1_l", 168, 138, 6.00f, -1.00f, -8.00f, 10, 2, 24)
			part(root, "w1_r", 237, 138, -16.00f, -1.00f, -8.00f, 10, 2, 24)
			part(root, "w2_l", 306, 138, 16.00f, -1.00f, -15.00f, 10, 2, 23)
			part(root, "w2_r", 373, 138, -26.00f, -1.00f, -15.00f, 10, 2, 23)
			part(root, "w3_l", 440, 138, 26.00f, -1.00f, -22.00f, 10, 2, 21)
			part(root, "w3_r", 0, 196, -36.00f, -1.00f, -22.00f, 10, 2, 21)
			part(root, "w4_l", 63, 196, 36.00f, -1.00f, -29.00f, 10, 2, 19)
			part(root, "w4_r", 122, 196, -46.00f, -1.00f, -29.00f, 10, 2, 19)
			part(root, "w5_l", 181, 196, 46.00f, -1.00f, -36.00f, 10, 2, 17)
			part(root, "w5_r", 236, 196, -56.00f, -1.00f, -36.00f, 10, 2, 17)
			part(root, "w6_l", 291, 196, 56.00f, -1.00f, -43.00f, 10, 2, 14)
			part(root, "w6_r", 340, 196, -66.00f, -1.00f, -43.00f, 10, 2, 14)
			part(root, "pod_l", 389, 196, 20.00f, -1.50f, -24.00f, 4, 4, 18)
			part(root, "pod_r", 434, 196, -24.00f, -1.50f, -24.00f, 4, 4, 18)
			part(root, "fin1", 0, 220, -1.00f, -12.00f, -67.00f, 2, 8, 25)
			part(root, "fin2", 55, 220, -1.00f, -19.50f, -69.00f, 2, 8, 20)
			part(root, "fin3", 100, 220, -1.00f, -26.50f, -70.00f, 2, 7, 15)
			part(root, "fin4", 135, 220, -1.00f, -32.00f, -71.00f, 2, 6, 10)
			part(root, "stab1_l", 160, 220, 3.00f, -2.50f, -65.00f, 8, 1, 15)
			part(root, "stab1_r", 207, 220, -11.00f, -2.50f, -65.00f, 8, 1, 15)
			part(root, "stab2_l", 254, 220, 11.00f, -2.50f, -69.00f, 7, 1, 12)
			part(root, "stab2_r", 293, 220, -18.00f, -2.50f, -69.00f, 7, 1, 12)
			part(root, "stab3_l", 332, 220, 18.00f, -2.50f, -73.00f, 7, 1, 10)
			part(root, "stab3_r", 367, 220, -25.00f, -2.50f, -73.00f, 7, 1, 10)
			return LayerDefinition.create(mesh, 512, 512)
		}
	}
}
