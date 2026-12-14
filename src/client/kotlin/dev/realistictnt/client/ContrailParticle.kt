package dev.realistictnt.client

import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.particle.Particle
import net.minecraft.client.particle.ParticleProvider
import net.minecraft.client.particle.ParticleRenderType
import net.minecraft.client.particle.SpriteSet
import net.minecraft.client.particle.TextureSheetParticle
import net.minecraft.core.particles.SimpleParticleType

/**
 * A condensation-trail puff. Each puff is laid where an engine or wingtip was, grows slowly,
 * fades out over its last third and drifts very slightly, so a run of them reads as one long
 * white trail that stays in the sky behind the plane.
 */
class ContrailParticle(
	level: ClientLevel,
	x: Double,
	y: Double,
	z: Double,
	dx: Double,
	dy: Double,
	dz: Double,
	sprites: SpriteSet,
) : TextureSheetParticle(level, x, y, z, dx, dy, dz) {

	init {
		pickSprite(sprites)
		lifetime = LIFETIME_TICKS + random.nextInt(LIFETIME_JITTER_TICKS)
		quadSize = START_SIZE
		alpha = PEAK_ALPHA
		hasPhysics = false
		gravity = 0.0f
		friction = 1.0f
		xd = dx
		yd = dy
		zd = dz
	}

	override fun tick() {
		super.tick()
		val t = age.toFloat() / lifetime.toFloat()
		quadSize = START_SIZE + (END_SIZE - START_SIZE) * t
		alpha = if (t < FADE_OUT_START) {
			PEAK_ALPHA
		} else {
			PEAK_ALPHA * (1.0f - (t - FADE_OUT_START) / (1.0f - FADE_OUT_START)).coerceIn(0.0f, 1.0f)
		}
	}

	override fun getRenderType(): ParticleRenderType = ParticleRenderType.PARTICLE_SHEET_TRANSLUCENT

	class Provider(private val sprites: SpriteSet) : ParticleProvider<SimpleParticleType> {
		override fun createParticle(
			type: SimpleParticleType,
			level: ClientLevel,
			x: Double,
			y: Double,
			z: Double,
			dx: Double,
			dy: Double,
			dz: Double,
		): Particle = ContrailParticle(level, x, y, z, dx, dy, dz, sprites)
	}

	companion object {
		const val LIFETIME_TICKS: Int = 260
		const val LIFETIME_JITTER_TICKS: Int = 40
		const val START_SIZE: Float = 2.6f
		const val END_SIZE: Float = 9.0f
		const val PEAK_ALPHA: Float = 0.85f
		const val FADE_OUT_START: Float = 0.66f
	}
}
