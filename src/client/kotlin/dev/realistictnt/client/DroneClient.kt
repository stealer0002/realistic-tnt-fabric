package dev.realistictnt.client

import com.mojang.blaze3d.platform.InputConstants
import dev.realistictnt.DroneEntity
import dev.realistictnt.DroneInput
import dev.realistictnt.DroneLink
import dev.realistictnt.ModContent
import dev.realistictnt.client.holo.HoloPanelController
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
	private var lastKeys = -1
	private var lastYaw = 0f
	private var distance = 0.0
	private var speed = 0.0
	private val pose = DoubleArray(5)

	fun init(category: KeyMapping.Category) {
		fun key(name: String, code: Int) = KeyMappingHelper.registerKeyMapping(
			KeyMapping("key.realistic_tnt.drone_$name", InputConstants.Type.KEYBOARD, code, category)
		)
		exit = key("exit", InputConstants.KEY_V)
		thermal = key("thermal", InputConstants.KEY_H)
		mark = key("mark", InputConstants.KEY_M)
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
		whiteHot = false
		ticks = 0
		markedUntil = 0
		lastKeys = -1
		signal = 1f
		while (exit.consumeClick() || thermal.consumeClick() || mark.consumeClick()) { /* stale clicks */ }
	}

	@JvmStatic fun isActive() = drone != null

	@JvmStatic fun attack() {
		val d = drone ?: return
		if (d.kamikaze) ClientPlayNetworking.send(DroneInput(d.id, DroneMath.ATTACK, yaw))
	}

	@JvmStatic fun end(notify: Boolean) {
		val entity = drone ?: return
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
	}

	@JvmStatic fun turn(dx: Double, dy: Double) {
		yaw = (yaw + dx.toFloat() * 0.15f) % 360f
		pitch = (pitch + dy.toFloat() * 0.15f).coerceIn(-90f, 90f)
	}

	@JvmStatic fun frame(t: Float): DoubleArray? {
		val d = drone ?: return null
		pose[0] = d.xo + (d.x - d.xo) * t
		pose[1] = d.yo + (d.y - d.yo) * t + 0.2
		pose[2] = d.zo + (d.z - d.zo) * t
		pose[3] = yaw.toDouble()
		pose[4] = pitch.toDouble()
		return pose
	}

	fun tick(mc: Minecraft) {
		val d = drone ?: return
		val player = mc.player
		if (player == null || !player.isAlive || d.isRemoved || d.level() !== mc.level ||
			mc.gui.screen() != null || exit.consumeClick() || CinematicClient.isActive() ||
			!player.isHolding(ModContent.DRONE_CONTROLLER)) return end(true)
		ticks++
		if (thermal.consumeClick()) whiteHot = !whiteHot
		if (mark.consumeClick()) {
			pin = d.blockX to d.blockZ
			markedUntil = ticks + 40
		}
		distance = sqrt(d.distanceToSqr(player))
		signal = DroneMath.signal(distance, range).toFloat()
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
		if (keys != lastKeys || yaw != lastYaw || ticks % 10 == 1) {
			ClientPlayNetworking.send(DroneInput(d.id, keys, yaw))
			lastKeys = keys
			lastYaw = yaw
		}
	}

	@JvmStatic fun hud(gui: GuiGraphicsExtractor) {
		val d = drone ?: return
		val font = Minecraft.getInstance().font
		val w = gui.guiWidth()
		val h = gui.guiHeight()
		val x = w / 2
		val y = h / 2
		val ink = UiPalette.TEXT
		gui.fill(0, 0, w, 20, UiPalette.HUD_BG)
		gui.fill(0, h - 32, w, h, UiPalette.HUD_BG)
		for (s in -1..1 step 2) {
			val offset = if (s < 0) -11 else 4
			gui.fill(x + offset, y, x + offset + 8, y + 1, ink)
			gui.fill(x, y + offset, x + 1, y + offset + 8, ink)
		}
		val sec = ticks / 20
		val timestamp = (sec / 60).toString().padStart(2, '0') + ":" + (sec % 60).toString().padStart(2, '0')
		gui.text(font, "REC $timestamp", 8, 6, if (ticks % 20 < 12) UiPalette.LETHAL else ink, true)
		if (d.kamikaze) gui.text(font, Component.translatable("realistic_tnt.drone.armed"), 8, 25, UiPalette.LETHAL, true)
		val heading = (yaw.roundToInt() + 540) % 360
		val compass = "$heading°"
		gui.text(font, compass, x - font.width(compass) / 2, 6, ink, true)
		gui.text(font, "${d.battery}%", w - 66, 6, if (d.battery <= 20) UiPalette.CAUTION else ink, true)
		for (i in 0..3) {
			val left = w - 30 + i * 6
			gui.fill(left, 13 - 2 * i, left + 4, 16, if (i < ceil(signal * 4)) ink else UiPalette.EDGE)
		}
		val data = Component.translatable("realistic_tnt.drone.data", d.blockY, speed.roundToInt(), distance.roundToInt())
		gui.text(font, data, 8, h - 26, ink, true)
		if (whiteHot) gui.text(font, "WHOT", w - 38, h - 26, UiPalette.CYAN, true)
		val currentPin = pin
		val hint = if (currentPin != null && ticks < markedUntil) Component.translatable("realistic_tnt.drone.marked", currentPin.first, currentPin.second)
			else Component.translatable("realistic_tnt.drone.keys", thermal.translatedKeyMessage, mark.translatedKeyMessage, exit.translatedKeyMessage)
		gui.text(font, hint, 8, h - 13, UiPalette.CYAN, true)
	}
}
