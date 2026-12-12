package dev.realistictnt.client

import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.math.Axis
import dev.realistictnt.DroneEntity
import dev.realistictnt.RealisticTnt
import net.minecraft.client.model.EntityModel
import net.minecraft.client.model.geom.ModelLayerLocation
import net.minecraft.client.model.geom.ModelPart
import net.minecraft.client.model.geom.PartPose
import net.minecraft.client.model.geom.builders.CubeListBuilder
import net.minecraft.client.model.geom.builders.LayerDefinition
import net.minecraft.client.model.geom.builders.MeshDefinition
import net.minecraft.client.renderer.SubmitNodeCollector
import net.minecraft.client.renderer.entity.EntityRenderer
import net.minecraft.client.renderer.entity.EntityRendererProvider
import net.minecraft.client.renderer.entity.state.EntityRenderState
import net.minecraft.client.renderer.rendertype.RenderTypes
import net.minecraft.client.renderer.state.level.CameraRenderState
import net.minecraft.client.renderer.texture.OverlayTexture
import net.minecraft.resources.Identifier

import dev.realistictnt.core.DroneKind
import dev.realistictnt.core.BlastConfig
import kotlin.math.sin
import kotlin.math.cos

class DroneRenderState : EntityRenderState() {
	var yaw = 0f
	var tilt = 0f
	var bank = 0f
	var pitch = 0f
	var spin = 0f
	var hidden = false
	var detailed = true
	var worn = false
	var kind = DroneKind.SCOUT
	var paint = -1
	var lamp = -1
}

private class DroneModel(root: ModelPart, pass: String) : EntityModel<DroneRenderState>(root, RenderTypes::entitySolid) {
	private val rotors = Array(4) { root.getChild("rotor$it") }
	private val camera = root.getChild("camera")
	private val extras = DroneKind.entries.map { root.getChild(it.id) }
	private val wear = root.getChild("wear")
	private val detail = root.getChild("detail")
	private val body = pass == "body"

	init {
		for (name in listOf("body", "paint", "lamps")) root.getChild(name).visible = pass == name
		for (rotor in rotors) rotor.visible = body
		camera.visible = body
	}

	override fun setupAnim(state: DroneRenderState) {
		super.setupAnim(state)
		for (i in rotors.indices) rotors[i].yRot = if (i == 1 || i == 2) -state.spin else state.spin
		camera.xRot = -state.pitch
		wear.visible = body && state.worn
		detail.visible = body && state.detailed
		for (i in extras.indices) extras[i].visible = body && state.kind.ordinal == i
	}
}

class DroneRenderer(context: EntityRendererProvider.Context) : EntityRenderer<DroneEntity, DroneRenderState>(context) {
	private val body = DroneModel(context.bakeLayer(LAYER), "body")
	private val paint = DroneModel(context.bakeLayer(LAYER), "paint")
	private val lamps = DroneModel(context.bakeLayer(LAYER), "lamps")

	override fun createRenderState() = DroneRenderState()

	override fun extractRenderState(entity: DroneEntity, state: DroneRenderState, partialTick: Float) {
		super.extractRenderState(entity, state, partialTick)
		val cfg = BlastConfig.get()
		val distance = state.distanceToCameraSq
		state.hidden = entity === DroneClient.drone || distance > cfg.droneDraw * cfg.droneDraw
		state.detailed = cfg.droneDetail && distance < 32 * 32
		state.kind = entity.kind
		state.worn = entity.wear >= 25
		state.paint = (if (entity.paint == 0) entity.kind.paint else entity.paint) or 0xFF000000.toInt()
		val t = entity.tickCount + partialTick
		state.lamp = when {
			entity.battery <= 10 -> if (t.toInt() % 12 < 6) 0xFF342F else 0x601510
			entity.charging -> if (t.toInt() % 24 < 16) 0x71FF48 else 0x199746
			entity.flying -> entity.kind.lamp
			else -> 0x514E46
		} or 0xFF000000.toInt()
		state.yaw = entity.yRot
		state.pitch = Math.toRadians(entity.xRot.toDouble()).toFloat()
		state.spin = entity.rotorPhase + partialTick * entity.rotorSpeed
		val angle = Math.toRadians(state.yaw.toDouble())
		val dx = entity.x - entity.xo
		val dz = entity.z - entity.zo
		val factor = if (entity.flying && cfg.droneAnimation) 28.0 else 0.0
		state.tilt = ((dz * cos(angle) - dx * sin(angle)) * factor).toFloat().coerceIn(-16f, 16f)
		state.bank = ((dx * cos(angle) + dz * sin(angle)) * -factor).toFloat().coerceIn(-16f, 16f)
	}

	override fun submit(state: DroneRenderState, poseStack: PoseStack, collector: SubmitNodeCollector, camera: CameraRenderState) {
		if (state.hidden) return
		poseStack.pushPose()
		poseStack.rotateDegrees(Axis.YP, -state.yaw)
		poseStack.rotateDegrees(Axis.XP, state.tilt)
		poseStack.rotateDegrees(Axis.ZP, state.bank)
		val s = if (state.kind == DroneKind.MINI) 0.49f else 0.86f
		poseStack.scale(-s, -s, s)
		val renderType = body.renderType(TEXTURE)
		collector.submitModel(body, state, poseStack, renderType, state.lightCoords, OverlayTexture.NO_OVERLAY, state.outlineColor)
		collector.submitModel(paint, state, poseStack, renderType, state.lightCoords, OverlayTexture.NO_OVERLAY, state.paint, null, state.outlineColor)
		val light = if (BlastConfig.get().droneLeds) 0xF000F0 else state.lightCoords
		collector.submitModel(lamps, state, poseStack, renderType, light, OverlayTexture.NO_OVERLAY, state.lamp, null, 0)
		poseStack.popPose()
		super.submit(state, poseStack, collector, camera)
	}

