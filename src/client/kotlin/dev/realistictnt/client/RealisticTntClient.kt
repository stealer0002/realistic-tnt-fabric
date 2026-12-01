package dev.realistictnt.client

import dev.realistictnt.BlastPuffPayload
import dev.realistictnt.ShockImpactPayload
import dev.realistictnt.BlastSpawnPayload
import dev.realistictnt.BlastSyncPayload
import dev.realistictnt.TsunamiSyncPayload
import dev.realistictnt.BlastTrailsPayload
import dev.realistictnt.TsunamiSpawnPayload
import net.fabricmc.api.ClientModInitializer
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLevelEvents
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements
import net.minecraft.client.renderer.item.properties.numeric.RangeSelectItemModelProperties

object RealisticTntClient : ClientModInitializer {
	override fun onInitializeClient() {
		RangeSelectItemModelProperties.ID_MAPPER.put(DetonatorGpsProperty.ID, DetonatorGpsProperty.MAP_CODEC)
		RangeSelectItemModelProperties.ID_MAPPER.put(DetonatorDangerProperty.ID, DetonatorDangerProperty.MAP_CODEC)
		HudElementRegistry.attachElementAfter(VanillaHudElements.HOTBAR, DetonatorHud.ID, DetonatorHud)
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
		ClientTickEvents.END_CLIENT_TICK.register { client ->
			ClientBlastManager.onClientTick(client)
			AutoShot.onClientTick(client)
		}
		ClientPlayConnectionEvents.DISCONNECT.register { _, _ ->
			ClientBlastManager.clear()
		}
		ClientLevelEvents.AFTER_CLIENT_LEVEL_CHANGE.register { _, _ ->
			ClientBlastManager.clear()
		}
	}
}
