package dev.realistictnt.port

import com.mojang.blaze3d.platform.InputConstants
import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.blaze3d.vertex.BufferUploader
import com.mojang.blaze3d.vertex.DefaultVertexFormat
import com.mojang.blaze3d.vertex.Tesselator
import com.mojang.blaze3d.vertex.VertexFormat
import dev.realistictnt.FalloutMapPayload
import dev.realistictnt.FalloutStatusPayload
import dev.realistictnt.LodTilePayload
import dev.realistictnt.ModContent
import dev.realistictnt.NuclearWinterPayload
import dev.realistictnt.OpenAssemblyScreenPayload
import dev.realistictnt.OpenTacticalRemotePayload
import dev.realistictnt.TsunamiSpawnPayload
import dev.realistictnt.TsunamiSyncPayload
import dev.realistictnt.port.client.BlackRainParticle
import dev.realistictnt.port.client.ClientBlastManager
import dev.realistictnt.port.client.ContrailParticle
import dev.realistictnt.port.client.DetonatorHud
import dev.realistictnt.port.client.FalloutAshParticle
import dev.realistictnt.port.client.FalloutClient
import dev.realistictnt.port.client.FalloutMapClient
import dev.realistictnt.port.client.GeigerHud
import dev.realistictnt.port.client.IrisCloudCompat
import dev.realistictnt.port.client.NuclearWinterClient
import dev.realistictnt.port.client.RadiationOverlay
import dev.realistictnt.port.client.ShockwaveRenderer
import dev.realistictnt.port.client.holo.ExploredMap
import dev.realistictnt.port.client.holo.HoloPanelController
import dev.realistictnt.port.client.holo.HoloPanelRenderer
import dev.realistictnt.port.client.holo.LodMapClient
import dev.realistictnt.port.client.holo.StrikeLog
import dev.realistictnt.port.client.holo.StrikeMapView
import dev.realistictnt.port.client.holo.TacticalRemotePanel
import net.fabricmc.api.ClientModInitializer
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientChunkEvents
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientWorldEvents
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking
import net.fabricmc.fabric.api.client.particle.v1.ParticleFactoryRegistry
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents
import net.minecraft.client.KeyMapping
import net.minecraft.client.renderer.GameRenderer
import org.lwjgl.glfw.GLFW
import org.lwjgl.opengl.GL11
import org.lwjgl.opengl.GL14
import java.util.UUID
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

class WaveClient : ClientModInitializer {
	private data class Active(val wave: Wave, val tick: Long)
	private val active = linkedMapOf<UUID, Active>()

