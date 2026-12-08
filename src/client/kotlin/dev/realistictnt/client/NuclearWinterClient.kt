package dev.realistictnt.client

import dev.realistictnt.NuclearWinterPayload
import dev.realistictnt.core.NuclearWinterMath
import dev.realistictnt.core.V3
import net.minecraft.core.BlockPos
import net.minecraft.client.Minecraft
import net.minecraft.core.particles.ParticleTypes
import kotlin.math.abs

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
		val dimension = level.dimension().identifier().toString()
		if (dimension != shownDimension) {
			shownDimension = dimension
			shown = reported[dimension] ?: 0.0f
		}
		val target = reported[dimension] ?: 0.0f
		// About 4 s to settle, so a sync never makes the sky jump.
		shown += (target - shown) * 0.0125f
		if (abs(target - shown) < 0.001f) shown = target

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
				roll < 0.45f -> ParticleTypes.SNOWFLAKE
				roll < 0.80f -> ParticleTypes.WHITE_ASH
				else -> ParticleTypes.ASH
			}
			level.addParticle(kind, x, y, z, wind[0] * gust, -0.05 - 0.05 * shown, wind[1] * gust)
		}
	}

	fun clear() {
		reported.clear()
		shown = 0.0f
		shownDimension = null
	}
}
