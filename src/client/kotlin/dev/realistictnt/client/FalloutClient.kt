package dev.realistictnt.client

import dev.realistictnt.FalloutMapPayload
import dev.realistictnt.FalloutStatusPayload
import dev.realistictnt.GeigerCounterItem
import dev.realistictnt.ModContent
import dev.realistictnt.RealisticTnt
import dev.realistictnt.core.FalloutMath
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElement
import net.minecraft.client.DeltaTracker
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.resources.sounds.SimpleSoundInstance
import net.minecraft.client.resources.sounds.SoundInstance
import net.minecraft.network.chat.Component
import net.minecraft.resources.Identifier
import net.minecraft.sounds.SoundSource
import net.minecraft.world.level.levelgen.Heightmap
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Client side of the fallout: keeps the last [FalloutStatusPayload], clicks the Geiger counter, lets
 * black rain and grey ash fall around the player, and holds the notebook's fallout map.
 */
object FalloutClient {
	private val CLICK_ID: Identifier = Identifier.fromNamespaceAndPath(RealisticTnt.MOD_ID, "geiger.click")
	private val RAIN_ID: Identifier = Identifier.withDefaultNamespace("weather.rain")

	/** A status older than this (ticks) is stale: the server stopped sending, so all is clean. */
	private const val STALE_TICKS = 40

	var rate = 0.0
		private set
	var outdoorRate = 0.0
		private set
	var dose = 0.0
		private set
	var rain = 0.0
		private set
	var ash = 0.0
		private set
	var windHeading = 0.0
		private set
	var windSpeed = 0.0
		private set
	private var lastStatusTick = Long.MIN_VALUE / 2
	private var clientTicks = 0L

	/** Smoothed counts per minute shown on the dial (a real counter integrates over a few seconds). */
	var shownCpm = 0.0
		private set

	fun onStatus(p: FalloutStatusPayload) {
		rate = p.rate.toDouble().coerceAtLeast(0.0)
		outdoorRate = p.outdoorRate.toDouble().coerceAtLeast(0.0)
		dose = p.dose.toDouble().coerceAtLeast(0.0)
		rain = p.rain.toDouble().coerceIn(0.0, 1.0)
		ash = p.ash.toDouble().coerceIn(0.0, 1.0)
		windHeading = p.windHeading.toDouble()
		windSpeed = p.windSpeed.toDouble()
		lastStatusTick = clientTicks
	}

	fun holdsGeiger(client: Minecraft): Boolean {
		val player = client.player ?: return false
		return player.mainHandItem.`is`(ModContent.GEIGER_COUNTER) || player.offhandItem.`is`(ModContent.GEIGER_COUNTER)
	}

	fun clear() {
		rate = 0.0
		outdoorRate = 0.0
		dose = 0.0
		rain = 0.0
		ash = 0.0
		shownCpm = 0.0
		FalloutMapClient.clear()
	}

	fun onClientTick(client: Minecraft) {
		clientTicks++
		if (clientTicks - lastStatusTick > STALE_TICKS) {
			rate = 0.0
			outdoorRate = 0.0
			rain = 0.0
			ash = 0.0
		}
		val level = client.level ?: return
		val player = client.player ?: return
		if (client.isPaused) return
		val cpm = FalloutMath.cpm(rate)
		shownCpm += (cpm - shownCpm) * 0.15
		if (holdsGeiger(client)) clicks(client, cpm)
		if (rain > 0.02 || ash > 0.02) precipitation(client, level, player)
	}

	private fun clicks(client: Minecraft, cpm: Double) {
		val random = SoundInstance.createUnseededRandom()
		val perTick = min(cpm, FalloutMath.GEIGER_SATURATION_CPM) / 60.0 / 20.0
		// Poisson draw, capped: past a few clicks per tick it is one continuous crackle anyway.
		val l = exp(-perTick)
		var k = 0
		var p = random.nextDouble()
		while (p > l && k < 4) {
			k++
			p *= random.nextDouble()
		}
		repeat(k) {
			client.soundManager.play(
				SimpleSoundInstance(
					CLICK_ID,
					SoundSource.PLAYERS,
					0.45f,
					0.85f + random.nextFloat() * 0.3f,
					random,
					false,
					0,
					SoundInstance.Attenuation.NONE,
					0.0,
					0.0,
					0.0,
					true,
				)
			)
		}
	}

