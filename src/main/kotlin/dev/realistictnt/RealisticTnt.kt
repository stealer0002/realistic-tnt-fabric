package dev.realistictnt

import net.fabricmc.api.ModInitializer
import org.slf4j.LoggerFactory

object RealisticTnt : ModInitializer {
	const val MOD_ID = "realistic_tnt"
	val LOGGER = LoggerFactory.getLogger(MOD_ID)

	override fun onInitialize() {
		ModAttachments.init()
		ModContent.init()
		LOGGER.info("Realistic TNT initialized")
	}
}