	companion object {
		val LAYER = ModelLayerLocation(Identifier.fromNamespaceAndPath(RealisticTnt.MOD_ID, "drone"), "main")
		private val TEXTURE = Identifier.fromNamespaceAndPath(RealisticTnt.MOD_ID, "textures/entity/drone.png")

		// 64 px box UV. Each 16×16 swatch has its own material and edge highlights.
		fun layer(): LayerDefinition {
			val mesh = MeshDefinition()
			val parts = linkedMapOf<String, Pair<CubeListBuilder, PartPose>>()
			fun part(name: String, pose: PartPose = PartPose.ZERO): CubeListBuilder {
				val builder = CubeListBuilder.create()
				parts[name] = builder to pose
				return builder
			}
			fun CubeListBuilder.box(material: Int, x: Number, y: Number, z: Number, w: Number, h: Number, d: Number) =
				texOffs(material % 4 * 16, material / 4 * 16).addBox(x.toFloat(), y.toFloat(), z.toFloat(), w.toFloat(), h.toFloat(), d.toFloat())

			val body = part("body").box(0,-3,-5,-3,6,3,6).box(4,-2,-2,-2,4,1,4)
			val cap = part("paint").box(8,-3.15,-5.8,-3.1,6.3,1.5,6.2).box(8,-2.5,-6.3,-2.5,5,0.5,5)
			val lamps = part("lamps").box(9,-1.5,-4,-3.08,3,1,0.25)
			val detail = part("detail")
			for (i in 0..3) {
				val sx = if (i and 1 == 0) -1 else 1
				val sz = if (i < 2) -1 else 1
				val x = 6 * sx
				val z = 5 * sz
				body.box(1, if (sx < 0) -6 else 2,-4,sz*2-0.75,4,1.5,1.5)
					.box(0,x-0.8,-4,minOf(z,sz*2)-0.75,1.6,1.5,4.5)
					.box(4,x-1,-5.7,z-1,2,2,2).box(0,x-1,-6.7,z-1,2,0.5,2)
					.box(0,sx*2-0.5,-2.5,sz*2-0.5,1,2.5,1)
				lamps.box(9,x-1.02,-6.2,z-1.02,2.04,0.55,2.04)
				detail.box(2,x-0.5,-7.6,z-0.5,1,0.8,1)
				cap.box(8,x-1.01,-4.5,z-1.01,2.02,0.8,2.02)
				part("rotor$i", PartPose.offset(x.toFloat(),-7f,z.toFloat()))
					.box(2,-3.7,-0.2,-0.65,7.4,0.4,1.3)
			}
			part("camera", PartPose.offset(0f,-2.6f,3.4f))
				.box(0,-1.7,-1.7,-1,3.4,3.4,2).box(3,-1.1,-1.1,1,2.2,2.2,0.6)
				.box(7,-0.8,-0.9,1.61,0.7,0.7,0.1)
			part("wear").box(5,-1,-6.36,-2,0.45,0.15,3).box(5,-0.6,-6.36,0,1.6,0.15,0.45)
			for (k in DroneKind.entries) {
				val extra = part(k.id)
				when (k) {
					DroneKind.CARTOGRAPHER -> extra.box(6,-2,-6.5,-2,4,0.2,4)
					DroneKind.ENVIRONMENT -> {
						for (i in -1..1) extra.box(0,-1.6,-6.5,i-0.25,3.2,0.2,0.5)
						for (i in -1..1) extra.box(10,i-0.4,-5.6,3.12,0.8,1,0.3)
						for (i in intArrayOf(-4,3)) extra.box(11,i,-5,-2,1,3,4)
					}
					DroneKind.CINEMA -> {
						extra.box(12,-0.8,-6.45,-2.55,1.6,0.25,5.1)
						for (i in intArrayOf(-5,3)) extra.box(8,i,-4.7,-2,2,2.6,4).box(12,i,-4.6,2,2,1,0.2)
					}
					DroneKind.RESCUE -> extra.box(13,-2,-6.5,-0.5,4,0.2,1).box(13,-0.5,-6.5,-2,1,0.2,4)
					DroneKind.CARGO -> extra.box(14,-2.5,-2,-3,5,2,4).box(1,-0.5,-2.1,-3.1,1,2.1,4.2)
					DroneKind.INDUSTRIAL -> extra.box(2,-2,-6.9,-2,4,0.6,4).box(11,-2,-4.7,-3.3,4,1,0.4)
					DroneKind.RACING -> for (i in intArrayOf(-2,1)) extra.box(15,i,-7,-3,1,1,4)
					DroneKind.FPV -> extra.box(11,-2,-6.5,-1,4,0.2,2)
					else -> extra.box(1,-1,-6.5,-1,2,0.2,2)
				}
			}
			for ((name, part) in parts) mesh.root.addOrReplaceChild(name, part.first, part.second)
			return LayerDefinition.create(mesh, 64, 64)
		}
	}
}
