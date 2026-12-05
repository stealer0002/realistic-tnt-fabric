package dev.realistictnt.client

import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.math.Axis
import dev.realistictnt.MoabBlock
import dev.realistictnt.MoabEntity
import dev.realistictnt.MoabPart
import dev.realistictnt.ModContent
import net.minecraft.client.renderer.SubmitNodeCollector
import net.minecraft.client.renderer.block.BlockModelRenderState
import net.minecraft.client.renderer.block.BlockModelResolver
import net.minecraft.client.renderer.entity.EntityRenderer
import net.minecraft.client.renderer.entity.EntityRendererProvider
import net.minecraft.client.renderer.entity.TntMinecartRenderer
import net.minecraft.client.renderer.entity.TntRenderer
import net.minecraft.client.renderer.entity.state.EntityRenderState
import net.minecraft.client.renderer.state.level.CameraRenderState
import net.minecraft.client.renderer.texture.OverlayTexture
import net.minecraft.core.Direction
import net.minecraft.world.phys.AABB
import kotlin.math.cos
import kotlin.math.sin

class MoabRenderState : EntityRenderState() {
	var aerial: Boolean = false
	var parachute: Boolean = true
	var fuseRemainingInTicks: Float = 80.0f
	var yaw: Float = 0.0f
	val noseModel: BlockModelRenderState = BlockModelRenderState()
	val coreModel: BlockModelRenderState = BlockModelRenderState()
	val tailModel: BlockModelRenderState = BlockModelRenderState()
	val parachuteModel: BlockModelRenderState = BlockModelRenderState()
}

/**
 * Renders the 3-block GBU-43/B MOAB either vertically nose-down with an optional swaying canopy
 * during an aerial drop, or horizontally in its cradle with TNT swell/flash when armed on the ground.
 */
class MoabRenderer(context: EntityRendererProvider.Context) : EntityRenderer<MoabEntity, MoabRenderState>(context) {
	private val blockModelResolver: BlockModelResolver = context.blockModelResolver

	init {
		shadowRadius = 0.7f
	}

	override fun createRenderState(): MoabRenderState = MoabRenderState()

	override fun getBoundingBoxForCulling(entity: MoabEntity, partialTick: Float): AABB =
		super.getBoundingBoxForCulling(entity, partialTick).inflate(2.0, 4.5, 2.0)

	override fun extractRenderState(entity: MoabEntity, state: MoabRenderState, partialTick: Float) {
		super.extractRenderState(entity, state, partialTick)
		state.aerial = entity.isAerial()
		state.parachute = entity.hasParachute()
		state.fuseRemainingInTicks = (entity.fuse().toFloat() - partialTick).coerceAtLeast(0.0f)
		state.yaw = entity.bombYaw()
		state.ageInTicks = entity.tickCount + partialTick

		// Always extract with Direction.NORTH so submit() applies continuous entity yaw rotation.
		val base = ModContent.MOAB.defaultBlockState().setValue(MoabBlock.FACING, Direction.NORTH)
		val nosePart = if (state.aerial) MoabPart.NOSE_AIR else MoabPart.NOSE
		val corePart = if (state.aerial) MoabPart.CORE_AIR else MoabPart.CORE
		val tailPart = if (state.aerial) MoabPart.TAIL_AIR else MoabPart.TAIL
		blockModelResolver.update(state.noseModel, base.setValue(MoabBlock.PART, nosePart), TntRenderer.BLOCK_DISPLAY_CONTEXT)
		blockModelResolver.update(state.coreModel, base.setValue(MoabBlock.PART, corePart), TntRenderer.BLOCK_DISPLAY_CONTEXT)
		blockModelResolver.update(state.tailModel, base.setValue(MoabBlock.PART, tailPart), TntRenderer.BLOCK_DISPLAY_CONTEXT)
		blockModelResolver.update(state.parachuteModel, base.setValue(MoabBlock.PART, MoabPart.PARACHUTE), TntRenderer.BLOCK_DISPLAY_CONTEXT)
	}

