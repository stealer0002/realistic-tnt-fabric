package dev.realistictnt.client

import com.mojang.blaze3d.platform.InputConstants
import dev.realistictnt.BlastPuffPayload
import dev.realistictnt.BlastSpawnPayload
import dev.realistictnt.BlastSyncPayload
import dev.realistictnt.BlastTrailsPayload
import dev.realistictnt.CinematicStartPayload
import dev.realistictnt.CinematicStopPayload
import dev.realistictnt.CinematicSyncPayload
import dev.realistictnt.FalloutMapPayload
import dev.realistictnt.FalloutStatusPayload
import dev.realistictnt.LodTilePayload
import dev.realistictnt.ModContent
import dev.realistictnt.NuclearWinterPayload
import dev.realistictnt.OpenAssemblyScreenPayload
import dev.realistictnt.OpenTacticalRemotePayload
import dev.realistictnt.ShockImpactPayload
import dev.realistictnt.StrikeLaunchedPayload
import dev.realistictnt.TsunamiSpawnPayload
import dev.realistictnt.TsunamiSyncPayload
import dev.realistictnt.client.holo.ExploredMap
import dev.realistictnt.client.holo.HoloPanelController
import dev.realistictnt.client.holo.HoloPanelRenderer
import dev.realistictnt.client.holo.LodMapClient
import dev.realistictnt.client.holo.StrikeLog
import dev.realistictnt.client.holo.StrikeMapView
import dev.realistictnt.client.holo.TacticalRemotePanel
import net.fabricmc.api.ClientModInitializer
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientChunkEvents
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientWorldEvents
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking
import net.fabricmc.fabric.api.client.particle.v1.ParticleFactoryRegistry
import net.fabricmc.fabric.api.client.rendering.v1.EntityModelLayerRegistry
import net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents
import net.minecraft.client.KeyMapping

object RealisticTntClient : ClientModInitializer {
	private const val TACTICAL_CATEGORY: String = "key.category.realistic_tnt.tactical"

	lateinit var tacticalMenuKey: KeyMapping
		private set

	/** Leaves the cinematic camera. Backspace: free in vanilla, so no red conflict in the controls screen. */
	lateinit var skipCinematicKey: KeyMapping
		private set

