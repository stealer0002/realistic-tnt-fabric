package dev.realistictnt.client.config

import com.terraformersmc.modmenu.api.ConfigScreenFactory
import com.terraformersmc.modmenu.api.ModMenuApi

/** Mod Menu entrypoint: the "Config" button opens [RealisticTntConfigScreen]. Mod Menu stays optional. */
class ModMenuIntegration : ModMenuApi {
	override fun getModConfigScreenFactory(): ConfigScreenFactory<*> =
		ConfigScreenFactory { parent -> RealisticTntConfigScreen(parent) }
}
