package dev.realistictnt.client

import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.math.Axis
import dev.realistictnt.MoabPart
import dev.realistictnt.ModContent
import dev.realistictnt.Rds37Entity
import dev.realistictnt.Sc500Block
import dev.realistictnt.Sc500Entity
import dev.realistictnt.ThreeBlockOrdnanceBlock
import dev.realistictnt.TrocanoEntity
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
import net.minecraft.world.level.block.Block
import net.minecraft.world.phys.AABB

class ThreeBlockOrdnanceRenderState : EntityRenderState() {
	var aerial: Boolean = false
	var freefall: Boolean = false
	var chuteOpen: Boolean = false
	var pitch: Float = 0.0f
	var parachute: Boolean = true
	var fuseRemainingInTicks: Float = 80.0f
	var yaw: Float = 0.0f
	val noseModel: BlockModelRenderState = BlockModelRenderState()
	val coreModel: BlockModelRenderState = BlockModelRenderState()
	val tailModel: BlockModelRenderState = BlockModelRenderState()
	val parachuteModel: BlockModelRenderState = BlockModelRenderState()
}

private object OrdnanceRenderHelper {
	fun extractThreeBlockModels(
		resolver: BlockModelResolver,
		parts: MoabDeliveryParts,
		block: Block,
		state: ThreeBlockOrdnanceRenderState,
		useAirModels: Boolean,
	) {
		val base = block.defaultBlockState().setValue(ThreeBlockOrdnanceBlock.FACING, Direction.NORTH)
		val nosePart = if (useAirModels) MoabPart.NOSE_AIR else MoabPart.NOSE
		val corePart = if (useAirModels) MoabPart.CORE_AIR else MoabPart.CORE
		val tailPart = if (useAirModels) MoabPart.TAIL_AIR else MoabPart.TAIL
		resolver.update(state.noseModel, base.setValue(ThreeBlockOrdnanceBlock.PART, nosePart), TntRenderer.BLOCK_DISPLAY_CONTEXT)
		resolver.update(state.coreModel, base.setValue(ThreeBlockOrdnanceBlock.PART, corePart), TntRenderer.BLOCK_DISPLAY_CONTEXT)
		resolver.update(state.tailModel, base.setValue(ThreeBlockOrdnanceBlock.PART, tailPart), TntRenderer.BLOCK_DISPLAY_CONTEXT)
		val chuteState = base.setValue(ThreeBlockOrdnanceBlock.PART, MoabPart.PARACHUTE)
		resolver.update(state.parachuteModel, chuteState, TntRenderer.BLOCK_DISPLAY_CONTEXT)
		parts.resolve(chuteState)
	}

	fun submitThreeBlockHull(
		state: ThreeBlockOrdnanceRenderState,
		poseStack: PoseStack,
		collector: SubmitNodeCollector,
		lit: Boolean,
	) {
		submitBlockPart(state.coreModel, poseStack, collector, state.lightCoords, lit, state.outlineColor, 0.0f)
		submitBlockPart(state.noseModel, poseStack, collector, state.lightCoords, lit, state.outlineColor, -1.0f)
		submitBlockPart(state.tailModel, poseStack, collector, state.lightCoords, lit, state.outlineColor, 1.0f)
	}

	fun submitPlacedThreeBlock(
		state: ThreeBlockOrdnanceRenderState,
		poseStack: PoseStack,
		collector: SubmitNodeCollector,
	) {
		val fuse = state.fuseRemainingInTicks
		if (fuse < 10.0f) {
			val swell = 1.0f + TntRenderer.getSwellAmount(fuse)
			poseStack.scale(swell, swell, swell)
		}
		poseStack.translate(-0.5f, 0.0f, -0.5f)
		submitThreeBlockHull(state, poseStack, collector, lit = TntRenderer.isLit(fuse))
	}

	fun submitAerialNoseDownHull(
		state: ThreeBlockOrdnanceRenderState,
		poseStack: PoseStack,
		collector: SubmitNodeCollector,
	) {
		val pitch = state.pitch.coerceIn(0.0f, 1.0f)
		poseStack.pushPose()
		poseStack.translate(0.0f, 0.5f + pitch, 0.0f)
		poseStack.rotateDegrees(Axis.XP, -90.0f * pitch)
		poseStack.translate(-0.5f, -0.5f, -0.5f)
		submitThreeBlockHull(state, poseStack, collector, lit = false)
		poseStack.popPose()
	}

	fun submitBlockPart(
		model: BlockModelRenderState,
		poseStack: PoseStack,
		collector: SubmitNodeCollector,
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
			TntMinecartRenderer.submitWhiteSolidBlock(model, poseStack, collector, lightCoords, true, outlineColor)
		} else {
			model.submit(poseStack, collector, lightCoords, OverlayTexture.NO_OVERLAY, outlineColor)
		}
		poseStack.popPose()
	}
}

