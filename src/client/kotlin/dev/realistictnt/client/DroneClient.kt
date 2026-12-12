package dev.realistictnt.client

import com.mojang.blaze3d.platform.InputConstants
import dev.realistictnt.DroneEntity
import dev.realistictnt.DroneInput
import dev.realistictnt.DroneLink
import dev.realistictnt.DroneMark
import dev.realistictnt.ModContent
import dev.realistictnt.client.holo.HoloPanelController
import dev.realistictnt.core.BlastConfig
import dev.realistictnt.core.DroneKind
import dev.realistictnt.core.DroneMath
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking
import net.minecraft.client.KeyMapping
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.network.chat.Component
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.math.sqrt

object DroneClient {
	private lateinit var exit: KeyMapping
	private lateinit var thermal: KeyMapping
	private lateinit var photo: KeyMapping
	private lateinit var deliver: KeyMapping
	private lateinit var share: KeyMapping
	private lateinit var video: KeyMapping
	var palette = 0
		private set
	private var savedPalette = 0
	private var smoothYaw = 0f
	private var smoothPitch = 0f
	private lateinit var mark: KeyMapping
	var drone: DroneEntity? = null
		private set
	var pin: Pair<Int, Int>? = null
		private set
	var whiteHot = false
		private set
	var signal = 1f
		private set
	private var range = 0
	private var yaw = 0f
	private var pitch = 0f
	private var ticks = 0
	private var markedUntil = 0
	private var nextPhoto = 0
	private var reading = ""
	private var lastKeys = -1
	private var lastYaw = 0f
	private var lastPitch = 0f
	private var distance = 0.0
	private var speed = 0.0
	private val pose = DoubleArray(5)

	fun init(category: KeyMapping.Category) {
		fun key(name: String, code: Int) = KeyMappingHelper.registerKeyMapping(
			KeyMapping("key.realistic_tnt.drone_$name", InputConstants.Type.KEYBOARD, code, category)
		)
		exit = key("exit", InputConstants.KEY_V)
		thermal = key("thermal", InputConstants.KEY_H)
		video = key("video", InputConstants.KEY_B)
		mark = key("mark", InputConstants.KEY_M)
		deliver = key("deliver", InputConstants.KEY_G)
		share = key("share", InputConstants.KEY_J)
		photo = key("photo", InputConstants.KEY_N)
		ClientPlayNetworking.registerGlobalReceiver(DroneMark.TYPE) { mark, ctx ->
			ctx.client().execute {
				DroneLog.add(mark.x, mark.z, mark.color, mark.label)
				ctx.client().player?.sendOverlayMessage(Component.literal("${mark.label} · ${mark.x}, ${mark.z}"))
			}
		}
		ClientPlayNetworking.registerGlobalReceiver(DroneLink.TYPE) { link, context ->
			context.client().execute {
				if (link.range > 0) start(context.client(), link)
				else if (drone?.id == link.id) end(false)
			}
		}
	}

	private fun start(mc: Minecraft, link: DroneLink) {
		val entity = mc.level?.getEntity(link.id) as? DroneEntity
		if (entity == null || CinematicClient.isActive()) {
			ClientPlayNetworking.send(DroneInput(link.id, DroneMath.RELEASE, 0f))
			return
		}
		HoloPanelController.close()
		drone = entity
		range = link.range
		yaw = entity.yRot
		pitch = 0f
		smoothYaw = yaw
		smoothPitch = pitch
		palette = if (entity.kind == DroneKind.CINEMA) 6 else BlastConfig.get().dronePalette
		savedPalette = if (palette == 1) 0 else palette
		whiteHot = palette == 1
		ticks = 0
		nextPhoto = 0
		reading = ""
		markedUntil = 0
		lastKeys = -1
		signal = 1f
		while (deliver.consumeClick() || photo.consumeClick() || share.consumeClick() || video.consumeClick() || exit.consumeClick() || thermal.consumeClick() || mark.consumeClick()) { /* stale clicks */ }
	}

	@JvmStatic fun isActive() = drone != null

