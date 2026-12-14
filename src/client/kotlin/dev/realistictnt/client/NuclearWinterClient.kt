package dev.realistictnt.client

import dev.realistictnt.NuclearWinterPayload
import dev.realistictnt.core.NuclearWinterMath
import dev.realistictnt.core.V3
import net.minecraft.core.BlockPos
import net.minecraft.client.Minecraft
import net.minecraft.core.particles.ParticleTypes
import dev.realistictnt.ModContent
import dev.realistictnt.RealisticTnt
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance
import net.minecraft.client.resources.sounds.SimpleSoundInstance
import net.minecraft.client.resources.sounds.SoundInstance
import net.minecraft.resources.ResourceLocation
import net.minecraft.sounds.SoundEvent
import net.minecraft.sounds.SoundSource
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sqrt

/**
 * Claude M32: client side of the nuclear winter. Keeps the intensity the server reports for each
 * dimension, eases the shown value towards it, and drops ash around the camera. The darker sky itself is
 * drawn by the shockwave post pass (see `WinterParams` in shockwave.fsh).
 */
object NuclearWinterClient {
	private val reported = HashMap<String, Float>()
	private var shown: Float = 0.0f
	private var shownDimension: String? = null

	fun onSync(payload: NuclearWinterPayload) {
		if (!payload.intensity.isFinite()) return
		reported[payload.dimension] = payload.intensity.coerceIn(0.0f, 1.0f)
	}

	/** Intensity to draw for [dimension] this frame. */
	fun intensity(dimension: String): Float =
		if (dimension == shownDimension) shown else 0.0f

	fun isVisible(dimension: String): Boolean = intensity(dimension) >= NuclearWinterMath.VISIBLE

	fun onClientTick(client: Minecraft) {
		val level = client.level ?: return
		if (client.isPaused) return
		val dimension = level.dimension().location().toString()
		if (dimension != shownDimension) {
			shownDimension = dimension
			shown = reported[dimension] ?: 0.0f
		}
		val target = reported[dimension] ?: 0.0f
		// About 4 s to settle, so a sync never makes the sky jump.
		shown += (target - shown) * 0.0125f
		if (abs(target - shown) < 0.001f) shown = target

		ambience(client)
		val ash = NuclearWinterMath.ashPerTick(shown)
		if (ash <= 0) return
		val cam = CinematicClient.viewerPos() ?: client.player?.let { V3(it.x, it.eyeY, it.z) } ?: return
		val rand = level.random
		// Ash and snow blow sideways with the same wind that drifts the mushroom cloud, harder the darker it gets.
		val wind = NuclearWinterMath.windAt(level.gameTime.toDouble(), level.getRainLevel(1.0f), level.getThunderLevel(1.0f))
		val gust = 0.04 + 0.08 * shown
		for (i in 0 until ash) {
			val x = cam.x + (rand.nextDouble() - 0.5) * 36.0
			val y = cam.y + rand.nextDouble() * 16.0 - 3.0
			val z = cam.z + (rand.nextDouble() - 0.5) * 36.0
			if (!level.canSeeSky(BlockPos.containing(x, y, z))) continue
			val roll = rand.nextFloat()
			val kind = when {
				roll < 0.55f -> ModContent.SOOTY_SNOW_PARTICLE
				roll < 0.90f -> ModContent.FALLOUT_ASH_PARTICLE
				else -> ParticleTypes.ASH
			}
			level.addAlwaysVisibleParticle(kind, true, x, y, z, wind[0] * gust, -0.05 - 0.05 * shown, wind[1] * gust)
		}
	}

	private var wind: WindLoop? = null

	/** A howling wind loop that swells with the winter (muffled under a roof), and now and then a distant rumble. */
	private fun ambience(client: Minecraft) {
		val loud = shown >= NuclearWinterMath.FROST_FROM
		val playing = wind
		if (loud && (playing == null || playing.isStopped || !client.soundManager.isActive(playing))) {
			wind = WindLoop().also { client.soundManager.play(it) }
		}
		if (!loud) return
		val level = client.level ?: return
		if (flashAge < 0 && level.random.nextInt(1300) == 0) { // about once a minute (40 to 90 s apart)
			flashAge = 0
			flashTwice = level.random.nextInt(3) == 0
			flashPeak = 0.6f + 0.4f * level.random.nextFloat()
		}
		if (flashAge < 0) return
		// Light reaches you before the sound: the rumble follows the flash by 0.3 s.
		if (flashAge == 6) {
			client.soundManager.play(
				SimpleSoundInstance(
					RUMBLE_ID, SoundSource.AMBIENT, 0.25f + 0.3f * shown, 0.55f + level.random.nextFloat() * 0.1f,
					SoundInstance.createUnseededRandom(), false, 0, SoundInstance.Attenuation.NONE, 0.0, 0.0, 0.0, true,
				)
			)
		}
		flashAge++
		if (flashAge > 40) flashAge = -1
	}

	private var flashAge = -1
	private var flashTwice = false
	private var flashPeak = 0.0f

	/** Dry lightning behind the soot for the shader (WinterParams.z): a quick flash, sometimes a weaker second one. */
	fun skyFlash(): Float {
		if (flashAge < 0 || shown < NuclearWinterMath.FROST_FROM) return 0.0f
		val t = flashAge.toFloat()
		var f = exp(-t / 3.0f)
		if (flashTwice && t >= 5.0f) f = maxOf(f, 0.5f * exp(-(t - 5.0f) / 3.0f))
		return (flashPeak * f).coerceIn(0.0f, 1.0f)
	}

	private val WIND_ID = ResourceLocation.fromNamespaceAndPath(RealisticTnt.MOD_ID, "blast.wind")
	private val RUMBLE_ID = ResourceLocation.fromNamespaceAndPath(RealisticTnt.MOD_ID, "blast.rumble")

	private class WindLoop : AbstractTickableSoundInstance(
		SoundEvent.createVariableRangeEvent(WIND_ID), SoundSource.AMBIENT, SoundInstance.createUnseededRandom(),
	) {
		init {
			looping = true
			delay = 0
			relative = true
			attenuation = SoundInstance.Attenuation.NONE
			volume = 0.01f
			pitch = 0.8f
		}

		override fun tick() {
			val client = Minecraft.getInstance()
			val player = client.player
			if (client.level == null || player == null || shown < NuclearWinterMath.FROST_FROM) {
				stop()
				return
			}
			val outside = player.level().canSeeSky(BlockPos.containing(player.x, player.eyeY, player.z))
			val target = 0.9f * sqrt(shown) * (if (outside) 1.0f else 0.3f)
			volume += (target - volume) * 0.05f
			pitch = 0.8f
		}
	}

	fun clear() {
		flashAge = -1
		wind?.let { Minecraft.getInstance().soundManager.stop(it) }
		wind = null
		reported.clear()
		shown = 0.0f
		shownDimension = null
	}
}
