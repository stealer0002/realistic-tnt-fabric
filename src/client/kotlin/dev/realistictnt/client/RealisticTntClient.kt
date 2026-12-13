package dev.realistictnt.client

import com.mojang.blaze3d.platform.InputConstants
import dev.realistictnt.BlastPuffPayload
import dev.realistictnt.CargoPlaneEntity
import dev.realistictnt.CinematicStartPayload
import dev.realistictnt.CinematicStopPayload
import dev.realistictnt.CinematicSyncPayload
import dev.realistictnt.FalloutMapPayload
import dev.realistictnt.FalloutStatusPayload
import dev.realistictnt.BlastSpawnPayload
import dev.realistictnt.BlastSyncPayload
import dev.realistictnt.BlastTrailsPayload
import dev.realistictnt.ModContent
import dev.realistictnt.NuclearWinterPayload
import dev.realistictnt.OpenAssemblyScreenPayload
import dev.realistictnt.OpenTacticalRemotePayload
import dev.realistictnt.RealisticTnt
import dev.realistictnt.ShockImpactPayload
import dev.realistictnt.TsunamiSpawnPayload
import dev.realistictnt.TsunamiSyncPayload
import dev.realistictnt.client.holo.HoloPanelController
import dev.realistictnt.client.holo.HoloPanelRenderer
import net.fabricmc.api.ClientModInitializer
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLevelEvents
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientChunkEvents
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents
import dev.realistictnt.client.holo.ExploredMap
import dev.realistictnt.client.holo.TacticalRemotePanel
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking
import net.fabricmc.fabric.api.client.particle.v1.ParticleProviderRegistry
import net.fabricmc.fabric.api.client.rendering.v1.ModelLayerRegistry
import net.minecraft.client.renderer.entity.EntityRenderers
import net.minecraft.client.core.registries.BuiltInClientRegistries
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements
import net.minecraft.client.KeyMapping
import net.minecraft.client.renderer.item.properties.numeric.RangeSelectItemModelProperties
import net.minecraft.resources.Identifier

object RealisticTntClient : ClientModInitializer {
	private val TACTICAL_CATEGORY: KeyMapping.Category = KeyMapping.Category.register(
		Identifier.fromNamespaceAndPath(RealisticTnt.MOD_ID, "tactical")
	)

	lateinit var tacticalMenuKey: KeyMapping
		private set

	/** Leaves the cinematic camera. Backspace: free in vanilla, so no red conflict in the controls screen. */
	lateinit var skipCinematicKey: KeyMapping
		private set

