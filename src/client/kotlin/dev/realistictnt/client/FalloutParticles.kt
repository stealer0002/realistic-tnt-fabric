package dev.realistictnt.client

import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.particle.Particle
import net.minecraft.client.particle.ParticleProvider
import net.minecraft.client.particle.ParticleRenderType
import net.minecraft.client.particle.SpriteSet
import net.minecraft.client.particle.TextureSheetParticle
import net.minecraft.core.particles.SimpleParticleType
import kotlin.math.cos
import kotlin.math.sin

/** A dark streak of black rain. Falls fast, dies where it lands. */
class BlackRainParticle(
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
		lifetime = 40
		quadSize = 0.28f
		alpha = 0.85f
		hasPhysics = true
		gravity = 0.0f
		friction = 1.0f
		xd = dx
		yd = dy
		zd = dz
	}

	override fun tick() {
		super.tick()
		if (onGround) remove()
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
		): Particle = BlackRainParticle(level, x, y, z, dx, dy, dz, sprites)
	}
}

/** A flake of grey fallout ash or sooty snow. Drifts with the wind, settles slowly, fades on the ground. */
class FalloutAshParticle(
	level: ClientLevel,
	x: Double,
	y: Double,
	z: Double,
	dx: Double,
	dy: Double,
	dz: Double,
	sprites: SpriteSet,
) : TextureSheetParticle(level, x, y, z, dx, dy, dz) {
	private val swayPhase = random.nextFloat() * 6.283f
	/** Flakes tumble as they drift: each one spins at its own rate. */
	private val spin = (random.nextFloat() - 0.5f) * 0.12f

	init {
		pickSprite(sprites)
		lifetime = 200 + random.nextInt(80)
		quadSize = 0.06f + random.nextFloat() * 0.05f
		alpha = 0.9f
		roll = random.nextFloat() * 6.283f
		oRoll = roll
		hasPhysics = true
		gravity = 0.0f
		friction = 1.0f
		xd = dx
		yd = dy
		zd = dz
	}

	override fun tick() {
		oRoll = roll
		if (!onGround) roll += spin
		val baseX = xd
		val baseZ = zd
		xd = baseX + sin(age * 0.15f + swayPhase) * 0.015
		zd = baseZ + cos(age * 0.13f + swayPhase) * 0.015
		super.tick()
		xd = baseX
		zd = baseZ
		if (onGround) {
			alpha -= 0.05f
			if (alpha <= 0.05f) remove()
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
		): Particle = FalloutAshParticle(level, x, y, z, dx, dy, dz, sprites)
	}
}
