package dev.realistictnt.port

import com.mojang.blaze3d.platform.InputConstants
import dev.realistictnt.DetonatorItem
import dev.realistictnt.core.DetonatorGpsMath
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
import dev.realistictnt.port.client.NuclearWinterClient
import dev.realistictnt.port.client.RadiationOverlay
import dev.realistictnt.port.client.WorldEffects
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
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents
import net.minecraft.client.KeyMapping
import net.minecraft.client.Minecraft
import net.minecraft.client.renderer.item.ItemProperties
import net.minecraft.resources.ResourceLocation
import org.lwjgl.glfw.GLFW

class WaveClient : ClientModInitializer {
	private val panelEnabled = !java.lang.Boolean.getBoolean("realistic_tnt.noPanel")

	override fun onInitializeClient() {
		WorldEffects.register()
		// ClampedItemPropertyFunction maps all 19 model states into [0, 1].
		ItemProperties.register(ModContent.DETONATOR, ResourceLocation.fromNamespaceAndPath("realistic_tnt", "detonator_gps")) { stack, world, owner, _ ->
			val links = DetonatorItem.readLinks(stack)
			if (links.isEmpty()) return@register 0f
			val viewer = owner ?: Minecraft.getInstance().player ?: return@register 0f
			val dimension = (world ?: viewer.level()).dimension().location().toString()
			DetonatorGpsMath.gpsStateValue(links, dimension, viewer.x, viewer.z, viewer.yRot) / 18f
		}
		val notebookKey = KeyBindingHelper.registerKeyBinding(
			KeyMapping(
				"key.realistic_tnt.tactical_menu",
				InputConstants.Type.KEYSYM,
				GLFW.GLFW_KEY_K,
				"key.category.realistic_tnt.tactical",
			)
		)

		ClientPlayNetworking.registerGlobalReceiver(Wave.TYPE) { wave, context ->
			context.client().execute {
				if (context.client().level == null) return@execute
				if (!wave.power.isFinite() || wave.power <= 0f) return@execute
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
			if (panelEnabled) context.client().execute { HoloPanelController.openTacticalRemote(context.client(), payload.offHand) }
		}
		ClientPlayNetworking.registerGlobalReceiver(OpenAssemblyScreenPayload.TYPE) { payload, context ->
			if (panelEnabled) context.client().execute { HoloPanelController.openAssembly(context.client(), payload.pos) }
		}
		ClientPlayNetworking.registerGlobalReceiver(LodTilePayload.TYPE) { payload, context ->
			context.client().execute { LodMapClient.onPayload(payload) }
		}

		ClientTickEvents.START_CLIENT_TICK.register { client ->
			while (notebookKey.consumeClick()) {
				if (panelEnabled) HoloPanelController.toggleFromKey(client)
			}
			if (panelEnabled && !client.isPaused) HoloPanelController.onStartTick(client)
		}
		ClientTickEvents.END_CLIENT_TICK.register { client ->
			ClientBlastManager.onClientTick(client)
			NuclearWinterClient.onClientTick(client)
			FalloutClient.onClientTick(client)
			if (panelEnabled && !client.isPaused) {
				ExploredMap.onClientTick(client)
				if (client.screen == null) HoloPanelController.current?.prepareRender()
			}
		}

		if (panelEnabled) ClientChunkEvents.CHUNK_LOAD.register { level, chunk -> ExploredMap.onChunkLoad(level, chunk) }
		if (panelEnabled) ClientChunkEvents.CHUNK_UNLOAD.register { level, chunk -> ExploredMap.onChunkUnload(level, chunk) }

		ClientPlayConnectionEvents.DISCONNECT.register { _, _ ->
			ClientBlastManager.clear()
			NuclearWinterClient.clear()
			FalloutClient.clear()
			HoloPanelController.close()
			StrikeMapView.close()
			ExploredMap.disconnect()
			LodMapClient.clear()
			StrikeLog.clear()
			TacticalRemotePanel.clearTargets()
		}
		ClientWorldEvents.AFTER_CLIENT_WORLD_CHANGE.register { _, _ ->
			ClientBlastManager.clear()
			NuclearWinterClient.clear()
			FalloutClient.clear()
			HoloPanelController.close()
			StrikeMapView.close()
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

		if (java.lang.Boolean.getBoolean("realistic_tnt.hud")) HudRenderCallback.EVENT.register { gui, deltaTracker ->
			RadiationOverlay.render(gui, deltaTracker)
			GeigerHud.render(gui, deltaTracker)
			DetonatorHud.render(gui, deltaTracker)
		}

		if (panelEnabled) WorldRenderEvents.AFTER_TRANSLUCENT.register(HoloPanelRenderer::onAfterTranslucent)
	}
}