	private fun precipitation(client: Minecraft, level: net.minecraft.client.multiplayer.ClientLevel, player: net.minecraft.world.entity.player.Player) {
		val rand = level.random
		val rad = Math.toRadians(windHeading)
		// Heading 0 = north (-Z), 90 = east (+X).
		val wx = sin(rad) * windSpeed / 20.0
		val wz = -cos(rad) * windSpeed / 20.0
		val rainCount = (rain * 60.0).toInt()
		for (i in 0 until rainCount) {
			val x = player.x + (rand.nextDouble() - 0.5) * 28.0
			val z = player.z + (rand.nextDouble() - 0.5) * 28.0
			val top = level.getHeight(Heightmap.Types.MOTION_BLOCKING, kotlin.math.floor(x).toInt(), kotlin.math.floor(z).toInt())
			val y = max(top.toDouble(), player.y) + 6.0 + rand.nextDouble() * 8.0
			level.addAlwaysVisibleParticle(ModContent.BLACK_RAIN_PARTICLE, true, x, y, z, wx * 0.6, -1.1, wz * 0.6)
		}
		val ashCount = (ash * 14.0 + rain * 3.0).toInt()
		for (i in 0 until ashCount) {
			val x = player.x + (rand.nextDouble() - 0.5) * 32.0
			val z = player.z + (rand.nextDouble() - 0.5) * 32.0
			val top = level.getHeight(Heightmap.Types.MOTION_BLOCKING, kotlin.math.floor(x).toInt(), kotlin.math.floor(z).toInt())
			val y = max(top.toDouble(), player.y) + 4.0 + rand.nextDouble() * 12.0
			level.addAlwaysVisibleParticle(ModContent.FALLOUT_ASH_PARTICLE, true, x, y, z, wx, -0.04, wz)
		}
		if (rain > 0.1 && clientTicks % 30L == 0L) {
			val random = SoundInstance.createUnseededRandom()
			client.soundManager.play(
				SimpleSoundInstance(
					RAIN_ID, SoundSource.WEATHER, (0.15 + rain * 0.35).toFloat(), 0.8f, random, false, 0,
					SoundInstance.Attenuation.NONE, 0.0, 0.0, 0.0, true,
				)
			)
		}
	}
}

/** Latest fallout map the server sent for the notebook. */
object FalloutMapClient {
	var dimension: String = ""
		private set
	val rates: HashMap<Long, Float> = HashMap()
	var puffs: FloatArray = FloatArray(0)
		private set
	var windHeading = 0.0
		private set
	var windSpeed = 0.0
		private set

	/** Bumped on every new map, so the notebook knows to repaint. */
	var revision: Long = 0L
		private set

	fun onPayload(p: FalloutMapPayload) {
		dimension = p.dimension
		rates.clear()
		for (i in p.keys.indices) {
			if (i < p.rates.size) rates[p.keys[i]] = p.rates[i]
		}
		puffs = p.puffs
		windHeading = p.windHeading.toDouble()
		windSpeed = p.windSpeed.toDouble()
		revision++
	}

	fun clear() {
		rates.clear()
		puffs = FloatArray(0)
		revision++
	}

	/** Current R/h of the chunk holding block ([x], [z]), 0 when clean or unknown. */
	fun rateAt(x: Int, z: Int): Float = rates[FalloutMath.chunkKey(x shr 4, z shr 4)] ?: 0f

	/** ARGB tint for a dose-rate band, transparent for band 0. */
	fun tint(band: Int): Int = when (band) {
		1 -> 0x50E8E070
		2 -> 0x78F0D020
		3 -> 0x96F08010.toInt()
		4 -> 0xAAE02010.toInt()
		5 -> 0xC0A010C0.toInt()
		else -> 0
	}
}

/** Bottom-left HUD readout while a Geiger counter is held. */
object GeigerHud : HudElement {
	val ID: Identifier = Identifier.fromNamespaceAndPath(RealisticTnt.MOD_ID, "geiger_hud")

