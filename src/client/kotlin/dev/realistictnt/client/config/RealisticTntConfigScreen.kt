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

	override fun init() {
		val section = sections[page]

		// Section tabs along the top.
		val tabW = minOf(84, (width - 20) / sections.size - 4)
		val tabsX = width / 2 - (sections.size * (tabW + 4) - 4) / 2
		sections.forEachIndexed { i, s ->
			val tab = Button.builder(Component.translatable(s.titleKey)) {
				page = i
				rebuildWidgets()
			}.bounds(tabsX + i * (tabW + 4), 32, tabW, 20).build()
			tab.active = i != page
			addRenderableWidget(tab)
		}

		// Two columns of options.
		val colW = 160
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
		centered(graphics, title, 14, 0xFFFFFFFF.toInt())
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
