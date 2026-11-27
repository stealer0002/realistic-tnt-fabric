package dev.realistictnt

import dev.realistictnt.core.BlastConfig
import net.fabricmc.api.ModInitializer
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLevelEvents
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents
import net.fabricmc.loader.api.FabricLoader
import net.minecraft.server.level.FullChunkStatus
import org.slf4j.LoggerFactory

object RealisticTnt : ModInitializer {
	const val MOD_ID = "realistic_tnt"
	val LOGGER = LoggerFactory.getLogger(MOD_ID)

	override fun onInitialize() {
		BlastConfig.load(FabricLoader.getInstance().configDir) { msg ->
			LOGGER.warn("[realistic_tnt] {}", msg)
		}
		ModAttachments.init()
		ModContent.init()
		ModSoundEvents.init()
		ModNetworking.init()
		FuseController.initTicketType()

		CommandRegistrationCallback.EVENT.register { dispatcher, _, _ ->
			TntCommand.register(dispatcher)
		}
		ServerEntityEvents.ENTITY_LOAD.register { entity, level ->
			FuseController.onEntityLoad(entity, level)
		}
		ServerChunkEvents.CHUNK_LOAD.register { level, chunk, _ ->
			DeferredBlastEngine.onChunkLoad(level, chunk)
		}
		ServerChunkEvents.CHUNK_UNLOAD.register { level, chunk ->
			TsunamiEngine.onChunkUnload(level, chunk)
		}
		ServerChunkEvents.FULL_CHUNK_STATUS_CHANGE.register { level, chunk, _, newStatus ->
			if (newStatus.isOrAfter(FullChunkStatus.FULL)) {
				DeferredBlastEngine.onChunkLoad(level, chunk)
			}
		}
		ServerLivingEntityEvents.ALLOW_DAMAGE.register { entity, source, _ ->
			BlastEngine.allowDamage(entity, source)
		}
		ServerTickEvents.END_LEVEL_TICK.register { level ->
			FuseController.onLevelTick(level)
			BlastEngine.onLevelTick(level)
			DeferredBlastEngine.onLevelTick(level)
			TsunamiEngine.onLevelTick(level)
		}
		ServerLevelEvents.UNLOAD.register { _, level ->
			FuseController.onLevelUnload(level)
			BlastEngine.onLevelUnload(level)
			DeferredBlastEngine.onLevelUnload(level)
			TsunamiEngine.onLevelUnload(level)
		}
		ServerLifecycleEvents.SERVER_STOPPING.register { server ->
			FuseController.onServerStopping()
			BlastEngine.onServerStopping()
			DeferredBlastEngine.onServerStopping()
			TsunamiEngine.onServerStopping(server)
		}
		LOGGER.info("Realistic TNT initialized")
	}
}
