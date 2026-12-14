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
import net.minecraft.client.renderer.MultiBufferSource
import net.minecraft.client.renderer.block.BlockRenderDispatcher
import net.minecraft.client.renderer.entity.EntityRenderer
import net.minecraft.client.renderer.entity.EntityRendererProvider
import net.minecraft.client.renderer.texture.OverlayTexture
import net.minecraft.client.renderer.texture.TextureAtlas
import net.minecraft.core.Direction
import net.minecraft.resources.ResourceLocation
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.state.BlockState

private object OrdnanceRenderHelper {
	fun threeBlockStates(block: Block, useAirModels: Boolean): Array<BlockState> {
		val base = block.defaultBlockState().setValue(ThreeBlockOrdnanceBlock.FACING, Direction.NORTH)
		val nosePart = if (useAirModels) MoabPart.NOSE_AIR else MoabPart.NOSE
		val corePart = if (useAirModels) MoabPart.CORE_AIR else MoabPart.CORE
		val tailPart = if (useAirModels) MoabPart.TAIL_AIR else MoabPart.TAIL
		return arrayOf(
			base.setValue(ThreeBlockOrdnanceBlock.PART, nosePart),
			base.setValue(ThreeBlockOrdnanceBlock.PART, corePart),
			base.setValue(ThreeBlockOrdnanceBlock.PART, tailPart),
			base.setValue(ThreeBlockOrdnanceBlock.PART, MoabPart.PARACHUTE),
		)
	}

	fun renderThreeBlockHull(
		blockRenderer: BlockRenderDispatcher,
		states: Array<BlockState>,
		poseStack: PoseStack,
		bufferSource: MultiBufferSource,
		packedLight: Int,
		lit: Boolean,
	) {
		MoabDeliveryParts.renderBlockPart(blockRenderer, states[1], poseStack, bufferSource, packedLight, lit, 0.0f)
		MoabDeliveryParts.renderBlockPart(blockRenderer, states[0], poseStack, bufferSource, packedLight, lit, -1.0f)
		MoabDeliveryParts.renderBlockPart(blockRenderer, states[2], poseStack, bufferSource, packedLight, lit, 1.0f)
	}

	fun renderPlacedThreeBlock(
		blockRenderer: BlockRenderDispatcher,
		states: Array<BlockState>,
		fuse: Float,
		poseStack: PoseStack,
		bufferSource: MultiBufferSource,
		packedLight: Int,
	) {
		if (fuse < 10.0f) {
			val swell = MoabDeliveryParts.tntSwellScale(fuse)
			poseStack.scale(swell, swell, swell)
		}
		poseStack.translate(-0.5f, 0.0f, -0.5f)
		renderThreeBlockHull(blockRenderer, states, poseStack, bufferSource, packedLight, lit = MoabDeliveryParts.isTntLit(fuse))
	}

