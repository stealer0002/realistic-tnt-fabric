package dev.realistictnt.client

import dev.realistictnt.FalloutMapPayload
import dev.realistictnt.FalloutStatusPayload
import dev.realistictnt.GeigerCounterItem
import dev.realistictnt.ModContent
import dev.realistictnt.RealisticTnt
import dev.realistictnt.core.FalloutMath
import dev.realistictnt.core.RadiationMath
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
	private val ALARM_ID: Identifier = Identifier.withDefaultNamespace("block.note_block.bit")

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
	/** Compass index toward cleaner ground, -1 when flat (see [FalloutStatusPayload.cleanDir]). */
	var cleanDir = -1
		private set
	var hotDir = -1
		private set
	var iodineTicks = 0
		private set
	var prussianTicks = 0
		private set

	/** Highest rate seen since the counter was last picked up. */
	var peakRate = 0.0
		private set

	/** +1 rising, -1 falling, 0 steady, over the last ~3 seconds. */
	var trend = 0
		private set

	/** True while the held counter's alarm is sounding. */
	var alarming = false
		private set

	private val history = DoubleArray(6)
	private var historyFill = 0
	private var held = false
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
		cleanDir = p.cleanDir
		hotDir = p.hotDir
		iodineTicks = p.iodineTicks
		prussianTicks = p.prussianTicks
		lastStatusTick = clientTicks
		// Status comes every 10 ticks: 6 samples = 3 s of trend.
		val oldest = history[0]
		System.arraycopy(history, 1, history, 0, history.size - 1)
		history[history.size - 1] = rate
		if (historyFill < history.size) historyFill++
		trend = if (historyFill >= history.size) RadiationMath.trend(oldest, rate) else 0
		if (rate > peakRate) peakRate = rate
	}

	/** Alarm index of the counter in hand (main hand first), or -1 when none is held. */
	fun heldAlarm(client: Minecraft): Int {
		val player = client.player ?: return -1
		val stack = when {
			player.mainHandItem.`is`(ModContent.GEIGER_COUNTER) -> player.mainHandItem
			player.offhandItem.`is`(ModContent.GEIGER_COUNTER) -> player.offhandItem
			else -> return -1
		}
		return GeigerCounterItem.alarmOf(stack)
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
		peakRate = 0.0
		historyFill = 0
		cleanDir = -1
		hotDir = -1
		iodineTicks = 0
		prussianTicks = 0
		alarming = false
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
		val holding = holdsGeiger(client)
		if (holding && !held) peakRate = rate
		held = holding
		if (holding) {
			clicks(client, cpm)
			alarm(client)
		} else {
			alarming = false
		}
		if (rain > 0.02 || ash > 0.02) precipitation(client, level, player)
	}

	private fun alarm(client: Minecraft) {
		val index = heldAlarm(client)
		alarming = index > 0 && rate >= RadiationMath.alarmRph(index)
		if (!alarming) return
		// Faster beeping the further past the threshold.
		val over = rate / RadiationMath.alarmRph(index)
		val period = when {
			over >= 100.0 -> 4L
			over >= 10.0 -> 8L
			else -> 16L
		}
		if (clientTicks % period != 0L) return
		val random = SoundInstance.createUnseededRandom()
		client.soundManager.play(
			SimpleSoundInstance(
				ALARM_ID, SoundSource.PLAYERS, 0.5f, 1.9f, random, false, 0,
				SoundInstance.Attenuation.NONE, 0.0, 0.0, 0.0, true,
			)
		)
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

/** Bottom-left HUD readout while a Geiger counter is held: log dial, readings, direction finder. */
object GeigerHud : HudElement {
	val ID: Identifier = Identifier.fromNamespaceAndPath(RealisticTnt.MOD_ID, "geiger_hud")

	private val ARROWS = arrayOf("↑", "↗", "→", "↘", "↓", "↙", "←", "↖")

	/** Arrow pointing at compass index [dir] as seen by a player facing [yRot] (vanilla yaw, 0 = south). */
	private fun arrow(dir: Int, yRot: Float): String {
		val facing = (yRot.toDouble() + 180.0)
		val rel = ((RadiationMath.headingOf(dir) - facing) % 360.0 + 360.0 + 22.5) % 360.0
		return ARROWS[(rel / 45.0).toInt().coerceIn(0, 7)]
	}

	// Shared HUD palette (design review); switch to UiPalette once it lands.
	private val BAND = intArrayOf(0xFF57F59A.toInt(), 0xFFB8F040.toInt(), 0xFFFFE040.toInt(), 0xFFFFB13B.toInt(), 0xFFFF6565.toInt(), 0xFFD070FF.toInt())
	private const val BG = 0xC8060D16.toInt()
	private const val BORDER = 0xFF2D4A5C.toInt()
	private const val TEXT = 0xFFE4F6FF.toInt()
	private const val TEXT_DIM = 0xFF8FA5B6.toInt()
	private const val PEAK = 0xFFFFB13B.toInt()
	private const val ALARM = 0xFFFF6565.toInt()

	private fun accent(band: Int): Int = BAND[band.coerceIn(0, 5)]

	override fun extractRenderState(gui: GuiGraphicsExtractor, deltaTracker: DeltaTracker) {
		if (CinematicClient.isActive()) return
		val client = Minecraft.getInstance()
		if (!FalloutClient.holdsGeiger(client)) return
		val player = client.player ?: return
		val font = client.font
		val rate = FalloutClient.rate
		val band = FalloutMath.band(rate)
		val accent = accent(band)
		val overload = FalloutMath.cpm(rate) >= FalloutMath.GEIGER_SATURATION_CPM
		val cpmText = if (overload) {
			Component.translatable("realistic_tnt.geiger.overload").string
		} else {
			"${FalloutClient.shownCpm.toLong()} CPM"
		}
		val trend = when (FalloutClient.trend) {
			1 -> " ▲"
			-1 -> " ▼"
			else -> ""
		}
		val title = "☢ ${FalloutMath.formatRate(rate)}$trend · $cpmText"
		val dose = FalloutClient.dose
		val stage = FalloutMath.sicknessStage(dose)
		val shelter = if (FalloutClient.outdoorRate > 0.0 && rate < FalloutClient.outdoorRate * 0.9) {
			" · " + Component.translatable("realistic_tnt.geiger.hud.sheltered", (FalloutClient.outdoorRate / rate.coerceAtLeast(1e-9)).toInt()).string
		} else {
			""
		}
		val detail = Component.translatable("realistic_tnt.geiger.hud.dose", FalloutMath.formatDose(dose)).string + " · " +
			Component.translatable("realistic_tnt.radiation.stage.$stage").string + shelter
		val lines = ArrayList<Pair<String, Int>>()
		lines.add(title to accent)
		lines.add(detail to TEXT)
		// Time to the next sickness stage at this rate.
		val next = RadiationMath.nextStageDose(dose)
		if (next != null && rate > 1.0e-3) {
			val t = RadiationMath.ticksToDose(dose, next, rate)
			if (t != null) {
				lines.add(
					Component.translatable("realistic_tnt.geiger.hud.next_stage", RadiationMath.formatTicks(t)).string to
						(if (t < 6000L) ALARM else TEXT)
				)
			}
		}
		val finder = StringBuilder()
		if (FalloutClient.cleanDir >= 0) {
			finder.append(Component.translatable("realistic_tnt.geiger.hud.clean", arrow(FalloutClient.cleanDir, player.yRot)).string)
		}
		if (FalloutClient.hotDir >= 0) {
			if (finder.isNotEmpty()) finder.append("  ")
			finder.append(Component.translatable("realistic_tnt.geiger.hud.hot", arrow(FalloutClient.hotDir, player.yRot)).string)
		}
		if (finder.isNotEmpty()) lines.add(finder.toString() to TEXT)
		val windLine = Component.translatable(
			"realistic_tnt.geiger.hud.wind",
			GeigerCounterItem.compass(FalloutClient.windHeading),
			String.format(java.util.Locale.ROOT, "%.0f", FalloutClient.windSpeed * 3.6),
			FalloutMath.formatRate(FalloutClient.peakRate),
		).string
		lines.add(windLine to TEXT_DIM)
		val pills = ArrayList<String>()
		if (FalloutClient.iodineTicks > 0) {
			pills.add(Component.translatable("realistic_tnt.geiger.hud.iodine", RadiationMath.formatTicks(FalloutClient.iodineTicks.toLong())).string)
		}
		if (FalloutClient.prussianTicks > 0) {
			pills.add(Component.translatable("realistic_tnt.geiger.hud.prussian", RadiationMath.formatTicks(FalloutClient.prussianTicks.toLong())).string)
		}
		if (pills.isNotEmpty()) lines.add(pills.joinToString("  ") to BAND[0])
		val alarmIndex = FalloutClient.heldAlarm(client)
		if (FalloutClient.alarming) {
			val blink = (System.currentTimeMillis() / 250L) % 2L == 0L
			lines.add(0, Component.translatable("realistic_tnt.geiger.hud.alarm").string to (if (blink) ALARM else 0xFF8A3030.toInt()))
		}

		val textW = lines.maxOf { font.width(it.first) }.coerceAtLeast(150)
		val padX = 7
		val padY = 5
		val dialH = 7
		val lineStep = font.lineHeight + 3
		val boxW = textW + padX * 2 + 4
		val boxH = lineStep * lines.size + padY * 2 + dialH + 4
		val x = 8
		val y = max(6, gui.guiHeight() - boxH - 8)
		gui.fill(x, y, x + boxW, y + boxH, BG)
		gui.fill(x, y, x + boxW, y + 1, BORDER)
		gui.fill(x, y + boxH - 1, x + boxW, y + boxH, BORDER)
		gui.fill(x + boxW - 1, y, x + boxW, y + boxH, BORDER)
		gui.fill(x, y, x + 3, y + boxH, if (FalloutClient.alarming) ALARM else accent)
		var ly = y + padY
		for ((text, color) in lines) {
			gui.text(font, text, x + padX + 3, ly, color, true)
			ly += lineStep
		}
		// Log dial: 0.1 µSv/h .. 10 Sv/h, one tick per decade, coloured by band, needle at the reading.
		val dx0 = x + padX + 3
		val dx1 = x + boxW - padX
		val dw = dx1 - dx0
		val dy = ly + 1
		gui.fill(dx0, dy, dx1, dy + dialH, 0xFF22262E.toInt())
		val zones = IntArray(6) { (BAND[it] and 0x00FFFFFF) or 0x90000000.toInt() }
		// Band edges in R/h: 0.1, 1, 10, 100, 1000.
		val edges = doubleArrayOf(0.0, 0.1, 1.0, 10.0, 100.0, 1000.0, 1.0e9)
		for (i in 0 until 6) {
			val a = if (i == 0) 0.0 else RadiationMath.dialFraction(edges[i])
			val b = if (i == 5) 1.0 else RadiationMath.dialFraction(edges[i + 1])
			val zx0 = dx0 + (a * dw).toInt()
			val zx1 = dx0 + (b * dw).toInt()
			if (zx1 > zx0) gui.fill(zx0, dy + dialH - 2, zx1, dy + dialH, zones[i])
		}
		for (d in 0..8) {
			val tx = dx0 + (d / 8.0 * dw).toInt().coerceAtMost(dw - 1)
			gui.fill(tx, dy, tx + 1, dy + 3, 0xFF707680.toInt())
		}
		if (alarmIndex > 0) {
			val ax = dx0 + (RadiationMath.dialFraction(RadiationMath.alarmRph(alarmIndex)) * dw).toInt().coerceIn(0, dw - 1)
			gui.fill(ax, dy - 1, ax + 1, dy + dialH + 1, ALARM)
		}
		val peakX = dx0 + (RadiationMath.dialFraction(FalloutClient.peakRate) * dw).toInt().coerceIn(0, dw - 1)
		gui.fill(peakX, dy, peakX + 1, dy + dialH, PEAK)
		val jitter = if (overload) ((System.currentTimeMillis() / 50L) % 3L - 1L).toInt() else 0
		val nx = (dx0 + (RadiationMath.dialFraction(rate) * dw).toInt() + jitter).coerceIn(dx0, dx1 - 2)
		gui.fill(nx, dy - 1, nx + 2, dy + dialH + 1, TEXT)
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
