package dev.realistictnt.client

import dev.realistictnt.B36BomberEntity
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
 * Code-defined Convair B-36 Peacemaker (~49 m long, 70 m span, six pusher propellers on the
 * trailing edge, four jets in two underwing pods). Parts and texture come from pixel-art/b36/build.py.
 */
class B36Model(private val root: ModelPart) : HierarchicalModel<B36BomberEntity>(RenderType::entitySolid) {
	override fun root(): ModelPart = root

	override fun setupAnim(
		entity: B36BomberEntity,
		limbSwing: Float,
		limbSwingAmount: Float,
		ageInTicks: Float,
		netHeadYaw: Float,
		headPitch: Float,
	) {
	}

	companion object {
		val LAYER: ModelLayerLocation = ModelLayerLocation(
			ResourceLocation.fromNamespaceAndPath(RealisticTnt.MOD_ID, "b36"),
			"main",
		)

		val TEXTURE: ResourceLocation = ResourceLocation.fromNamespaceAndPath(RealisticTnt.MOD_ID, "textures/entity/b36.png")

		const val UNITS_PER_METRE: Float = 4.0f
		/** Jet pod centres for the contrails, in blocks (model units / 4). */
		val ENGINE_X: FloatArray = floatArrayOf(-27.0f, 27.0f)
		const val ENGINE_Y: Float = -1.1f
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
			part(root, "f_mid", 0, 0, -6.50f, -6.50f, -60.00f, 13, 13, 120)
			part(root, "f_top", 267, 0, -4.50f, -8.50f, -58.00f, 9, 2, 116)
			part(root, "f_bot", 518, 0, -4.50f, 6.50f, -58.00f, 9, 2, 116)
			part(root, "n1", 672, 184, -6.00f, -6.00f, 60.00f, 12, 12, 20)
			part(root, "n2", 561, 225, -5.00f, -5.00f, 80.00f, 10, 10, 12)
			part(root, "n_glass", 154, 256, -3.00f, -3.50f, 92.00f, 6, 6, 5)
			part(root, "cock", 906, 225, -4.00f, -10.00f, 66.00f, 8, 4, 16)
			part(root, "a1", 737, 184, -6.00f, -6.00f, -80.00f, 12, 12, 20)
			part(root, "a2", 97, 225, -5.00f, -5.00f, -96.00f, 10, 10, 16)
			part(root, "tail_gun", 125, 256, -3.00f, -3.50f, -104.00f, 6, 6, 8)
			part(root, "blister_l", 177, 256, 6.00f, -5.00f, 40.00f, 2, 4, 6)
			part(root, "blister_r", 194, 256, -8.00f, -5.00f, 40.00f, 2, 4, 6)
			part(root, "w1_l", 769, 0, 6.50f, -1.50f, -24.00f, 20, 3, 46)
			part(root, "w1_r", 0, 134, -26.50f, -1.50f, -24.00f, 20, 3, 46)
			part(root, "w2_l", 331, 134, 26.50f, -1.50f, -25.00f, 20, 3, 42)
			part(root, "w2_r", 456, 134, -46.50f, -1.50f, -25.00f, 20, 3, 42)
			part(root, "w3_l", 654, 134, 46.50f, -1.50f, -26.00f, 20, 3, 37)
			part(root, "w3_r", 769, 134, -66.50f, -1.50f, -26.00f, 20, 3, 37)
			part(root, "w4_l", 142, 184, 66.50f, -1.50f, -27.00f, 20, 3, 33)
			part(root, "w4_r", 249, 184, -86.50f, -1.50f, -27.00f, 20, 3, 33)
			part(root, "w5_l", 851, 184, 86.50f, -1.50f, -28.00f, 20, 2, 28)
			part(root, "w5_r", 0, 225, -106.50f, -1.50f, -28.00f, 20, 2, 28)
			part(root, "w6_l", 150, 225, 106.50f, -1.50f, -29.00f, 20, 2, 24)
			part(root, "w6_r", 239, 225, -126.50f, -1.50f, -29.00f, 20, 2, 24)
			part(root, "w7_l", 606, 225, 126.50f, -1.50f, -30.00f, 20, 2, 20)
			part(root, "w7_r", 687, 225, -146.50f, -1.50f, -30.00f, 20, 2, 20)
			part(root, "nac0_l", 133, 134, 20.50f, -3.50f, -31.00f, 7, 7, 42)
			part(root, "spin0_l", 265, 256, 22.50f, -1.50f, -35.00f, 3, 3, 4)
			part(root, "pa0_l", 482, 225, 23.00f, -11.50f, -34.00f, 2, 23, 1)
			part(root, "pb0_l", 355, 256, 12.50f, -1.00f, -34.00f, 23, 2, 1)
			part(root, "nac0_r", 232, 134, -27.50f, -3.50f, -31.00f, 7, 7, 42)
			part(root, "spin0_r", 280, 256, -25.50f, -1.50f, -35.00f, 3, 3, 4)
			part(root, "pa0_r", 489, 225, -25.00f, -11.50f, -34.00f, 2, 23, 1)
			part(root, "pb0_r", 404, 256, -35.50f, -1.00f, -34.00f, 23, 2, 1)
			part(root, "nac1_l", 884, 134, 46.50f, -3.50f, -29.00f, 7, 7, 33)
			part(root, "spin1_l", 295, 256, 48.50f, -1.50f, -33.00f, 3, 3, 4)
			part(root, "pa1_l", 496, 225, 49.00f, -11.50f, -32.00f, 2, 23, 1)
			part(root, "pb1_l", 453, 256, 38.50f, -1.00f, -32.00f, 23, 2, 1)
			part(root, "nac1_r", 0, 184, -53.50f, -3.50f, -29.00f, 7, 7, 33)
			part(root, "spin1_r", 310, 256, -51.50f, -1.50f, -33.00f, 3, 3, 4)
			part(root, "pa1_r", 503, 225, -51.00f, -11.50f, -32.00f, 2, 23, 1)
			part(root, "pb1_r", 502, 256, -61.50f, -1.00f, -32.00f, 23, 2, 1)
			part(root, "nac2_l", 356, 184, 72.50f, -3.50f, -32.00f, 7, 7, 29)
			part(root, "spin2_l", 325, 256, 74.50f, -1.50f, -36.00f, 3, 3, 4)
			part(root, "pa2_l", 510, 225, 75.00f, -11.50f, -35.00f, 2, 23, 1)
			part(root, "pb2_l", 551, 256, 64.50f, -1.00f, -35.00f, 23, 2, 1)
			part(root, "nac2_r", 429, 184, -79.50f, -3.50f, -32.00f, 7, 7, 29)
			part(root, "spin2_r", 340, 256, -77.50f, -1.50f, -36.00f, 3, 3, 4)
			part(root, "pa2_r", 517, 225, -77.00f, -11.50f, -35.00f, 2, 23, 1)
			part(root, "pb2_r", 600, 256, -87.50f, -1.00f, -35.00f, 23, 2, 1)
			part(root, "jet_l", 502, 184, 102.00f, 1.50f, -18.00f, 12, 6, 30)
			part(root, "jet_strut_l", 59, 256, 107.00f, 0.00f, -10.00f, 2, 2, 14)
			part(root, "jet_ex_l", 211, 256, 103.00f, 2.00f, -21.00f, 10, 5, 3)
			part(root, "jet_r", 587, 184, -114.00f, 1.50f, -18.00f, 12, 6, 30)
			part(root, "jet_strut_r", 92, 256, -109.00f, 0.00f, -10.00f, 2, 2, 14)
			part(root, "jet_ex_r", 238, 256, -113.00f, 2.00f, -21.00f, 10, 5, 3)
			part(root, "fin1", 581, 134, -1.00f, -15.00f, -100.00f, 2, 10, 34)
			part(root, "fin2", 81, 184, -1.00f, -25.00f, -102.00f, 2, 10, 28)
			part(root, "fin3", 802, 184, -1.00f, -35.00f, -103.00f, 2, 10, 22)
			part(root, "fin4", 524, 225, -1.00f, -43.00f, -103.00f, 2, 8, 16)
			part(root, "stab1_l", 328, 225, 5.00f, -2.00f, -100.00f, 14, 2, 24)
			part(root, "stab1_r", 405, 225, -19.00f, -2.00f, -100.00f, 14, 2, 24)
			part(root, "stab2_l", 768, 225, 19.00f, -2.00f, -101.00f, 14, 2, 20)
			part(root, "stab2_r", 837, 225, -33.00f, -2.00f, -101.00f, 14, 2, 20)
			part(root, "stab3_l", 955, 225, 33.00f, -2.00f, -102.00f, 14, 2, 15)
			part(root, "stab3_r", 0, 256, -47.00f, -2.00f, -102.00f, 14, 2, 15)
			return LayerDefinition.create(mesh, 1024, 1024)
		}
	}
}
