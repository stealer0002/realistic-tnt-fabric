package dev.realistictnt.client.config

import dev.realistictnt.RealisticTnt
import dev.realistictnt.core.BlastConfig
import dev.realistictnt.core.DroneMath.payloadTiers
import dev.realistictnt.core.Tuning
import net.fabricmc.loader.api.FabricLoader
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.components.AbstractSliderButton
import net.minecraft.client.gui.components.Button
import net.minecraft.client.gui.components.Tooltip
import net.minecraft.client.gui.screens.Screen
import net.minecraft.network.chat.Component
import kotlin.math.roundToInt

/**
 * In-game config screen, opened from Mod Menu. Edits a draft copy of [BlastConfig]; Save writes
 * `config/realistic_tnt.conf` and applies it at once (singleplayer shares the same config object
 * with the integrated server). Expert keys stay file-only on purpose.
 */
class RealisticTntConfigScreen(private val parent: Screen?) :
	Screen(Component.translatable("realistic_tnt.config.title")) {

	private var draft: Tuning = BlastConfig.get()
	private var page = 0
	private var dronePage = 0
	private val drones get() = sections[page].titleKey == "realistic_tnt.config.section.drones"

	private val dronePages by lazy {
		listOf(
				Section("realistic_tnt.config.page.flight", listOf(
					Slider("drone_speed", 30.0, 150.0, 5.0, { it.droneSpeed.toDouble() },
						{ t, v -> t.copy(droneSpeed = v.roundToInt()) }),
					Slider("drone_accel", 5.0, 100.0, 5.0, { it.droneAccel.toDouble() },
						{ t, v -> t.copy(droneAccel = v.roundToInt()) }),
					Slider("drone_inertia", 0.0, 95.0, 5.0, { it.droneInertia.toDouble() },
						{ t, v -> t.copy(droneInertia = v.roundToInt()) }),
					Slider("drone_wind", 0.0, 200.0, 10.0, { it.droneWind.toDouble() },
						{ t, v -> t.copy(droneWind = v.roundToInt()) }),
					Slider("drone_rain", 1.0, 5.0, 1.0, { it.droneRain.toDouble() },
						{ t, v -> t.copy(droneRain = v.roundToInt()) }),
					Slider("drone_recharge", 1.0, 60.0, 1.0, { it.droneRecharge.toDouble() },
						{ t, v -> t.copy(droneRecharge = v.roundToInt()) }),
				)),
				Section("realistic_tnt.config.page.camera", listOf(
					Slider("drone_fov", 40.0, 110.0, 1.0, { it.droneFov.toDouble() },
						{ t, v -> t.copy(droneFov = v.roundToInt()) }),
					Slider("drone_sensitivity", 25.0, 200.0, 5.0, { it.droneSensitivity.toDouble() },
						{ t, v -> t.copy(droneSensitivity = v.roundToInt()) }),
					Slider("drone_damping", 0.0, 90.0, 5.0, { it.droneDamping.toDouble() },
						{ t, v -> t.copy(droneDamping = v.roundToInt()) }),
					Slider("drone_brightness", 50.0, 160.0, 5.0, { it.droneBrightness.toDouble() },
						{ t, v -> t.copy(droneBrightness = v.roundToInt()) }),
					Slider("drone_contrast", 50.0, 160.0, 5.0, { it.droneContrast.toDouble() },
						{ t, v -> t.copy(droneContrast = v.roundToInt()) }),
					Slider("drone_palette", 0.0, 6.0, 1.0, { it.dronePalette.toDouble() },
						{ t, v -> t.copy(dronePalette = v.roundToInt()) },
						{ Component.translatable("realistic_tnt.config.drone_palette.${it.roundToInt()}").string }),
				)),
				Section("realistic_tnt.config.page.hud", listOf(
					Slider("drone_scale", 70.0, 140.0, 5.0, { it.droneScale.toDouble() },
						{ t, v -> t.copy(droneScale = v.roundToInt()) }),
					Slider("drone_margin", 0.0, 20.0, 1.0, { it.droneMargin.toDouble() },
						{ t, v -> t.copy(droneMargin = v.roundToInt()) }),
					Slider("drone_opacity", 0.0, 100.0, 5.0, { it.droneOpacity.toDouble() },
						{ t, v -> t.copy(droneOpacity = v.roundToInt()) }),
					Slider("drone_ink", 0.0, 3.0, 1.0, { it.droneInk.toDouble() },
						{ t, v -> t.copy(droneInk = v.roundToInt()) },
						{ Component.translatable("realistic_tnt.config.drone_ink.${it.roundToInt()}").string }),
					Toggle("drone_horizon", { it.droneHorizon }, { t, v -> t.copy(droneHorizon = v) }),
					Toggle("drone_telemetry", { it.droneTelemetry }, { t, v -> t.copy(droneTelemetry = v) }),
				)),
				Section("realistic_tnt.config.page.visuals", listOf(
					Toggle("drone_leds", { it.droneLeds }, { t, v -> t.copy(droneLeds = v) }),
					Toggle("drone_particles", { it.droneParticles }, { t, v -> t.copy(droneParticles = v) }),
					Toggle("drone_animation", { it.droneAnimation }, { t, v -> t.copy(droneAnimation = v) }),
					Toggle("drone_detail", { it.droneDetail }, { t, v -> t.copy(droneDetail = v) }),
					Slider("drone_draw", 16.0, 256.0, 8.0, { it.droneDraw.toDouble() },
						{ t, v -> t.copy(droneDraw = v.roundToInt()) }),
					Toggle("drone_effects", { it.droneEffects }, { t, v -> t.copy(droneEffects = v) }),
				)),
				Section("realistic_tnt.config.page.sound", listOf(
					Slider("drone_motors", 0.0, 100.0, 5.0, { it.droneMotors.toDouble() },
						{ t, v -> t.copy(droneMotors = v.roundToInt()) }),
					Slider("drone_alerts", 0.0, 100.0, 5.0, { it.droneAlerts.toDouble() },
						{ t, v -> t.copy(droneAlerts = v.roundToInt()) }),
					Slider("drone_static", 0.0, 100.0, 5.0, { it.droneStatic.toDouble() },
						{ t, v -> t.copy(droneStatic = v.roundToInt()) }),
					Toggle("drone_echo", { it.droneEcho }, { t, v -> t.copy(droneEcho = v) }),
					Toggle("drone_weather", { it.droneWeather }, { t, v -> t.copy(droneWeather = v) }),
					Toggle("drone_hints", { it.droneHints }, { t, v -> t.copy(droneHints = v) }),
				)),
				Section("realistic_tnt.config.page.server", listOf(
					Slider("drone_limit", 1.0, 64.0, 1.0, { it.droneLimit.toDouble() },
						{ t, v -> t.copy(droneLimit = v.roundToInt()) }),
					Slider("drone_access", 0.0, 2.0, 1.0, { it.droneAccess.toDouble() },
						{ t, v -> t.copy(droneAccess = v.roundToInt()) },
						{ Component.translatable("realistic_tnt.config.drone_access.${it.roundToInt()}").string }),
					Toggle("drone_sharing", { it.droneSharing }, { t, v -> t.copy(droneSharing = v) }),
					Slider("drone_total", 1.0, 512.0, 1.0, { it.droneTotal.toDouble() },
						{ t, v -> t.copy(droneTotal = v.roundToInt()) }),
					Toggle("drone_damage", { it.droneDamage }, { t, v -> t.copy(droneDamage = v) }),
					Toggle("drone_races", { it.droneRaces }, { t, v -> t.copy(droneRaces = v) }),
				)),
				Section("realistic_tnt.config.presets", emptyList()),
		)
	}

	private fun preset(i: Int) {
		val base = draft.copy(droneEffects = true, droneDetail = true, droneParticles = true,
			droneAnimation = true, dronePalette = 0, droneNoise = 0.5f, droneSpeed = 100,
			droneDamping = 0, droneRain = 2, droneWind = 100, droneAccel = 50, droneInertia = 25)
		draft = when (i) {
			0 -> base.copy(droneAccel = 100, droneInertia = 0, droneWind = 30, dronePalette = 5)
			1 -> base.copy(droneAccel = 25, droneInertia = 65, droneWind = 125, droneRain = 3)
			2 -> base.copy(droneDamping = 80, dronePalette = 6, droneNoise = 0f, droneSpeed = 65)
			3 -> base.copy(droneEffects = false, droneDetail = false, droneParticles = false, droneAnimation = false)
			else -> draft
		}
		dronePage = 1
		rebuildWidgets()
	}

	override fun init() {
		val section = if (drones && dronePage > 0) dronePages[dronePage - 1] else sections[page]
		if (drones) {
			fun step(dir: Int) {
				dronePage = Math.floorMod(dronePage + dir, dronePages.size + 1)
				rebuildWidgets()
			}
			addRenderableWidget(Button.builder(Component.literal("<")) { step(-1) }.bounds(width / 2 - 136, 6, 32, 20).build())
			addRenderableWidget(Button.builder(Component.literal(">")) { step(1) }.bounds(width / 2 + 104, 6, 32, 20).build())
			if (dronePage == dronePages.size) for (i in 0..4) {
				val label = Component.translatable("realistic_tnt.config.preset$i")
				addRenderableWidget(Button.builder(label) { preset(i) }
					.bounds(width / 2 - 155 + i % 2 * 158, 64 + i / 2 * 24, 152, 20).build())
			}
		}

		// Section tabs along the top.
		val tabW = minOf(84, (width - 20) / sections.size - 4)
		val tabsX = width / 2 - (sections.size * (tabW + 4) - 4) / 2
		sections.forEachIndexed { i, s ->
			val tab = Button.builder(Component.translatable(s.titleKey)) {
				page = i
				dronePage = 0
				rebuildWidgets()
			}.bounds(tabsX + i * (tabW + 4), 32, tabW, 20).build()
			tab.active = i != page
			addRenderableWidget(tab)
		}

		// Two columns of options.
		val colW = minOf(160, width / 2 - 8)
		val left = width / 2 - colW - 5
		section.entries.forEachIndexed { i, entry ->
			val x = if (i % 2 == 0) left else width / 2 + 5
			val y = 64 + (i / 2) * 24
			addRenderableWidget(entry.widget(x, y, colW))
		}

		// Bottom bar.
		val bottom = height - 28
		addRenderableWidget(
			Button.builder(Component.translatable("realistic_tnt.config.reset_section")) {
				section.entries.forEach { draft = it.reset(draft) }
				rebuildWidgets()
			}.bounds(width / 2 - 154, bottom, 100, 20).build()
		)
		addRenderableWidget(
			Button.builder(Component.translatable("gui.cancel")) { onClose() }
				.bounds(width / 2 - 50, bottom, 100, 20).build()
		)
		addRenderableWidget(
			Button.builder(Component.translatable("realistic_tnt.config.save")) {
				BlastConfig.save(FabricLoader.getInstance().configDir, draft) { msg ->
					RealisticTnt.LOGGER.warn("[realistic_tnt] {}", msg)
				}
				onClose()
			}.bounds(width / 2 + 54, bottom, 100, 20).build()
		)
	}

	override fun extractRenderState(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, delta: Float) {
		super.extractRenderState(graphics, mouseX, mouseY, delta)
		val heading = if (!drones) title else {
			val label = if (dronePage == 0) sections[page] else dronePages[dronePage - 1]
			Component.translatable(label.titleKey).append("  ${dronePage + 1}/${dronePages.size + 1}")
		}
		centered(graphics, heading, 13, 0xFFFFFFFF.toInt())
		centered(graphics, Component.translatable("realistic_tnt.config.note"), height - 44, 0xFFA0A0A0.toInt())
	}

	private fun centered(graphics: GuiGraphicsExtractor, text: Component, y: Int, color: Int) {
		graphics.text(font, text, width / 2 - font.width(text) / 2, y, color, true)
	}

	override fun onClose() {
		Minecraft.getInstance().gui.setScreen(parent)
	}

	// ---- option model -------------------------------------------------------------------

	private class Section(val titleKey: String, val entries: List<Entry>)

	private sealed interface Entry {
		val key: String
		fun reset(t: Tuning): Tuning
		fun widget(x: Int, y: Int, w: Int): net.minecraft.client.gui.components.AbstractWidget
	}

	private inner class Toggle(
		override val key: String,
		val get: (Tuning) -> Boolean,
		val set: (Tuning, Boolean) -> Tuning,
	) : Entry {
		override fun reset(t: Tuning) = set(t, get(BlastConfig.DEFAULTS))
		private fun label(): Component = Component.translatable(
			"realistic_tnt.config.option_value",
			Component.translatable("realistic_tnt.config.$key"),
			Component.translatable(if (get(draft)) "options.on" else "options.off"),
		)

		override fun widget(x: Int, y: Int, w: Int) =
			Button.builder(label()) { b ->
				draft = set(draft, !get(draft))
				b.message = label()
			}.bounds(x, y, w, 20)
				.tooltip(Tooltip.create(Component.translatable("realistic_tnt.config.$key.tip")))
				.build()
	}

	/** A slider over [min]..[max] snapped to [step]. Ints use step 1. */
	private inner class Slider(
		override val key: String,
		val min: Double,
		val max: Double,
		val step: Double,
		val get: (Tuning) -> Double,
		val set: (Tuning, Double) -> Tuning,
		val format: (Double) -> String = { if (step >= 1.0) it.roundToInt().toString() else "%.2f".format(it) },
	) : Entry {
		override fun reset(t: Tuning) = set(t, get(BlastConfig.DEFAULTS))

		private fun snap(v: Double): Double {
			val snapped = min + ((v - min) / step).roundToInt() * step
			return snapped.coerceIn(min, max)
		}

		override fun widget(x: Int, y: Int, w: Int): AbstractSliderButton {
			val start = ((get(draft) - min) / (max - min)).coerceIn(0.0, 1.0)
			val slider = object : AbstractSliderButton(x, y, w, 20, Component.empty(), start) {
				init {
					updateMessage()
				}

				private fun current(): Double = snap(min + value * (max - min))

				override fun updateMessage() {
					message = Component.translatable(
						"realistic_tnt.config.option_value",
						Component.translatable("realistic_tnt.config.$key"),
						Component.literal(format(current())),
					)
				}

				override fun applyValue() {
					draft = set(draft, current())
				}
			}
			slider.setTooltip(Tooltip.create(Component.translatable("realistic_tnt.config.$key.tip")))
			return slider
		}
	}

	private val sections: List<Section> by lazy {
		listOf(
			Section(
				"realistic_tnt.config.section.visuals", listOf(
					Slider("tnt_flash", 0.0, 2.0, 0.05, { it.tntFlash.toDouble() }, { t, v -> t.copy(tntFlash = v.toFloat()) }),
					Slider("tnt_distortion", 0.0, 2.0, 0.05, { it.tntDistortion.toDouble() }, { t, v -> t.copy(tntDistortion = v.toFloat()) }),
					Slider("tnt_detail", 0.0, 2.0, 1.0, { it.tntDetail.toDouble() }, { t, v -> t.copy(tntDetail = v.roundToInt()) }) {
						Component.translatable("realistic_tnt.config.tnt_detail.${it.roundToInt()}").string
					},
					Toggle("tsunami_shader", { it.tsunamiShader }, { t, v -> t.copy(tsunamiShader = v) }),
					Slider("mushroom_min_yield", 100.0, 20000.0, 100.0, { it.mushroomMinYield.toDouble() }, { t, v -> t.copy(mushroomMinYield = v.toFloat()) }),
					Slider("mushroom_full_yield", 100.0, 50000.0, 100.0, { it.mushroomFullYield.toDouble() }, { t, v -> t.copy(mushroomFullYield = v.toFloat()) }),
				)
			),
			Section(
				"realistic_tnt.config.section.destruction", listOf(
					Slider("debris_percent", 0.0, 100.0, 1.0, { it.debrisPercent.toDouble() }, { t, v -> t.copy(debrisPercent = v.roundToInt()) }),
					Slider("knockback", 0.0, 4.0, 0.05, { it.knockback }, { t, v -> t.copy(knockback = v) }),
					Slider("lift_throws", 0.0, 200.0, 1.0, { it.liftThrows.toDouble() }, { t, v -> t.copy(liftThrows = v.roundToInt()) }),
					Slider("max_throw_speed", 0.1, 3.9, 0.05, { it.maxThrowSpeed }, { t, v -> t.copy(maxThrowSpeed = v) }),
					Slider("max_falling", 0.0, 8192.0, 64.0, { it.maxFalling.toDouble() }, { t, v -> t.copy(maxFalling = v.roundToInt()) }),
					Toggle("scorch", { it.scorch }, { t, v -> t.copy(scorch = v) }),
					Toggle("fire", { it.fire }, { t, v -> t.copy(fire = v) }),
					Toggle("realistic_fire", { it.realisticFire }, { t, v -> t.copy(realisticFire = v) }),
					Toggle("shock_shadow", { it.shockShadow }, { t, v -> t.copy(shockShadow = v) }),
					Toggle("collapse", { it.collapse }, { t, v -> t.copy(collapse = v) }),
				)
			),
			Section(
				"realistic_tnt.config.section.nuclear", listOf(
					Slider("cloud_linger_secs", 0.0, 1800.0, 10.0, { it.cloudLingerSecs.toDouble() }, { t, v -> t.copy(cloudLingerSecs = v.toFloat()) }),
					Toggle("nuclear_winter", { it.nuclearWinter }, { t, v -> t.copy(nuclearWinter = v) }),
					Slider("winter_soot_blocks", 10000.0, 2000000.0, 10000.0, { it.winterSootBlocks.toDouble() }, { t, v -> t.copy(winterSootBlocks = v.toFloat()) }),
					Slider("winter_half_life_days", 0.5, 30.0, 0.5, { it.winterHalfLifeDays.toDouble() }, { t, v -> t.copy(winterHalfLifeDays = v.toFloat()) }),
					Toggle("winter_freeze", { it.winterFreeze }, { t, v -> t.copy(winterFreeze = v) }),
					Toggle("fallout", { it.fallout }, { t, v -> t.copy(fallout = v) }),
					Toggle("radiation_sickness", { it.radiationSickness }, { t, v -> t.copy(radiationSickness = v) }),
				)
			),
			Section(
				"realistic_tnt.config.section.tsunami", listOf(
					Toggle("tsunami", { it.tsunami }, { t, v -> t.copy(tsunami = v) }),
					Toggle("tsunami_flood", { it.tsunamiFlood }, { t, v -> t.copy(tsunamiFlood = v) }),
					Slider("tsunami_min_yield", 1.0, 1000.0, 1.0, { it.tsunamiMinYield.toDouble() }, { t, v -> t.copy(tsunamiMinYield = v.toFloat()) }),
					Slider("tsunami_max_height", 2.0, 64.0, 1.0, { it.tsunamiMaxHeight.toDouble() }, { t, v -> t.copy(tsunamiMaxHeight = v.roundToInt()) }),
				)
			),
			Section(
				"realistic_tnt.config.section.performance", listOf(
					Toggle("deferred_chunks", { it.deferredChunks }, { t, v -> t.copy(deferredChunks = v) }),
					Slider("hold_chunks", 1.0, 32.0, 1.0, { it.holdChunks.toDouble() }, { t, v -> t.copy(holdChunks = v.roundToInt()) }),
					Slider("tick_budget_ms", 2.0, 100.0, 1.0, { it.tickBudgetMs.toDouble() }, { t, v -> t.copy(tickBudgetMs = v.roundToInt()) }),
					Toggle("anthem", { it.anthem }, { t, v -> t.copy(anthem = v) }),
					Toggle("strike_ops_only", { it.strikeOpsOnly }, { t, v -> t.copy(strikeOpsOnly = v) }),
					Slider("strike_cooldown_secs", 0.0, 600.0, 5.0, { it.strikeCooldownSecs.toDouble() }, { t, v -> t.copy(strikeCooldownSecs = v.roundToInt()) }),
				)
			),
			Section(
				"realistic_tnt.config.section.drones", listOf(
					Toggle("drones", { it.drones }, { t, v -> t.copy(drones = v) }),
					Slider("drone_battery", 5.0, 1800.0, 1.0, { it.droneBattery.toDouble() }, { t, v -> t.copy(droneBattery = v.roundToInt()) }),
					Slider("drone_range", 8.0, 256.0, 1.0, { it.droneRange.toDouble() }, { t, v -> t.copy(droneRange = v.roundToInt()) }),
					Slider("drone_noise", 0.0, 1.0, 0.05, { it.droneNoise.toDouble() }, { t, v -> t.copy(droneNoise = v.toFloat()) }),
					Toggle("kamikaze_drone", { it.kamikazeDrone }, { t, v -> t.copy(kamikazeDrone = v) }),
					Slider("drone_payload", 0.0, payloadTiers.lastIndex.toDouble(), 1.0,
						{ payloadTiers.indexOf(it.dronePayloadTier).toDouble() },
						{ t, v -> t.copy(dronePayloadTier = payloadTiers[v.roundToInt()]) },
						{ "×${payloadTiers[it.roundToInt()]}" }),
				)
			),
			Section(
				"realistic_tnt.config.section.limits", listOf(
					Slider("crater_max_radius", 16.0, 512.0, 1.0, { it.craterMaxRadius.toDouble() }, { t, v -> t.copy(craterMaxRadius = v.roundToInt()) }),
					Slider("destruction_max_radius", 64.0, 1024.0, 1.0, { it.destructionMaxRadius.toDouble() }, { t, v -> t.copy(destructionMaxRadius = v.roundToInt()) }),
					Slider("visual_max_radius", 256.0, 4000.0, 1.0, { it.visualMaxRadius.toDouble() }, { t, v -> t.copy(visualMaxRadius = v.roundToInt()) }),
					Slider("lift_yield", 0.5, 64.0, 0.5, { it.liftYield.toDouble() }, { t, v -> t.copy(liftYield = v.toFloat()) }),
				)
			),
		)
	}
}