	override fun extractRenderState(gui: GuiGraphicsExtractor, deltaTracker: DeltaTracker) {
		if (CinematicClient.isActive()) return
		val client = Minecraft.getInstance()
		if (!FalloutClient.holdsGeiger(client)) return
		val font = client.font
		val rate = FalloutClient.rate
		val band = FalloutMath.band(rate)
		val accent = when (band) {
			0 -> 0xFF55FF55.toInt()
			1 -> 0xFFB8F040.toInt()
			2 -> 0xFFFFFF55.toInt()
			3 -> 0xFFFFAA00.toInt()
			4 -> 0xFFFF5555.toInt()
			else -> 0xFFFF55FF.toInt()
		}
		val overload = FalloutMath.cpm(rate) >= FalloutMath.GEIGER_SATURATION_CPM
		val cpmText = if (overload) {
			Component.translatable("realistic_tnt.geiger.overload").string
		} else {
			"${FalloutClient.shownCpm.toLong()} CPM"
		}
		val title = "☢ ${FalloutMath.formatRate(rate)} · $cpmText"
		val stage = FalloutMath.sicknessStage(FalloutClient.dose)
		val shelter = if (FalloutClient.outdoorRate > 0.0 && rate < FalloutClient.outdoorRate * 0.9) {
			" · sheltered x${(FalloutClient.outdoorRate / rate.coerceAtLeast(1e-9)).toInt()}"
		} else {
			""
		}
		val detail = "Dose ${FalloutMath.formatDose(FalloutClient.dose)} · " +
			Component.translatable("realistic_tnt.radiation.stage.$stage").string + shelter
		val windLine = String.format(
			java.util.Locale.ROOT, "Wind %s %.0f km/h", GeigerCounterItem.compass(FalloutClient.windHeading), FalloutClient.windSpeed * 3.6,
		)
		val textW = maxOf(font.width(title), font.width(detail), font.width(windLine))
		val padX = 7
		val padY = 5
		val boxW = textW + padX * 2 + 4
		val boxH = font.lineHeight * 3 + padY * 2 + 6
		val x = 8
		val y = max(6, gui.guiHeight() - boxH - 8)
		gui.fill(x, y, x + boxW, y + boxH, 0xB8101218.toInt())
		gui.fill(x, y, x + 3, y + boxH, accent)
		gui.text(font, title, x + padX + 3, y + padY, accent, true)
		gui.text(font, detail, x + padX + 3, y + padY + font.lineHeight + 3, 0xFFE6E6E6.toInt(), true)
		gui.text(font, windLine, x + padX + 3, y + padY + (font.lineHeight + 3) * 2, 0xFFAAAAAA.toInt(), true)
	}
}

/**
 * What radiation sickness looks like from the inside: a sickly green vignette that pulses harder each
 * stage, and, in a really hot field, the white flashes in the eye that astronauts and reactor
 * accidents describe (particles hitting the retina).
 */
object RadiationOverlay : HudElement {
	val ID: Identifier = Identifier.fromNamespaceAndPath(RealisticTnt.MOD_ID, "radiation_overlay")
	private val random = java.util.Random()

	override fun extractRenderState(gui: GuiGraphicsExtractor, deltaTracker: DeltaTracker) {
		if (CinematicClient.isActive()) return
		val client = Minecraft.getInstance()
		val player = client.player ?: return
		val effect = player.getEffect(dev.realistictnt.RadiationEffects.RADIATION_SICKNESS)
		val stage = if (effect != null) effect.amplifier + 1 else 0
		val w = gui.guiWidth()
		val h = gui.guiHeight()
		if (stage > 0) {
			val t = (player.tickCount + deltaTracker.getGameTimeDeltaPartialTick(false)) / 20.0
			val pulse = 0.65 + 0.35 * sin(t * (1.2 + stage * 0.5))
			val maxAlpha = (0.10 + 0.07 * stage) * pulse
			val band = (minOf(w, h) * (0.10 + 0.03 * stage)).toInt().coerceAtLeast(8)
			val steps = 8
			for (i in 0 until steps) {
				val a = (maxAlpha * (1.0 - i.toDouble() / steps) * 255).toInt().coerceIn(0, 255)
				val color = (a shl 24) or 0x6FBF1A
				val inset = band * i / steps
				val thick = (band / steps).coerceAtLeast(1)
				gui.fill(inset, inset, w - inset, inset + thick, color)
				gui.fill(inset, h - inset - thick, w - inset, h - inset, color)
				gui.fill(inset, inset + thick, inset + thick, h - inset - thick, color)
				gui.fill(w - inset - thick, inset + thick, w - inset, h - inset - thick, color)
			}
		}
		val rate = FalloutClient.rate
		if (rate >= 50.0) {
			val flashes = min(12, (kotlin.math.log10(rate) * 2.0).toInt())
			for (i in 0 until flashes) {
				if (random.nextInt(4) != 0) continue
				val x = random.nextInt(w)
				val y = random.nextInt(h)
				gui.fill(x, y, x + 1, y + 1, 0xCCFFFFFF.toInt())
			}
		}
	}
}