	override fun onInitializeClient() {
		DetonatorGpsProperty.register()
		DetonatorDangerProperty.register()
		HudRenderCallback.EVENT.register { gui, deltaTracker ->
			RadiationOverlay.render(gui, deltaTracker)
			GeigerHud.render(gui, deltaTracker)
			DetonatorHud.render(gui, deltaTracker)
			CinematicOverlayHud.onHudRender(gui, deltaTracker)
			HoloPanelRenderer.onHud(gui)
		}
		EntityRendererRegistry.register(ModContent.MOAB_ENTITY, ::MoabRenderer)
		EntityRendererRegistry.register(ModContent.MOAB_CRADLE_ENTITY, ::MoabCradleRenderer)
		EntityRendererRegistry.register(ModContent.CARGO_PLANE_ENTITY, ::CargoPlaneRenderer)
		EntityRendererRegistry.register(ModContent.RDS37_ENTITY, ::Rds37Renderer)
		EntityRendererRegistry.register(ModContent.SC500_ENTITY, ::Sc500Renderer)
		EntityRendererRegistry.register(ModContent.TROCANO_ENTITY, ::TrocanoRenderer)
		EntityRendererRegistry.register(ModContent.CASTLE_BRAVO_ENTITY) { TrocanoRenderer(it, ModContent.CASTLE_BRAVO) }
		EntityRendererRegistry.register(ModContent.GBU43_ENTITY) { TrocanoRenderer(it, ModContent.GBU43) }
		EntityRendererRegistry.register(ModContent.TU16_ENTITY, ::Tu16Renderer)
		EntityRendererRegistry.register(ModContent.B36_ENTITY, ::B36Renderer)
		EntityRendererRegistry.register(ModContent.MK16_ENTITY) { Rds37Renderer(it, ModContent.MK16) }
		EntityRendererRegistry.register(ModContent.JU87_ENTITY, ::StukaRenderer)
		EntityModelLayerRegistry.registerModelLayer(CargoPlaneModel.LAYER) { CargoPlaneModel.createLayerDefinition() }
		EntityModelLayerRegistry.registerModelLayer(Tu16Model.LAYER) { Tu16Model.createLayerDefinition() }
		EntityModelLayerRegistry.registerModelLayer(B36Model.LAYER) { B36Model.createLayerDefinition() }
		EntityModelLayerRegistry.registerModelLayer(StukaModel.LAYER) { StukaModel.createLayerDefinition() }
		ParticleFactoryRegistry.getInstance().register(ModContent.CONTRAIL_PARTICLE, ContrailParticle::Provider)
		ParticleFactoryRegistry.getInstance().register(ModContent.BLACK_RAIN_PARTICLE, BlackRainParticle::Provider)
		ParticleFactoryRegistry.getInstance().register(ModContent.FALLOUT_ASH_PARTICLE, FalloutAshParticle::Provider)
		// Sooty snow drifts and tumbles exactly like fallout ash, only its sprites differ.
		ParticleFactoryRegistry.getInstance().register(ModContent.SOOTY_SNOW_PARTICLE, FalloutAshParticle::Provider)

		tacticalMenuKey = KeyBindingHelper.registerKeyBinding(
			KeyMapping(
				"key.realistic_tnt.tactical_menu",
				InputConstants.Type.KEYSYM,
				InputConstants.KEY_K,
				TACTICAL_CATEGORY,
			)
		)
		skipCinematicKey = KeyBindingHelper.registerKeyBinding(
			KeyMapping(
				"key.realistic_tnt.skip_cinematic",
				InputConstants.Type.KEYSYM,
				InputConstants.KEY_BACKSPACE,
				TACTICAL_CATEGORY,
			)
		)

		ClientPlayNetworking.registerGlobalReceiver(ShockImpactPayload.TYPE) { payload, context ->
			context.client().execute { ClientBlastManager.onShockImpact(payload.strength) }
		}
		ClientPlayNetworking.registerGlobalReceiver(StrikeLaunchedPayload.TYPE) { payload, context ->
			context.client().execute { StrikeLog.onLaunched(payload.x, payload.z) }
		}
		ClientPlayNetworking.registerGlobalReceiver(BlastSpawnPayload.TYPE) { payload, context ->
			context.client().execute {
				ClientBlastManager.onBlastSpawn(context.client(), payload)
			}
		}
		ClientPlayNetworking.registerGlobalReceiver(BlastTrailsPayload.TYPE) { payload, context ->
			context.client().execute {
				ClientBlastManager.onBlastTrails(payload)
			}
		}
		ClientPlayNetworking.registerGlobalReceiver(BlastPuffPayload.TYPE) { payload, context ->
			context.client().execute {
				ClientBlastManager.onBlastPuff(context.client(), payload)
			}
		}
		ClientPlayNetworking.registerGlobalReceiver(TsunamiSpawnPayload.TYPE) { payload, context ->
			context.client().execute {
				ClientBlastManager.onTsunamiSpawn(context.client(), payload)
			}
		}
		ClientPlayNetworking.registerGlobalReceiver(BlastSyncPayload.TYPE) { payload, context ->
			context.client().execute {
				ClientBlastManager.onBlastSync(context.client(), payload)
			}
		}
		ClientPlayNetworking.registerGlobalReceiver(TsunamiSyncPayload.TYPE) { payload, context ->
			context.client().execute {
				ClientBlastManager.onTsunamiSync(context.client(), payload)
			}
		}
		ClientPlayNetworking.registerGlobalReceiver(OpenAssemblyScreenPayload.TYPE) { payload, context ->
			context.client().execute {
				HoloPanelController.openAssembly(context.client(), payload.pos)
			}
		}
		ClientPlayNetworking.registerGlobalReceiver(OpenTacticalRemotePayload.TYPE) { payload, context ->
			context.client().execute {
				HoloPanelController.openTacticalRemote(context.client(), payload.offHand)
			}
		}
		ClientPlayNetworking.registerGlobalReceiver(NuclearWinterPayload.TYPE) { payload, context ->
			context.client().execute { NuclearWinterClient.onSync(payload) }
		}
		ClientPlayNetworking.registerGlobalReceiver(CinematicStartPayload.TYPE) { payload, context ->
			context.client().execute { CinematicClient.start(payload.plan) }
		}
		ClientPlayNetworking.registerGlobalReceiver(CinematicSyncPayload.TYPE) { payload, context ->
			context.client().execute { CinematicClient.onSync(payload.sample) }
		}
		ClientPlayNetworking.registerGlobalReceiver(CinematicStopPayload.TYPE) { _, context ->
			context.client().execute { CinematicClient.onServerStop() }
		}
		ClientPlayNetworking.registerGlobalReceiver(FalloutStatusPayload.TYPE) { payload, context ->
			context.client().execute { FalloutClient.onStatus(payload) }
		}
		ClientPlayNetworking.registerGlobalReceiver(FalloutMapPayload.TYPE) { payload, context ->
			context.client().execute { FalloutMapClient.onPayload(payload) }
		}
		ClientPlayNetworking.registerGlobalReceiver(LodTilePayload.TYPE) { payload, context ->
			context.client().execute { LodMapClient.onPayload(payload) }
		}
		WorldRenderEvents.AFTER_TRANSLUCENT.register { ctx ->
			HoloPanelRenderer.onAfterTranslucent(ctx)
		}
		// Ensure CargoPlaneEffects initializes early so its AFTER_TRANSLUCENT contrail listener is registered at startup.
		CargoPlaneEffects
		ClientTickEvents.START_CLIENT_TICK.register { client ->
			HoloPanelController.onStartTick(client)
			// While the cinematic camera runs, K (like sneak or a screen) leaves it instead of opening the notebook.
			val keyLeftCinematic = CinematicClient.onStartTick(client) {
				var clicked = false
				while (tacticalMenuKey.consumeClick()) clicked = true
				clicked
			}
			while (!keyLeftCinematic && tacticalMenuKey.consumeClick()) {
				if (client.screen == null) {
					HoloPanelController.toggleFromKey(client)
				}
			}
		}
		ClientTickEvents.END_CLIENT_TICK.register { client ->
			ClientBlastManager.onClientTick(client)
			NuclearWinterClient.onClientTick(client)
			CargoPlaneEffects.onClientTick(client)
			ExploredMap.onClientTick(client)
			FalloutClient.onClientTick(client)
		}
		ClientChunkEvents.CHUNK_LOAD.register { level, chunk -> ExploredMap.onChunkLoad(level, chunk) }
		ClientChunkEvents.CHUNK_UNLOAD.register { level, chunk -> ExploredMap.onChunkUnload(level, chunk) }
		ClientLifecycleEvents.CLIENT_STOPPING.register { _ ->
			HoloPanelController.close()
			HoloPanelRenderer.close()
			StrikeMapView.close()
			ExploredMap.save()
		}
		ClientPlayConnectionEvents.DISCONNECT.register { _, _ ->
			ExploredMap.disconnect()
			TacticalRemotePanel.clearTargets()
			StrikeLog.clear()
			LodMapClient.clear()
			HoloPanelController.close()
			StrikeMapView.close()
			ClientBlastManager.clear()
			NuclearWinterClient.clear()
			CinematicClient.end(false)
			FalloutClient.clear()
		}
		ClientWorldEvents.AFTER_CLIENT_WORLD_CHANGE.register { _, _ ->
			CinematicClient.end(false)
			HoloPanelController.close()
			StrikeMapView.close()
			ClientBlastManager.clear()
			NuclearWinterClient.clear()
			ExploredMap.onLevelChange()
			LodMapClient.clear()
			FalloutClient.clear()
		}
	}
}
