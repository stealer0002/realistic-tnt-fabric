package dev.realistictnt.client

import com.mojang.blaze3d.platform.InputConstants
import dev.realistictnt.BlastPuffPayload
import dev.realistictnt.CargoPlaneEntity
import dev.realistictnt.BlastSpawnPayload
import dev.realistictnt.BlastSyncPayload
import dev.realistictnt.BlastTrailsPayload
import dev.realistictnt.ModContent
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
import net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry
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

	override fun onInitializeClient() {
		RangeSelectItemModelProperties.ID_MAPPER.put(DetonatorGpsProperty.ID, DetonatorGpsProperty.MAP_CODEC)
		RangeSelectItemModelProperties.ID_MAPPER.put(DetonatorDangerProperty.ID, DetonatorDangerProperty.MAP_CODEC)
		HudElementRegistry.attachElementAfter(VanillaHudElements.HOTBAR, DetonatorHud.ID, DetonatorHud)
		EntityRendererRegistry.register(ModContent.MOAB_ENTITY, ::MoabRenderer)
		EntityRendererRegistry.register(ModContent.MOAB_CRADLE_ENTITY, ::MoabCradleRenderer)
		EntityRendererRegistry.register(ModContent.CARGO_PLANE_ENTITY, ::CargoPlaneRenderer)
		EntityRendererRegistry.register(ModContent.RDS37_ENTITY, ::Rds37Renderer)
		EntityRendererRegistry.register(ModContent.SC500_ENTITY, ::Sc500Renderer)
		EntityRendererRegistry.register(ModContent.TROCANO_ENTITY, ::TrocanoRenderer)
		EntityRendererRegistry.register(ModContent.TU16_ENTITY, ::Tu16Renderer)
		EntityRendererRegistry.register(ModContent.JU87_ENTITY, ::StukaRenderer)
		ModelLayerRegistry.registerModelLayer(CargoPlaneModel.LAYER) { CargoPlaneModel.createLayerDefinition() }
		ModelLayerRegistry.registerModelLayer(Tu16Model.LAYER) { Tu16Model.createLayerDefinition() }
		ModelLayerRegistry.registerModelLayer(StukaModel.LAYER) { StukaModel.createLayerDefinition() }
		ParticleProviderRegistry.getInstance().register(ModContent.CONTRAIL_PARTICLE) { sprites ->
			ContrailParticle.Provider(sprites)
		}

		tacticalMenuKey = KeyMappingHelper.registerKeyMapping(
			KeyMapping(
				"key.realistic_tnt.tactical_menu",
				InputConstants.Type.KEYBOARD,
				InputConstants.KEY_K,
				TACTICAL_CATEGORY,
			)
		)

		ClientPlayNetworking.registerGlobalReceiver(ShockImpactPayload.TYPE) { payload, context ->
			context.client().execute { ClientBlastManager.onShockImpact(payload.strength) }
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
		LevelRenderEvents.COLLECT_SUBMITS.register { ctx ->
			HoloPanelRenderer.onCollectSubmits(ctx)
		}
		ClientTickEvents.START_CLIENT_TICK.register { client ->
			HoloPanelController.onStartTick(client)
			while (tacticalMenuKey.consumeClick()) {
				if (client.gui.screen() == null) {
					HoloPanelController.toggleFromKey(client)
				}
			}
		}
		ClientTickEvents.END_CLIENT_TICK.register { client ->
			ClientBlastManager.onClientTick(client)
			AutoShot.onClientTick(client)
			CargoPlaneEffects.onClientTick(client)
		}
		ClientChunkEvents.CHUNK_LOAD.register { level, chunk -> ExploredMap.onChunkLoad(level, chunk) }
		ClientChunkEvents.CHUNK_UNLOAD.register { level, chunk -> ExploredMap.onChunkUnload(level, chunk) }
		ClientLifecycleEvents.CLIENT_STOPPING.register { _ -> ExploredMap.save() }
		ClientPlayConnectionEvents.DISCONNECT.register { _, _ ->
			ExploredMap.disconnect()
			TacticalRemotePanel.clearTargets()
			HoloPanelController.close()
			ClientBlastManager.clear()
		}
		ClientLevelEvents.AFTER_CLIENT_LEVEL_CHANGE.register { _, _ ->
			HoloPanelController.close()
			ClientBlastManager.clear()
		}
	}
}