	@JvmStatic fun attack() {
		val d = drone ?: return
		if (d.kamikaze) ClientPlayNetworking.send(DroneInput(d.id, DroneMath.ATTACK, yaw))
	}

	@JvmStatic fun end(notify: Boolean) {
		val entity = drone ?: return
		if (!notify && !entity.isRemoved) DroneLog.add(entity.blockX, entity.blockZ, 0xFF6530,
			Component.translatable("realistic_tnt.drone.lost").string)
		drone = null
		whiteHot = false
		// A held flight or attack key must not carry over to the body on a sudden link loss.
		KeyMapping.releaseAll()
		if (notify && ClientPlayNetworking.canSend(DroneInput.TYPE)) {
			ClientPlayNetworking.send(DroneInput(entity.id, DroneMath.RELEASE, yaw))
		}
	}

	fun reset() {
		end(false)
		pin = null
		DroneLog.clear()
	}

	@JvmStatic fun turn(dx: Double, dy: Double) {
		val sensitivity = BlastConfig.get().droneSensitivity * 0.0015f
		yaw = (yaw + dx.toFloat() * sensitivity) % 360f
		pitch = (pitch + dy.toFloat() * sensitivity).coerceIn(-90f, 90f)
	}

	@JvmStatic fun frame(t: Float): DoubleArray? {
		val d = drone ?: return null
		pose[0] = d.xo + (d.x - d.xo) * t
		pose[1] = d.yo + (d.y - d.yo) * t + 0.2
		pose[2] = d.zo + (d.z - d.zo) * t
		val filter = damping(d)
		pose[3] = (if (filter == 0f) yaw else smoothYaw).toDouble()
		pose[4] = (if (filter == 0f) pitch else smoothPitch).toDouble()
		return pose
	}

	private fun damping(d: DroneEntity) =
		maxOf(if (d.kind == DroneKind.CINEMA) 0.65f else 0f, BlastConfig.get().droneDamping / 100f)

	fun tick(mc: Minecraft) {
		val d = drone ?: return
		val player = mc.player
		if (player == null || !player.isAlive || d.isRemoved || d.level() !== mc.level ||
			mc.gui.screen() != null || exit.consumeClick() || CinematicClient.isActive() ||
			!player.isHolding(ModContent.DRONE_CONTROLLER)) return end(true)
		ticks++
		val follow = 1f - damping(d)
		smoothYaw = (smoothYaw + net.minecraft.util.Mth.wrapDegrees(yaw - smoothYaw) * follow) % 360f
		smoothPitch += (pitch - smoothPitch) * follow
		if (video.consumeClick()) palette = (palette + 1) % 7
		if (thermal.consumeClick()) {
			if (palette == 1) palette = savedPalette else {
				savedPalette = palette
				palette = 1
			}
		}
		whiteHot = palette == 1
		if (ticks % 10 == 1) reading = instrument(d)
		DroneLog.trace(d, ticks, reading)
		if (photo.consumeClick() && ticks >= nextPhoto) {
			nextPhoto = ticks + 20
			DroneLog.capture(mc, d)
		}
		if (deliver.consumeClick() && d.carrier) ClientPlayNetworking.send(DroneInput(d.id, DroneMath.DELIVER, yaw))
		val sharing = share.consumeClick()
		if (mark.consumeClick() || sharing) {
			if (sharing) ClientPlayNetworking.send(DroneInput(d.id, DroneMath.SHARE, yaw))
			val name = d.customName ?: Component.translatable("item.realistic_tnt.${d.kind.id}")
			DroneLog.add(d.blockX, d.blockZ, if (d.paint == 0) d.kind.paint else d.paint, name.string)
			pin = d.blockX to d.blockZ
			markedUntil = ticks + 40
		}
		distance = sqrt(d.distanceToSqr(player))
		signal = DroneMath.signal(distance, range).toFloat()
		DroneEffects.radio(d.battery, signal, ticks)
		speed = sqrt(d.distanceToSqr(d.xo, d.yo, d.zo)) * 20.0
		// Coalesce look changes, send a heartbeat even when hovering.
		if (ticks % 2 == 0) return
		val options = mc.options
		var keys = 0
		if (options.keyUp.isDown) keys = keys or DroneMath.FORWARD
		if (options.keyDown.isDown) keys = keys or DroneMath.BACK
		if (options.keyLeft.isDown) keys = keys or DroneMath.LEFT
		if (options.keyRight.isDown) keys = keys or DroneMath.RIGHT
		if (options.keyJump.isDown) keys = keys or DroneMath.UP
		if (options.keyShift.isDown) keys = keys or DroneMath.DOWN
		if (keys != lastKeys || yaw != lastYaw || pitch != lastPitch || ticks % 10 == 1) {
			ClientPlayNetworking.send(DroneInput(d.id, keys, yaw, pitch))
			lastKeys = keys
			lastYaw = yaw
			lastPitch = pitch
		}
	}

