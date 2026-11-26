package dev.realistictnt

import net.fabricmc.api.ModInitializer
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLevelEvents
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents
import org.slf4j.LoggerFactory

object RealisticTnt : ModInitializer {
	const val MOD_ID = "realistic_tnt"
	val LOGGER = LoggerFactory.getLogger(MOD_ID)

	override fun onInitialize() {
		ModAttachments.init()
		ModContent.init()
		ServerLivingEntityEvents.ALLOW_DAMAGE.register { entity, source, _ ->
			BlastEngine.allowDamage(entity, source)
		}
		ServerTickEvents.END_LEVEL_TICK.register { level ->
			BlastEngine.onLevelTick(level)
		}
		ServerLevelEvents.UNLOAD.register { _, level ->
			BlastEngine.onLevelUnload(level)
		}
		ServerLifecycleEvents.SERVER_STOPPING.register { _ ->
			BlastEngine.onServerStopping()
		}
		LOGGER.info("Realistic TNT initialized")
	}
}
