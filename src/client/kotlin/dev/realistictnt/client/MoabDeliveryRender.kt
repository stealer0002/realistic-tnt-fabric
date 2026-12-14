package dev.realistictnt.client

import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.math.Axis
import net.minecraft.client.renderer.MultiBufferSource
import net.minecraft.client.renderer.block.BlockRenderDispatcher
import net.minecraft.client.renderer.entity.TntMinecartRenderer
import net.minecraft.client.renderer.texture.OverlayTexture
import net.minecraft.util.Mth
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.state.BlockState
import kotlin.math.atan2
import kotlin.math.sqrt

/**
 * Shared pieces of the MOAB drop scene: the cradle pallet, the rigging struts and the chute canopy.
 * Each is a plain block model, placed and scaled with the pose stack (1 unit = 1 block = 1 m).
 */
class MoabDeliveryParts(private val blockRenderer: BlockRenderDispatcher) {
	/** Plain iron block, used for the pallet and the rigging struts. */
	val metal: BlockState = Blocks.IRON_BLOCK.defaultBlockState()

	/** Renders a box of [sx] x [sy] x [sz] blocks centred on ([cx], [cy], [cz]) in the current pose. */
	fun renderBox(
		state: BlockState,
		poseStack: PoseStack,
		bufferSource: MultiBufferSource,
		light: Int,
		cx: Float, cy: Float, cz: Float,
		sx: Float, sy: Float, sz: Float,
	) {
		poseStack.pushPose()
		poseStack.translate(cx, cy, cz)
		poseStack.scale(sx, sy, sz)
		poseStack.translate(-0.5f, -0.5f, -0.5f)
		blockRenderer.renderSingleBlock(state, poseStack, bufferSource, light, OverlayTexture.NO_OVERLAY)
		poseStack.popPose()
	}

	/**
	 * Renders a thin strut from [from] to [to] (block coordinates in the current pose). The strut is a
	 * unit block stretched along its length; it is turned to the direction with two rotations.
	 */
	fun renderStrut(
		state: BlockState,
		poseStack: PoseStack,
		bufferSource: MultiBufferSource,
		light: Int,
		from: FloatArray,
		to: FloatArray,
		thickness: Float,
	) {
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
		poseStack.mulPose(Axis.YP.rotationDegrees(yawToDir))
		poseStack.mulPose(Axis.XP.rotationDegrees(pitchToDir))
		poseStack.scale(thickness, length.toFloat(), thickness)
		poseStack.translate(-0.5f, 0.0f, -0.5f)
		blockRenderer.renderSingleBlock(state, poseStack, bufferSource, light, OverlayTexture.NO_OVERLAY)
		poseStack.popPose()
	}

	companion object {
		/** Vanilla 1.21.1 TNT fuse swell scale when remaining fuse is below 10 ticks. */
		fun tntSwellScale(fuseRemaining: Float): Float {
			if (fuseRemaining >= 10.0f) return 1.0f
			val g = Mth.clamp(1.0f - (fuseRemaining + 1.0f) / 10.0f, 0.0f, 1.0f)
			val g2 = g * g
			return 1.0f + g2 * g2 * 0.3f
		}

		/** Vanilla 1.21.1 TNT white-flash phase. */
		fun isTntLit(fuseRemaining: Float): Boolean = (fuseRemaining.toInt() / 5) % 2 == 0

		fun renderBlockPart(
			blockRenderer: BlockRenderDispatcher,
			state: BlockState,
			poseStack: PoseStack,
			bufferSource: MultiBufferSource,
			packedLight: Int,
			lit: Boolean,
			zOffset: Float = 0.0f,
		) {
			poseStack.pushPose()
			if (zOffset != 0.0f) {
				poseStack.translate(0.0f, 0.0f, zOffset)
			}
			if (lit) {
				TntMinecartRenderer.renderWhiteSolidBlock(blockRenderer, state, poseStack, bufferSource, packedLight, true)
			} else {
				blockRenderer.renderSingleBlock(state, poseStack, bufferSource, packedLight, OverlayTexture.NO_OVERLAY)
			}
			poseStack.popPose()
		}
	}
}