	override fun onInitializeClient() {
		ClientBlastManager.shaderActiveProvider = ShockwaveRenderer::isShaderActive
		ClientBlastManager.irisActiveProvider = IrisCloudCompat::active
		ShockwaveRenderer.irisActiveProvider = IrisCloudCompat::active
		ShockwaveRenderer.irisSunPathRotationProvider = IrisCloudCompat::sunPathRotation
		ShockwaveRenderer.irisOpaqueDepthTexIdProvider = IrisCloudCompat::opaqueDepthTextureId
		ShockwaveRenderer.irisCloudLayerProvider = { height, overworld ->
			val snap = IrisCloudCompat.snapshot(height, overworld)
			snap.layer to snap.nativePatched
		}

		val notebookKey = KeyBindingHelper.registerKeyBinding(
			KeyMapping(
				"key.realistic_tnt.tactical_notebook",
				InputConstants.Type.KEYSYM,
				GLFW.GLFW_KEY_K,
				"category.realistic_tnt",
			)
		)

		ClientPlayNetworking.registerGlobalReceiver(Wave.TYPE) { wave, context ->
			context.client().execute {
				val world = context.client().level ?: return@execute
				if (!wave.power.isFinite() || wave.power <= 0f) return@execute
				active.putIfAbsent(wave.id, Active(wave, world.gameTime))
				if (active.size > 64) active.remove(active.keys.first())
				ClientBlastManager.onWave(context.client(), wave)
				if (ClientPlayNetworking.canSend(Receipt.TYPE)) ClientPlayNetworking.send(Receipt(wave.id))
			}
		}
		ClientPlayNetworking.registerGlobalReceiver(NuclearWinterPayload.TYPE) { payload, context ->
			context.client().execute { NuclearWinterClient.onSync(payload) }
		}
		ClientPlayNetworking.registerGlobalReceiver(FalloutStatusPayload.TYPE) { payload, context ->
			context.client().execute { FalloutClient.onStatus(payload) }
		}
		ClientPlayNetworking.registerGlobalReceiver(FalloutMapPayload.TYPE) { payload, context ->
			context.client().execute { FalloutMapClient.onPayload(payload) }
		}
		ClientPlayNetworking.registerGlobalReceiver(TsunamiSpawnPayload.TYPE) { payload, context ->
			context.client().execute { ClientBlastManager.onTsunamiSpawn(context.client(), payload) }
		}
		ClientPlayNetworking.registerGlobalReceiver(TsunamiSyncPayload.TYPE) { payload, context ->
			context.client().execute { ClientBlastManager.onTsunamiSync(context.client(), payload) }
		}
		ClientPlayNetworking.registerGlobalReceiver(OpenTacticalRemotePayload.TYPE) { payload, context ->
			context.client().execute { HoloPanelController.openTacticalRemote(context.client(), payload.offHand) }
		}
		ClientPlayNetworking.registerGlobalReceiver(OpenAssemblyScreenPayload.TYPE) { payload, context ->
			context.client().execute { HoloPanelController.openAssembly(context.client(), payload.pos) }
		}
		ClientPlayNetworking.registerGlobalReceiver(LodTilePayload.TYPE) { payload, context ->
			context.client().execute { LodMapClient.onPayload(payload) }
		}

		ClientTickEvents.START_CLIENT_TICK.register { client ->
			while (notebookKey.consumeClick()) {
				HoloPanelController.toggleFromKey(client)
			}
			HoloPanelController.onStartTick(client)
		}
		ClientTickEvents.END_CLIENT_TICK.register { client ->
			ClientBlastManager.onClientTick(client)
			NuclearWinterClient.onClientTick(client)
			FalloutClient.onClientTick(client)
			ExploredMap.onClientTick(client)
		}

		ClientChunkEvents.CHUNK_LOAD.register { level, chunk -> ExploredMap.onChunkLoad(level, chunk) }
		ClientChunkEvents.CHUNK_UNLOAD.register { level, chunk -> ExploredMap.onChunkUnload(level, chunk) }

		ClientPlayConnectionEvents.DISCONNECT.register { _, _ ->
			active.clear()
			ClientBlastManager.clear()
			NuclearWinterClient.clear()
			FalloutClient.clear()
			HoloPanelController.close()
			ExploredMap.disconnect()
			LodMapClient.clear()
			StrikeLog.clear()
			TacticalRemotePanel.clearTargets()
		}
		ClientWorldEvents.AFTER_CLIENT_WORLD_CHANGE.register { _, _ ->
			active.clear()
			ClientBlastManager.clear()
			NuclearWinterClient.clear()
			FalloutClient.clear()
			HoloPanelController.close()
			ExploredMap.onLevelChange()
			LodMapClient.clear()
		}
		ClientLifecycleEvents.CLIENT_STOPPING.register {
			HoloPanelController.close()
			HoloPanelRenderer.close()
			StrikeMapView.close()
			ExploredMap.save()
		}

		ParticleFactoryRegistry.getInstance().register(ModContent.BLACK_RAIN_PARTICLE, BlackRainParticle::Provider)
		ParticleFactoryRegistry.getInstance().register(ModContent.FALLOUT_ASH_PARTICLE, FalloutAshParticle::Provider)
		ParticleFactoryRegistry.getInstance().register(ModContent.SOOTY_SNOW_PARTICLE, FalloutAshParticle::Provider)
		ParticleFactoryRegistry.getInstance().register(ModContent.CONTRAIL_PARTICLE, ContrailParticle::Provider)

		HudRenderCallback.EVENT.register { gui, deltaTracker ->
			RadiationOverlay.render(gui, deltaTracker)
			GeigerHud.render(gui, deltaTracker)
			DetonatorHud.render(gui, deltaTracker)
		}

		WorldRenderEvents.AFTER_TRANSLUCENT.register(HoloPanelRenderer::onAfterTranslucent)
		WorldRenderEvents.LAST.register(::renderFallbackRing)
	}

