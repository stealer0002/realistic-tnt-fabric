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

class MoabRenderState : EntityRenderState() {
	var aerial: Boolean = false
	/** True once the cradle is left behind: the bomb is nose-down-capable and uses the freefall (_AIR) models. */
	var freefall: Boolean = false
	/** 0 = horizontal on the cradle, 1 = nose-down. */
	var pitch: Float = 0.0f
	var parachute: Boolean = true
	var fuseRemainingInTicks: Float = 80.0f
	var yaw: Float = 0.0f
	val noseModel: BlockModelRenderState = BlockModelRenderState()
	val coreModel: BlockModelRenderState = BlockModelRenderState()
	val tailModel: BlockModelRenderState = BlockModelRenderState()
	val parachuteModel: BlockModelRenderState = BlockModelRenderState()
}

/**
 * Renders the 3-block Ivy Mike device: a finless, domed steel cylinder. Placed bombs sit horizontally
 * with TNT swell/flash. An air drop lies on its cradle while the extraction chute pulls it out of the
 * ramp, then pitches nose-down on freefall with an optional small drogue. The shape comes from the
 * block models; the freefall (_AIR) models are the same hull, centred on the pitch pivot.
 */
class MoabRenderer(context: EntityRendererProvider.Context) : EntityRenderer<MoabEntity, MoabRenderState>(context) {
	private val blockModelResolver: BlockModelResolver = context.blockModelResolver
	private val parts = MoabDeliveryParts(blockModelResolver)

	init {
		shadowRadius = 0.7f
	}

	override fun createRenderState(): MoabRenderState = MoabRenderState()

	override fun getBoundingBoxForCulling(entity: MoabEntity, partialTick: Float): AABB =
		super.getBoundingBoxForCulling(entity, partialTick).inflate(6.0, 6.0, 6.0)

	override fun extractRenderState(entity: MoabEntity, state: MoabRenderState, partialTick: Float) {
		super.extractRenderState(entity, state, partialTick)
		state.aerial = entity.isAerial()
		state.freefall = entity.stage() == MoabEntity.Stage.FREEFALL
		state.pitch = entity.pitchFraction()
		state.parachute = entity.hasParachute()
		state.fuseRemainingInTicks = (entity.fuse().toFloat() - partialTick).coerceAtLeast(0.0f)
		state.yaw = entity.bombYaw()
		state.ageInTicks = entity.tickCount + partialTick

		// Always extract with Direction.NORTH so submit() applies continuous entity yaw rotation.
		val base = ModContent.MOAB.defaultBlockState().setValue(MoabBlock.FACING, Direction.NORTH)
		// Freefall (*_AIR) parts only while in freefall; on the cradle the bomb uses the plain parts.
		val useFins = state.aerial && state.freefall
		val nosePart = if (useFins) MoabPart.NOSE_AIR else MoabPart.NOSE
		val corePart = if (useFins) MoabPart.CORE_AIR else MoabPart.CORE
		val tailPart = if (useFins) MoabPart.TAIL_AIR else MoabPart.TAIL
		blockModelResolver.update(state.noseModel, base.setValue(MoabBlock.PART, nosePart), TntRenderer.BLOCK_DISPLAY_CONTEXT)
		blockModelResolver.update(state.coreModel, base.setValue(MoabBlock.PART, corePart), TntRenderer.BLOCK_DISPLAY_CONTEXT)
		blockModelResolver.update(state.tailModel, base.setValue(MoabBlock.PART, tailPart), TntRenderer.BLOCK_DISPLAY_CONTEXT)
		val chuteState = base.setValue(MoabBlock.PART, MoabPart.PARACHUTE)
		blockModelResolver.update(state.parachuteModel, chuteState, TntRenderer.BLOCK_DISPLAY_CONTEXT)
		parts.resolve(chuteState)
	}

	override fun submit(
		state: MoabRenderState,
		poseStack: PoseStack,
		submitNodeCollector: SubmitNodeCollector,
		cameraState: CameraRenderState,
	) {
		poseStack.pushPose()
		// Block models orient nose toward -Z (NORTH, yaw=180), so 180 - yaw maps yaw to world XZ.
		// In this frame -Z is the nose (the heading) and +Z is aft, toward the ramp.
		poseStack.rotateDegrees(Axis.YP, 180.0f - state.yaw)

		if (state.aerial) {
			val light = state.lightCoords
			val outline = state.outlineColor
			// Hull: lies on its cradle at pitch 0, rotates about its centre to nose-down at pitch 1.
			// Same pivot as the old fixed nose-down pose (translate 1.5, rotate -90) at pitch 1.
			val pitch = state.pitch.coerceIn(0.0f, 1.0f)
			poseStack.pushPose()
			poseStack.translate(0.0f, 0.5f + pitch, 0.0f)
			poseStack.rotateDegrees(Axis.XP, -90.0f * pitch)
			poseStack.translate(-0.5f, -0.5f, -0.5f)
			submitHullParts(state, poseStack, submitNodeCollector, lit = false)
			poseStack.popPose()

			if (state.freefall) {
				if (state.parachute && !state.parachuteModel.isEmpty) {
					// Small stabilising drogue above the tail, which points up once the bomb is nose-down.
					poseStack.pushPose()
					poseStack.translate(0.0f, 2.9f, 0.0f)
					poseStack.scale(0.6f, 0.6f, 0.6f)
					poseStack.translate(-0.5f, 0.0f, -0.5f)
					state.parachuteModel.submit(poseStack, submitNodeCollector, light, OverlayTexture.NO_OVERLAY, outline)
					poseStack.popPose()
				}
			} else {
				submitExtraction(poseStack, submitNodeCollector, light, outline)
			}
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

	/**
	 * Cradle pallet under the bomb, and the extraction chute trailing aft with its rigging. The bomb's
	 * entity origin is the bottom of its hull; the hull spans y 0..1 and z -1.5..1.5 (nose at -Z).
	 */
	private fun submitExtraction(poseStack: PoseStack, collector: SubmitNodeCollector, light: Int, outline: Int) {
		parts.submitBox(parts.metal, poseStack, collector, light, outline, 0.0f, -0.06f, 0.0f, 1.3f, 0.12f, 3.5f)
		val canopyCenter = floatArrayOf(0.0f, 3.2f, 5.6f)
		parts.submitStrut(parts.metal, poseStack, collector, light, outline, floatArrayOf(-0.5f, 0.9f, 1.4f), canopyCenter.withX(-0.9f), 0.05f)
		parts.submitStrut(parts.metal, poseStack, collector, light, outline, floatArrayOf(0.5f, 0.9f, 1.4f), canopyCenter.withX(0.9f), 0.05f)
		poseStack.pushPose()
		poseStack.translate(canopyCenter[0], canopyCenter[1], canopyCenter[2])
		poseStack.scale(1.4f, 1.4f, 1.4f)
		poseStack.translate(-0.5f, 0.0f, -0.5f)
		parts.canopy.submit(poseStack, collector, light, OverlayTexture.NO_OVERLAY, outline)
		poseStack.popPose()
	}

	private fun FloatArray.withX(x: Float): FloatArray = floatArrayOf(x, this[1], this[2])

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
