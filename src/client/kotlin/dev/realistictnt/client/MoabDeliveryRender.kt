package dev.realistictnt.client

import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.math.Axis
import net.minecraft.client.renderer.SubmitNodeCollector
import net.minecraft.client.renderer.block.BlockModelRenderState
import net.minecraft.client.renderer.block.BlockModelResolver
import net.minecraft.client.renderer.entity.TntRenderer
import net.minecraft.client.renderer.texture.OverlayTexture
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.state.BlockState
import kotlin.math.atan2
import kotlin.math.sqrt

/**
 * Shared pieces of the MOAB drop scene: the cradle pallet, the rigging struts and the chute canopy.
 * Each is a plain block model, placed and scaled with the pose stack (1 unit = 1 block = 1 m).
 */
class MoabDeliveryParts(private val blockModelResolver: BlockModelResolver) {
	/** Plain iron block, used for the pallet and the rigging struts. */
	val metal: BlockModelRenderState = BlockModelRenderState()

	/** Chute canopy: the MOAB parachute block model. */
	val canopy: BlockModelRenderState = BlockModelRenderState()

	fun resolve(canopyState: BlockState) {
		blockModelResolver.update(metal, Blocks.IRON_BLOCK.defaultBlockState(), TntRenderer.BLOCK_DISPLAY_CONTEXT)
		blockModelResolver.update(canopy, canopyState, TntRenderer.BLOCK_DISPLAY_CONTEXT)
	}

	/** Submits a box of [sx] x [sy] x [sz] blocks centred on ([cx], [cy], [cz]) in the current pose. */
	fun submitBox(
		model: BlockModelRenderState,
		poseStack: PoseStack,
		collector: SubmitNodeCollector,
		light: Int,
		outline: Int,
		cx: Float, cy: Float, cz: Float,
		sx: Float, sy: Float, sz: Float,
	) {
		if (model.isEmpty) return
		poseStack.pushPose()
		poseStack.translate(cx, cy, cz)
		poseStack.scale(sx, sy, sz)
		poseStack.translate(-0.5f, -0.5f, -0.5f)
		model.submit(poseStack, collector, light, OverlayTexture.NO_OVERLAY, outline)
		poseStack.popPose()
	}

	/**
	 * Submits a thin strut from [from] to [to] (block coordinates in the current pose). The strut is a
	 * unit block stretched along its length; it is turned to the direction with two rotations.
	 */
	fun submitStrut(
		model: BlockModelRenderState,
		poseStack: PoseStack,
		collector: SubmitNodeCollector,
		light: Int,
		outline: Int,
		from: FloatArray,
		to: FloatArray,
		thickness: Float,
	) {
		if (model.isEmpty) return
		val dx = (to[0] - from[0]).toDouble()
		val dy = (to[1] - from[1]).toDouble()
		val dz = (to[2] - from[2]).toDouble()
		val length = sqrt(dx * dx + dy * dy + dz * dz)
		if (length < 1.0e-4) return
		val horizontal = sqrt(dx * dx + dz * dz)
		// RotY(b) * RotX(a) maps +Y onto the direction (dx, dy, dz) / length.
		val yawToDir = Math.toDegrees(atan2(dx, dz)).toFloat()
		val pitchToDir = Math.toDegrees(atan2(horizontal, dy)).toFloat()
		poseStack.pushPose()
		poseStack.translate(from[0], from[1], from[2])
		poseStack.rotateDegrees(Axis.YP, yawToDir)
		poseStack.rotateDegrees(Axis.XP, pitchToDir)
		poseStack.scale(thickness, length.toFloat(), thickness)
		poseStack.translate(-0.5f, 0.0f, -0.5f)
		model.submit(poseStack, collector, light, OverlayTexture.NO_OVERLAY, outline)
		poseStack.popPose()
	}
}