	// Fallback translucent shock ring used only when the post-process shader is inactive.
	private fun renderFallbackRing(ctx: WorldRenderContext) {
		if (active.isEmpty() || ClientBlastManager.isShaderActive()) return
		val tick = ctx.world().gameTime
		active.values.removeIf { tick - it.tick !in 0L..40L }
		if (active.isEmpty()) return
		val partial = ctx.tickCounter().getGameTimeDeltaPartialTick(false)
		val camera = ctx.camera().position
		val buffer = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR)
		for ((wave, start) in active.values) {
			val age = (tick - start + partial) / 20f
			val radius = age * 42f
			val limit = (wave.power * 8f).coerceIn(12f, 84f)
			if (radius >= limit) continue
			val center = wave.center.subtract(camera)
			val opacity = (190 * (1f - radius / limit)).toInt()
			val width = min(radius, 0.35f + radius * 0.045f)
			fun vertex(i: Int, r: Float, height: Float, alpha: Int) {
				buffer.addVertex(
					center.x.toFloat() + r * cosines[i],
					center.y.toFloat() + height,
					center.z.toFloat() + r * sines[i],
				).setColor(211, 237, 255, alpha)
			}
			for (i in 0 until SEGMENTS) {
				for (side in 0..1) {
					val edge = radius + width * (if (side == 0) -1f else 0.25f)
					vertex(i, edge, 0f, 0)
					vertex(i + 1, edge, 0f, 0)
					vertex(i + 1, radius, width, opacity)
					vertex(i, radius, width, opacity)
				}
			}
		}
		val mesh = buffer.build() ?: return
		val depth = GL11.glIsEnabled(GL11.GL_DEPTH_TEST)
		val mask = GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK)
		val cull = GL11.glIsEnabled(GL11.GL_CULL_FACE)
		val blend = GL11.glIsEnabled(GL11.GL_BLEND)
		val srcRGB = GL11.glGetInteger(GL14.GL_BLEND_SRC_RGB)
		val dstRGB = GL11.glGetInteger(GL14.GL_BLEND_DST_RGB)
		val srcAlpha = GL11.glGetInteger(GL14.GL_BLEND_SRC_ALPHA)
		val dstAlpha = GL11.glGetInteger(GL14.GL_BLEND_DST_ALPHA)
		val previous = RenderSystem.getShader()
		try {
			RenderSystem.enableDepthTest()
			RenderSystem.depthMask(false)
			RenderSystem.disableCull()
			RenderSystem.enableBlend()
			RenderSystem.defaultBlendFunc()
			RenderSystem.setShader(GameRenderer::getPositionColorShader)
			BufferUploader.drawWithShader(mesh)
		} finally {
			RenderSystem.setShader { previous }
			RenderSystem.depthMask(mask)
			if (!depth) RenderSystem.disableDepthTest()
			if (cull) RenderSystem.enableCull()
			RenderSystem.blendFuncSeparate(srcRGB, dstRGB, srcAlpha, dstAlpha)
			if (!blend) RenderSystem.disableBlend()
		}
	}

	companion object {
		private const val SEGMENTS = 96
		private val cosines = FloatArray(SEGMENTS + 1) { cos(it * 2 * PI / SEGMENTS).toFloat() }
		private val sines = FloatArray(SEGMENTS + 1) { sin(it * 2 * PI / SEGMENTS).toFloat() }
	}
}
