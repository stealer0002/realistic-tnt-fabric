package dev.realistictnt.client

import com.mojang.blaze3d.platform.InputConstants
import dev.realistictnt.BlastPuffPayload
import dev.realistictnt.BlastSpawnPayload
import dev.realistictnt.BlastSyncPayload
import dev.realistictnt.BlastTrailsPayload
import dev.realistictnt.ModContent
import dev.realistictnt.OpenAssemblyScreenPayload
import dev.realistictnt.OpenTacticalRemotePayload
import dev.realistictnt.RealisticTnt
import dev.realistictnt.ShockImpactPayload
import dev.realistictnt.TacticalRemoteItem
import dev.realistictnt.TsunamiSpawnPayload
import dev.realistictnt.TsunamiSyncPayload
import net.fabricmc.api.ClientModInitializer
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLevelEvents
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking
import net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry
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
				context.client().gui.setScreen(BombAssemblyScreen(payload.pos))
			}
		}
		ClientPlayNetworking.registerGlobalReceiver(OpenTacticalRemotePayload.TYPE) { payload, context ->
			context.client().execute {
				context.client().gui.setScreen(TacticalRemoteScreen(payload.offHand))
			}
		}
		ClientTickEvents.END_CLIENT_TICK.register { client ->
			ClientBlastManager.onClientTick(client)
			AutoShot.onClientTick(client)
			while (tacticalMenuKey.consumeClick()) {
				if (client.gui.screen() == null) {
					val player = client.player
					if (player != null) {
						val mainRemote = player.mainHandItem.item is TacticalRemoteItem
						val offRemote = !mainRemote && player.offhandItem.item is TacticalRemoteItem
						val invRemote = if (!mainRemote && !offRemote) {
							val inv = player.inventory
							(0 until inv.containerSize).any { slot ->
								val stack = inv.getItem(slot)
								!stack.isEmpty && stack.item is TacticalRemoteItem
							}
						} else {
							false
						}
						if (mainRemote || offRemote || invRemote) {
							client.gui.setScreen(TacticalRemoteScreen(offHand = offRemote))
						}
					}
				}
			}
		}
		ClientPlayConnectionEvents.DISCONNECT.register { _, _ ->
			ClientBlastManager.clear()
		}
		ClientLevelEvents.AFTER_CLIENT_LEVEL_CHANGE.register { _, _ ->
			ClientBlastManager.clear()
		}
	}
}