	override fun submit(
		state: MoabRenderState,
		poseStack: PoseStack,
		submitNodeCollector: SubmitNodeCollector,
		cameraState: CameraRenderState,
	) {
		poseStack.pushPose()
		// Block models orient nose toward -Z (NORTH, yaw=180), so 180 - yaw maps yaw to world XZ.
		poseStack.rotateDegrees(Axis.YP, 180.0f - state.yaw)

		if (state.aerial) {
			val swayZ = if (state.parachute) sin(state.ageInTicks * 0.14f) * 3.0f else 0.0f
			val swayX = if (state.parachute) cos(state.ageInTicks * 0.11f) * 2.0f else 0.0f

			if (state.parachute && !state.parachuteModel.isEmpty) {
				poseStack.pushPose()
				poseStack.translate(0.0f, 2.85f, 0.0f)
				poseStack.rotateDegrees(Axis.ZP, swayZ)
				poseStack.rotateDegrees(Axis.XP, swayX)
				poseStack.translate(-0.5f, 0.0f, -0.5f)
				state.parachuteModel.submit(
					poseStack,
					submitNodeCollector,
					state.lightCoords,
					OverlayTexture.NO_OVERLAY,
					state.outlineColor,
				)
				poseStack.popPose()
			}

			poseStack.pushPose()
			poseStack.translate(0.0f, 1.5f, 0.0f)
			if (state.parachute) {
				poseStack.rotateDegrees(Axis.ZP, swayZ * 0.65f)
				poseStack.rotateDegrees(Axis.XP, swayX * 0.65f)
			}
			poseStack.rotateDegrees(Axis.XP, -90.0f)
			poseStack.translate(-0.5f, -0.5f, -0.5f)
			submitHullParts(state, poseStack, submitNodeCollector, lit = false)
			poseStack.popPose()
		} else {
			val fuse = state.fuseRemainingInTicks
			if (fuse < 10.0f) {
				val swell = 1.0f + TntRenderer.getSwellAmount(fuse)
				poseStack.scale(swell, swell, swell)
			}
			poseStack.translate(-0.5f, 0.0f, -0.5f)
			submitHullParts(state, poseStack, submitNodeCollector, lit = TntRenderer.isLit(fuse))
		}

		poseStack.popPose()
		super.submit(state, poseStack, submitNodeCollector, cameraState)
	}

	private fun submitHullParts(
		state: MoabRenderState,
		poseStack: PoseStack,
		submitNodeCollector: SubmitNodeCollector,
		lit: Boolean,
	) {
		submitBlockPart(state.coreModel, poseStack, submitNodeCollector, state.lightCoords, lit, state.outlineColor, 0.0f)
		submitBlockPart(state.noseModel, poseStack, submitNodeCollector, state.lightCoords, lit, state.outlineColor, -1.0f)
		submitBlockPart(state.tailModel, poseStack, submitNodeCollector, state.lightCoords, lit, state.outlineColor, 1.0f)
	}

	private fun submitBlockPart(
		model: BlockModelRenderState,
		poseStack: PoseStack,
		submitNodeCollector: SubmitNodeCollector,
		lightCoords: Int,
		lit: Boolean,
		outlineColor: Int,
		zOffset: Float,
	) {
		if (model.isEmpty) return
		poseStack.pushPose()
		if (zOffset != 0.0f) {
			poseStack.translate(0.0f, 0.0f, zOffset)
		}
		if (lit) {
			TntMinecartRenderer.submitWhiteSolidBlock(model, poseStack, submitNodeCollector, lightCoords, true, outlineColor)
		} else {
			model.submit(poseStack, submitNodeCollector, lightCoords, OverlayTexture.NO_OVERLAY, outlineColor)
		}
		poseStack.popPose()
	}
}