	private fun instrument(d: DroneEntity): String {
		val world = d.level()
		val pos = d.blockPosition()
		return when (d.kind) {
			DroneKind.ENVIRONMENT -> {
				val temp = world.getBiome(pos).value().baseTemperature
				val rate = dev.realistictnt.core.FalloutMath.formatRate(d.fallout.toDouble())
				Component.translatable("realistic_tnt.drone.environment", rate, d.ash, temp).string
			}
			DroneKind.INDUSTRIAL -> {
				val probe = pos.mutable()
				for (i in 1..8) {
					probe.move(net.minecraft.core.Direction.DOWN)
					val state = world.getBlockState(probe)
					if (!state.isAir) return Component.translatable("realistic_tnt.drone.inspect",
						state.block.name, i, world.getBestOwnOrNeighbourSignal(probe)).string
				}
				"—"
			}
			DroneKind.RACING -> Component.translatable("realistic_tnt.drone.gate${d.gate}").string
			DroneKind.CARGO, DroneKind.RESCUE -> {
				val parcel = if (d.load.isEmpty) "—" else "${d.load.count} × ${d.load.hoverName.string}"
				val hint = "${deliver.translatedKeyMessage.string} · $parcel"
				if (d.kind == DroneKind.CARGO) return hint
				val pilot = Minecraft.getInstance().player ?: return hint
				val ally = world.players().filter { it !== pilot && it.isAlive && !it.isSpectator &&
					pilot.isAlliedTo(it) && !it.isInvisibleTo(pilot) }.minByOrNull { it.distanceToSqr(d) } ?: return hint
				"$hint · ${ally.scoreboardName}  ${ally.distanceTo(d).roundToInt()} m  X ${ally.blockX} Z ${ally.blockZ}"
			}
			DroneKind.CARTOGRAPHER -> "X ${d.blockX}   Y ${d.blockY}   Z ${d.blockZ}"
			else -> ""
		}
	}

	@JvmStatic fun fov(): Float = BlastConfig.get().droneFov.toFloat()