/**
 * Renders the 3-block Soviet RDS-37 thermonuclear bomb (dark body with red hammer & sickle) and
 * its large parachute canopy during high-altitude airburst drops.
 */
class Rds37Renderer(
	context: EntityRendererProvider.Context,
	private val block: Block = ModContent.RDS37,
) : EntityRenderer<Rds37Entity, ThreeBlockOrdnanceRenderState>(context) {

	private val blockModelResolver: BlockModelResolver = context.blockModelResolver
	private val parts = MoabDeliveryParts(blockModelResolver)

	init {
		shadowRadius = 0.7f
	}

	override fun createRenderState(): ThreeBlockOrdnanceRenderState = ThreeBlockOrdnanceRenderState()

	override fun getBoundingBoxForCulling(entity: Rds37Entity, partialTick: Float): AABB =
		super.getBoundingBoxForCulling(entity, partialTick).inflate(6.0, 8.0, 6.0)

	override fun extractRenderState(entity: Rds37Entity, state: ThreeBlockOrdnanceRenderState, partialTick: Float) {
		super.extractRenderState(entity, state, partialTick)
		state.aerial = entity.isAerial()
		state.freefall = true
		state.chuteOpen = entity.isChuteOpen()
		state.pitch = entity.pitchFraction()
		state.parachute = entity.hasParachute()
		state.fuseRemainingInTicks = (entity.fuse().toFloat() - partialTick).coerceAtLeast(0.0f)
		state.yaw = entity.bombYaw()
		state.ageInTicks = entity.tickCount + partialTick

		OrdnanceRenderHelper.extractThreeBlockModels(
			resolver = blockModelResolver,
			parts = parts,
			block = block,
			state = state,
			useAirModels = state.aerial,
		)
	}

	override fun submit(
		state: ThreeBlockOrdnanceRenderState,
		poseStack: PoseStack,
		submitNodeCollector: SubmitNodeCollector,
		cameraState: CameraRenderState,
	) {
		poseStack.pushPose()
		poseStack.rotateDegrees(Axis.YP, 180.0f - state.yaw)

		if (state.aerial) {
			OrdnanceRenderHelper.submitAerialNoseDownHull(state, poseStack, submitNodeCollector)
			if (state.parachute && state.chuteOpen && !state.parachuteModel.isEmpty) {
				poseStack.pushPose()
				poseStack.translate(0.0f, 2.9f, 0.0f)
				poseStack.scale(2.2f, 2.2f, 2.2f)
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
		} else {
			OrdnanceRenderHelper.submitPlacedThreeBlock(state, poseStack, submitNodeCollector)
		}

		poseStack.popPose()
		super.submit(state, poseStack, submitNodeCollector, cameraState)
	}
}

/**
 * Renders the 3-block Brazilian Trocano thermobaric device across cradle extraction, freefall with
 * optional drogue chute, and placed ignition.
 */
class TrocanoRenderer(
	context: EntityRendererProvider.Context,
	private val block: Block = ModContent.TROCANO,
) : EntityRenderer<TrocanoEntity, ThreeBlockOrdnanceRenderState>(context) {

	private val blockModelResolver: BlockModelResolver = context.blockModelResolver
	private val parts = MoabDeliveryParts(blockModelResolver)

	init {
		shadowRadius = 0.7f
	}

	override fun createRenderState(): ThreeBlockOrdnanceRenderState = ThreeBlockOrdnanceRenderState()

	override fun getBoundingBoxForCulling(entity: TrocanoEntity, partialTick: Float): AABB =
		super.getBoundingBoxForCulling(entity, partialTick).inflate(6.0, 6.0, 6.0)

	override fun extractRenderState(entity: TrocanoEntity, state: ThreeBlockOrdnanceRenderState, partialTick: Float) {
		super.extractRenderState(entity, state, partialTick)
		state.aerial = entity.isAerial()
		state.freefall = entity.stage() == TrocanoEntity.Stage.FREEFALL
		state.chuteOpen = true
		state.pitch = entity.pitchFraction()
		state.parachute = entity.hasParachute()
		state.fuseRemainingInTicks = (entity.fuse().toFloat() - partialTick).coerceAtLeast(0.0f)
		state.yaw = entity.bombYaw()
		state.ageInTicks = entity.tickCount + partialTick

		OrdnanceRenderHelper.extractThreeBlockModels(
			resolver = blockModelResolver,
			parts = parts,
			block = block,
			state = state,
			useAirModels = state.aerial && state.freefall,
		)
	}

	override fun submit(
		state: ThreeBlockOrdnanceRenderState,
		poseStack: PoseStack,
		submitNodeCollector: SubmitNodeCollector,
		cameraState: CameraRenderState,
	) {
		poseStack.pushPose()
		poseStack.rotateDegrees(Axis.YP, 180.0f - state.yaw)

		if (state.aerial) {
			val light = state.lightCoords
			val outline = state.outlineColor
			OrdnanceRenderHelper.submitAerialNoseDownHull(state, poseStack, submitNodeCollector)

			if (state.freefall) {
				if (state.parachute && !state.parachuteModel.isEmpty) {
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
			OrdnanceRenderHelper.submitPlacedThreeBlock(state, poseStack, submitNodeCollector)
		}

		poseStack.popPose()
		super.submit(state, poseStack, submitNodeCollector, cameraState)
	}

	private fun submitExtraction(poseStack: PoseStack, collector: SubmitNodeCollector, light: Int, outline: Int) {
		parts.submitBox(parts.metal, poseStack, collector, light, outline, 0.0f, -0.06f, 0.0f, 1.3f, 0.12f, 3.5f)
		val canopyCenter = floatArrayOf(0.0f, 3.2f, 5.6f)
		parts.submitStrut(parts.metal, poseStack, collector, light, outline, floatArrayOf(-0.5f, 0.9f, 1.4f), floatArrayOf(-0.9f, canopyCenter[1], canopyCenter[2]), 0.05f)
		parts.submitStrut(parts.metal, poseStack, collector, light, outline, floatArrayOf(0.5f, 0.9f, 1.4f), floatArrayOf(0.9f, canopyCenter[1], canopyCenter[2]), 0.05f)
		poseStack.pushPose()
		poseStack.translate(canopyCenter[0], canopyCenter[1], canopyCenter[2])
		poseStack.scale(1.4f, 1.4f, 1.4f)
		poseStack.translate(-0.5f, 0.0f, -0.5f)
		parts.canopy.submit(poseStack, collector, light, OverlayTexture.NO_OVERLAY, outline)
		poseStack.popPose()
	}
}

class Sc500RenderState : EntityRenderState() {
	var aerial: Boolean = false
	var yaw: Float = 0.0f
	var pitchDeg: Float = 0.0f
	var fuseRemainingInTicks: Float = 80.0f
	val model: BlockModelRenderState = BlockModelRenderState()
}

/**
 * Renders the 1-block SC 500 general-purpose bomb, pitched along its dive/fall velocity trajectory
 * during Stuka drops or swelling/flashing when primed on the ground.
 */
class Sc500Renderer(context: EntityRendererProvider.Context) :
	EntityRenderer<Sc500Entity, Sc500RenderState>(context) {

	private val blockModelResolver: BlockModelResolver = context.blockModelResolver

	init {
		shadowRadius = 0.45f
	}

	override fun createRenderState(): Sc500RenderState = Sc500RenderState()

	override fun extractRenderState(entity: Sc500Entity, state: Sc500RenderState, partialTick: Float) {
		super.extractRenderState(entity, state, partialTick)
		state.aerial = entity.isAerial()
		state.yaw = entity.bombYaw()
		state.pitchDeg = entity.bombPitchDeg()
		state.fuseRemainingInTicks = (entity.fuse().toFloat() - partialTick).coerceAtLeast(0.0f)
		state.ageInTicks = entity.tickCount + partialTick

		val blockState = ModContent.SC500.defaultBlockState()
			.setValue(Sc500Block.FACING, Direction.NORTH)
			.setValue(Sc500Block.AIR, state.aerial)
		blockModelResolver.update(state.model, blockState, TntRenderer.BLOCK_DISPLAY_CONTEXT)
	}

	override fun submit(
		state: Sc500RenderState,
		poseStack: PoseStack,
		submitNodeCollector: SubmitNodeCollector,
		cameraState: CameraRenderState,
	) {
		poseStack.pushPose()
		poseStack.rotateDegrees(Axis.YP, 180.0f - state.yaw)

		if (state.aerial) {
			poseStack.translate(0.0f, 0.5f, 0.0f)
			poseStack.rotateDegrees(Axis.XP, -state.pitchDeg)
			poseStack.translate(-0.5f, -0.5f, -0.5f)
			OrdnanceRenderHelper.submitBlockPart(
				state.model,
				poseStack,
				submitNodeCollector,
				state.lightCoords,
				lit = false,
				state.outlineColor,
				0.0f,
			)
		} else {
			val fuse = state.fuseRemainingInTicks
			if (fuse < 10.0f) {
				val swell = 1.0f + TntRenderer.getSwellAmount(fuse)
				poseStack.scale(swell, swell, swell)
			}
			poseStack.translate(-0.5f, 0.0f, -0.5f)
			OrdnanceRenderHelper.submitBlockPart(
				state.model,
				poseStack,
				submitNodeCollector,
				state.lightCoords,
				lit = TntRenderer.isLit(fuse),
				state.outlineColor,
				0.0f,
			)
		}

		poseStack.popPose()
		super.submit(state, poseStack, submitNodeCollector, cameraState)
	}
}