	fun renderAerialNoseDownHull(
		blockRenderer: BlockRenderDispatcher,
		states: Array<BlockState>,
		pitchRaw: Float,
		poseStack: PoseStack,
		bufferSource: MultiBufferSource,
		packedLight: Int,
	) {
		val pitch = pitchRaw.coerceIn(0.0f, 1.0f)
		poseStack.pushPose()
		poseStack.translate(0.0f, 0.5f + pitch, 0.0f)
		poseStack.mulPose(Axis.XP.rotationDegrees(-90.0f * pitch))
		poseStack.translate(-0.5f, -0.5f, -0.5f)
		renderThreeBlockHull(blockRenderer, states, poseStack, bufferSource, packedLight, lit = false)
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
) : EntityRenderer<Rds37Entity>(context) {

	private val blockRenderer: BlockRenderDispatcher = context.blockRenderDispatcher

	init {
		shadowRadius = 0.7f
	}

	override fun getTextureLocation(entity: Rds37Entity): ResourceLocation = TextureAtlas.LOCATION_BLOCKS

	override fun render(
		entity: Rds37Entity,
		entityYaw: Float,
		partialTick: Float,
		poseStack: PoseStack,
		bufferSource: MultiBufferSource,
		packedLight: Int,
	) {
		val aerial = entity.isAerial()
		val states = OrdnanceRenderHelper.threeBlockStates(block, useAirModels = aerial)

		poseStack.pushPose()
		poseStack.mulPose(Axis.YP.rotationDegrees(180.0f - entity.bombYaw()))

		if (aerial) {
			OrdnanceRenderHelper.renderAerialNoseDownHull(
				blockRenderer,
				states,
				entity.pitchFraction(),
				poseStack,
				bufferSource,
				packedLight,
			)
			if (entity.hasParachute() && entity.isChuteOpen()) {
				poseStack.pushPose()
				poseStack.translate(0.0f, 2.9f, 0.0f)
				poseStack.scale(2.2f, 2.2f, 2.2f)
				poseStack.translate(-0.5f, 0.0f, -0.5f)
				blockRenderer.renderSingleBlock(states[3], poseStack, bufferSource, packedLight, OverlayTexture.NO_OVERLAY)
				poseStack.popPose()
			}
		} else {
			val fuse = (entity.fuse().toFloat() - partialTick).coerceAtLeast(0.0f)
			OrdnanceRenderHelper.renderPlacedThreeBlock(blockRenderer, states, fuse, poseStack, bufferSource, packedLight)
		}

		poseStack.popPose()
		super.render(entity, entityYaw, partialTick, poseStack, bufferSource, packedLight)
	}
}

/**
 * Renders the 3-block Brazilian Trocano thermobaric device across cradle extraction, freefall with
 * optional drogue chute, and placed ignition.
 */
class TrocanoRenderer(
	context: EntityRendererProvider.Context,
	private val block: Block = ModContent.TROCANO,
) : EntityRenderer<TrocanoEntity>(context) {

	private val blockRenderer: BlockRenderDispatcher = context.blockRenderDispatcher
	private val parts = MoabDeliveryParts(blockRenderer)

	init {
		shadowRadius = 0.7f
	}

	override fun getTextureLocation(entity: TrocanoEntity): ResourceLocation = TextureAtlas.LOCATION_BLOCKS

	override fun render(
		entity: TrocanoEntity,
		entityYaw: Float,
		partialTick: Float,
		poseStack: PoseStack,
		bufferSource: MultiBufferSource,
		packedLight: Int,
	) {
		val aerial = entity.isAerial()
		val freefall = entity.stage() == TrocanoEntity.Stage.FREEFALL
		val states = OrdnanceRenderHelper.threeBlockStates(block, useAirModels = aerial && freefall)

		poseStack.pushPose()
		poseStack.mulPose(Axis.YP.rotationDegrees(180.0f - entity.bombYaw()))

		if (aerial) {
			OrdnanceRenderHelper.renderAerialNoseDownHull(
				blockRenderer,
				states,
				entity.pitchFraction(),
				poseStack,
				bufferSource,
				packedLight,
			)

			if (freefall) {
				if (entity.hasParachute()) {
					poseStack.pushPose()
					poseStack.translate(0.0f, 2.9f, 0.0f)
					poseStack.scale(0.6f, 0.6f, 0.6f)
					poseStack.translate(-0.5f, 0.0f, -0.5f)
					blockRenderer.renderSingleBlock(states[3], poseStack, bufferSource, packedLight, OverlayTexture.NO_OVERLAY)
					poseStack.popPose()
				}
			} else {
				renderExtraction(states[3], poseStack, bufferSource, packedLight)
			}
		} else {
			val fuse = (entity.fuse().toFloat() - partialTick).coerceAtLeast(0.0f)
			OrdnanceRenderHelper.renderPlacedThreeBlock(blockRenderer, states, fuse, poseStack, bufferSource, packedLight)
		}

		poseStack.popPose()
		super.render(entity, entityYaw, partialTick, poseStack, bufferSource, packedLight)
	}

	private fun renderExtraction(
		chuteState: BlockState,
		poseStack: PoseStack,
		bufferSource: MultiBufferSource,
		light: Int,
	) {
		parts.renderBox(parts.metal, poseStack, bufferSource, light, 0.0f, -0.06f, 0.0f, 1.3f, 0.12f, 3.5f)
		val canopyCenter = floatArrayOf(0.0f, 3.2f, 5.6f)
		parts.renderStrut(parts.metal, poseStack, bufferSource, light, floatArrayOf(-0.5f, 0.9f, 1.4f), floatArrayOf(-0.9f, canopyCenter[1], canopyCenter[2]), 0.05f)
		parts.renderStrut(parts.metal, poseStack, bufferSource, light, floatArrayOf(0.5f, 0.9f, 1.4f), floatArrayOf(0.9f, canopyCenter[1], canopyCenter[2]), 0.05f)
		poseStack.pushPose()
		poseStack.translate(canopyCenter[0], canopyCenter[1], canopyCenter[2])
		poseStack.scale(1.4f, 1.4f, 1.4f)
		poseStack.translate(-0.5f, 0.0f, -0.5f)
		blockRenderer.renderSingleBlock(chuteState, poseStack, bufferSource, light, OverlayTexture.NO_OVERLAY)
		poseStack.popPose()
	}
}

/**
 * Renders the 1-block SC 500 general-purpose bomb, pitched along its dive/fall velocity trajectory
 * during Stuka drops or swelling/flashing when primed on the ground.
 */
class Sc500Renderer(context: EntityRendererProvider.Context) : EntityRenderer<Sc500Entity>(context) {

	private val blockRenderer: BlockRenderDispatcher = context.blockRenderDispatcher

	init {
		shadowRadius = 0.45f
	}

	override fun getTextureLocation(entity: Sc500Entity): ResourceLocation = TextureAtlas.LOCATION_BLOCKS

	override fun render(
		entity: Sc500Entity,
		entityYaw: Float,
		partialTick: Float,
		poseStack: PoseStack,
		bufferSource: MultiBufferSource,
		packedLight: Int,
	) {
		val aerial = entity.isAerial()
		val blockState = ModContent.SC500.defaultBlockState()
			.setValue(Sc500Block.FACING, Direction.NORTH)
			.setValue(Sc500Block.AIR, aerial)

		poseStack.pushPose()
		poseStack.mulPose(Axis.YP.rotationDegrees(180.0f - entity.bombYaw()))

		if (aerial) {
			poseStack.translate(0.0f, 0.5f, 0.0f)
			poseStack.mulPose(Axis.XP.rotationDegrees(-entity.bombPitchDeg()))
			poseStack.translate(-0.5f, -0.5f, -0.5f)
			MoabDeliveryParts.renderBlockPart(
				blockRenderer,
				blockState,
				poseStack,
				bufferSource,
				packedLight,
				lit = false,
			)
		} else {
			val fuse = (entity.fuse().toFloat() - partialTick).coerceAtLeast(0.0f)
			if (fuse < 10.0f) {
				val swell = MoabDeliveryParts.tntSwellScale(fuse)
				poseStack.scale(swell, swell, swell)
			}
			poseStack.translate(-0.5f, 0.0f, -0.5f)
			MoabDeliveryParts.renderBlockPart(
				blockRenderer,
				blockState,
				poseStack,
				bufferSource,
				packedLight,
				lit = MoabDeliveryParts.isTntLit(fuse),
			)
		}

		poseStack.popPose()
		super.render(entity, entityYaw, partialTick, poseStack, bufferSource, packedLight)
	}
}