	@JvmStatic fun hud(gui: GuiGraphicsExtractor) {
		val d = drone ?: return
		val cfg = BlastConfig.get()
		val font = Minecraft.getInstance().font
		if (palette == 6) {
			if (d.kamikaze) gui.text(font, Component.translatable("realistic_tnt.drone.armed"), 8, 8, UiPalette.LETHAL, true)
			return
		}
		val scale = minOf(cfg.droneScale / 100f, gui.guiWidth() / 320f, gui.guiHeight() / 180f)
		val w = (gui.guiWidth() / scale).toInt()
		val h = (gui.guiHeight() / scale).toInt()
		val m = cfg.droneMargin.coerceAtMost((w - 300) / 2)
		val x = w / 2
		val y = h / 2
		val ink = when (cfg.droneInk) {
			1 -> 0xFFB2FF77.toInt()
			2 -> UiPalette.CAUTION
			3 -> UiPalette.CYAN
			else -> UiPalette.TEXT
		}
		val bg = (UiPalette.HUD_BG and 0xFFFFFF) or ((cfg.droneOpacity * 255 / 100) shl 24)
		gui.pose().pushMatrix()
		gui.pose().scale(scale)
		gui.fill(m, m, w - m, m + 21, bg)
		gui.fill(m, h - m - 32, w - m, h - m, bg)
		gui.fill(x - 11, y, x - 3, y + 1, ink)
		gui.fill(x + 4, y, x + 12, y + 1, ink)
		gui.fill(x, y - 11, x + 1, y - 3, ink)
		gui.fill(x, y + 4, x + 1, y + 12, ink)
		if (cfg.droneHorizon) {
			val horizon = y - (pose[4] * 0.75).roundToInt().coerceIn(-y / 3, y / 3)
			gui.fill(x - 50, horizon, x - 21, horizon + 1, ink)
			gui.fill(x + 21, horizon, x + 50, horizon + 1, ink)
		}
		val heading = (pose[3].roundToInt() + 540) % 360
		for (i in -4..4) {
			val angle = (heading / 10 + i) * 10
			val at = x + angle - heading
			gui.fill(at, m + 15, at + 1, m + if (angle % 30 == 0) 21 else 18, ink)
		}
		val compass = "$heading°"
		gui.text(font, compass, x - font.width(compass) / 2, m + 4, ink, true)
		val sec = ticks / 20
		val rec = "REC ${sec / 60}:${(sec % 60).toString().padStart(2, '0')}"
		gui.text(font, rec, m + 6, m + 6, if (ticks % 20 < 12) UiPalette.LETHAL else ink, true)
		val low = d.battery <= 20
		gui.text(font, "${d.battery}%", w - m - 66, m + 6, if (low) UiPalette.CAUTION else ink, true)
		for (i in 0..3) {
			val left = w - m - 30 + i * 6
			gui.fill(left, m + 13 - 2 * i, left + 4, m + 16, if (i < ceil(signal * 4)) ink else UiPalette.EDGE)
		}
		val name = d.customName ?: Component.translatable("item.realistic_tnt.${d.kind.id}")
		gui.text(font, font.plainSubstrByWidth(name.string, x - m - 8), m + 6, m + 26, ink, true)
		if (d.kamikaze) gui.text(font, Component.translatable("realistic_tnt.drone.armed"), m + 6, m + 38, UiPalette.LETHAL, true)
		if (low) gui.text(font, Component.translatable("realistic_tnt.drone.low"), w - m - 96, m + 38, UiPalette.CAUTION, true)
		if (cfg.droneTelemetry) {
			if (reading.isNotEmpty()) gui.text(font, font.plainSubstrByWidth(reading, w - 2 * m - 12),
				m + 6, h - m - 45, UiPalette.CYAN, true)
			val data = Component.translatable("realistic_tnt.drone.data", d.blockY, speed.roundToInt(), distance.roundToInt())
			gui.text(font, data, m + 6, h - m - 26, ink, true)
			val vertical = ((d.y - d.yo) * 20).roundToInt()
			gui.text(font, "V $vertical  ${d.seconds}s", w - m - 88, h - m - 26, ink, true)
			gui.text(font, "W ${d.windSpeed} m/s", w - m - 74, m + 26, ink, true)
		}
		val currentPin = pin
		val hint = if (currentPin != null && ticks < markedUntil) Component.translatable("realistic_tnt.drone.marked", currentPin.first, currentPin.second)
			else if (cfg.droneHints && ticks / 90 % 2 == 1) Component.translatable("realistic_tnt.drone.extra_keys",
				video.translatedKeyMessage, photo.translatedKeyMessage, share.translatedKeyMessage)
			else if (cfg.droneHints) Component.translatable("realistic_tnt.drone.keys", thermal.translatedKeyMessage, mark.translatedKeyMessage, exit.translatedKeyMessage)
			else null
		if (hint != null) gui.text(font, font.plainSubstrByWidth(hint.string, w - 2 * m - 80), m + 6, h - m - 13, UiPalette.CYAN, true)
		val mode = Component.translatable("realistic_tnt.config.drone_palette.$palette").string
		gui.text(font, mode, w - m - 6 - font.width(mode), h - m - 13, UiPalette.CYAN, true)
		gui.pose().popMatrix()
	}
}