	override fun onInitializeClient() {
		net.minecraft.core.Registry.register(BuiltInClientRegistries.RANGE_SELECT_ITEM_MODEL_PROPERTY_TYPE, DetonatorGpsProperty.ID, DetonatorGpsProperty.MAP_CODEC)
		net.minecraft.core.Registry.register(BuiltInClientRegistries.RANGE_SELECT_ITEM_MODEL_PROPERTY_TYPE, DetonatorDangerProperty.ID, DetonatorDangerProperty.MAP_CODEC)
		HudElementRegistry.attachElementAfter(VanillaHudElements.HOTBAR, DetonatorHud.ID, DetonatorHud)
		HudElementRegistry.attachElementAfter(VanillaHudElements.HOTBAR, GeigerHud.ID, GeigerHud)
		HudElementRegistry.attachElementBefore(VanillaHudElements.HOTBAR, RadiationOverlay.ID, RadiationOverlay)
		EntityRenderers.register(BuiltInClientRegistries.ENTITY_RENDERER, ModContent.MOAB_ENTITY, ::MoabRenderer)
		EntityRenderers.register(BuiltInClientRegistries.ENTITY_RENDERER, ModContent.MOAB_CRADLE_ENTITY, ::MoabCradleRenderer)
		EntityRenderers.register(BuiltInClientRegistries.ENTITY_RENDERER, ModContent.CARGO_PLANE_ENTITY, ::CargoPlaneRenderer)
		EntityRenderers.register(BuiltInClientRegistries.ENTITY_RENDERER, ModContent.RDS37_ENTITY, ::Rds37Renderer)
		EntityRenderers.register(BuiltInClientRegistries.ENTITY_RENDERER, ModContent.SC500_ENTITY, ::Sc500Renderer)
		EntityRenderers.register(BuiltInClientRegistries.ENTITY_RENDERER, ModContent.TROCANO_ENTITY, ::TrocanoRenderer)
		EntityRenderers.register(BuiltInClientRegistries.ENTITY_RENDERER, ModContent.CASTLE_BRAVO_ENTITY) { TrocanoRenderer(it, ModContent.CASTLE_BRAVO) }
		EntityRenderers.register(BuiltInClientRegistries.ENTITY_RENDERER, ModContent.GBU43_ENTITY) { TrocanoRenderer(it, ModContent.GBU43) }
		EntityRenderers.register(BuiltInClientRegistries.ENTITY_RENDERER, ModContent.TU16_ENTITY, ::Tu16Renderer)
		EntityRenderers.register(BuiltInClientRegistries.ENTITY_RENDERER, ModContent.B36_ENTITY, ::B36Renderer)
		EntityRenderers.register(BuiltInClientRegistries.ENTITY_RENDERER, ModContent.MK16_ENTITY) { Rds37Renderer(it, ModContent.MK16) }
		EntityRenderers.register(BuiltInClientRegistries.ENTITY_RENDERER, ModContent.JU87_ENTITY, ::StukaRenderer)
		ModelLayerRegistry.registerModelLayer(CargoPlaneModel.LAYER) { CargoPlaneModel.createLayerDefinition() }
		ModelLayerRegistry.registerModelLayer(Tu16Model.LAYER) { Tu16Model.createLayerDefinition() }
		ModelLayerRegistry.registerModelLayer(B36Model.LAYER) { B36Model.createLayerDefinition() }
		ModelLayerRegistry.registerModelLayer(StukaModel.LAYER) { StukaModel.createLayerDefinition() }
		ParticleProviderRegistry.getInstance().register(ModContent.CONTRAIL_PARTICLE) { sprites ->
			ContrailParticle.Provider(sprites)
		}
		ParticleProviderRegistry.getInstance().register(ModContent.BLACK_RAIN_PARTICLE) { sprites ->
			BlackRainParticle.Provider(sprites)
		}
		ParticleProviderRegistry.getInstance().register(ModContent.FALLOUT_ASH_PARTICLE) { sprites ->
			FalloutAshParticle.Provider(sprites)
		}
		// Sooty snow drifts and tumbles exactly like fallout ash, only its sprites differ.
		ParticleProviderRegistry.getInstance().register(ModContent.SOOTY_SNOW_PARTICLE) { sprites ->
			FalloutAshParticle.Provider(sprites)
		}

		tacticalMenuKey = KeyMappingHelper.registerKeyMapping(
			KeyMapping(
				"key.realistic_tnt.tactical_menu",
				InputConstants.Type.KEYBOARD,
				InputConstants.KEY_K,
				TACTICAL_CATEGORY,
			)
		)
		skipCinematicKey = KeyMappingHelper.registerKeyMapping(
			KeyMapping(
				"key.realistic_tnt.skip_cinematic",
				InputConstants.Type.KEYBOARD,
				InputConstants.KEY_BACKSPACE,
				TACTICAL_CATEGORY,
			)
		)

		ClientPlayNetworking.registerGlobalReceiver(ShockImpactPayload.TYPE) { payload, context ->
			context.client().execute { ClientBlastManager.onShockImpact(payload.strength) }
		}
		ClientPlayNetworking.registerGlobalReceiver(dev.realistictnt.StrikeLaunchedPayload.TYPE) { payload, context ->
			context.client().execute { dev.realistictnt.client.holo.StrikeLog.onLaunched(payload.x, payload.z) }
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
		ClientPlayNetworking.registerGlobalReceiver(dev.realistictnt.LodTilePayload.TYPE) { payload, context ->
			context.client().execute { dev.realistictnt.client.holo.LodMapClient.onPayload(payload) }
		}
		LevelRenderEvents.COLLECT_SUBMITS.register { ctx ->
			HoloPanelRenderer.onCollectSubmits(ctx)
		}
		ClientTickEvents.START_CLIENT_TICK.register { client ->
			HoloPanelController.onStartTick(client)
			// While the cinematic camera runs, K (like sneak or a screen) leaves it instead of opening the notebook.
			val keyLeftCinematic = CinematicClient.onStartTick(client) {
				var clicked = false
				while (tacticalMenuKey.consumeClick()) clicked = true
				clicked
			}
			while (!keyLeftCinematic && tacticalMenuKey.consumeClick()) {
				if (client.gui.screen() == null) {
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
		ClientLifecycleEvents.CLIENT_STOPPING.register { _ -> ExploredMap.save() }
		ClientPlayConnectionEvents.DISCONNECT.register { _, _ ->
			ExploredMap.disconnect()
			TacticalRemotePanel.clearTargets()
			dev.realistictnt.client.holo.StrikeLog.clear()
			dev.realistictnt.client.holo.LodMapClient.clear()
			HoloPanelController.close()
			ClientBlastManager.clear()
			NuclearWinterClient.clear()
			CinematicClient.end(false)
			FalloutClient.clear()
		}
		ClientLevelEvents.AFTER_CLIENT_LEVEL_CHANGE.register { _, _ ->
			CinematicClient.end(false)
			HoloPanelController.close()
			ClientBlastManager.clear()
			ExploredMap.onLevelChange()
			FalloutClient.clear()
		}
	}
}
