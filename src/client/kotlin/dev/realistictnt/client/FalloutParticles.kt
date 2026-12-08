package dev.realistictnt.client

import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.particle.Particle
import net.minecraft.client.particle.ParticleProvider
import net.minecraft.client.particle.SingleQuadParticle
import net.minecraft.client.particle.SpriteSet
import net.minecraft.core.particles.SimpleParticleType
import net.minecraft.util.RandomSource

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
	variant: RandomSource,
) : SingleQuadParticle(level, x, y, z, dx, dy, dz, sprites.get(variant)) {
	init {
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

	override fun getLayer(): SingleQuadParticle.Layer = SingleQuadParticle.Layer.TRANSLUCENT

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
			random: RandomSource,
		): Particle = BlackRainParticle(level, x, y, z, dx, dy, dz, sprites, random)
	}
}

/** A flake of grey fallout ash. Drifts with the wind, settles slowly, fades on the ground. */
class FalloutAshParticle(
	level: ClientLevel,
	x: Double,
	y: Double,
	z: Double,
	dx: Double,
	dy: Double,
	dz: Double,
	sprites: SpriteSet,
	variant: RandomSource,
) : SingleQuadParticle(level, x, y, z, dx, dy, dz, sprites.get(variant)) {
	private val swayPhase = random.nextFloat() * 6.283f
	/** Flakes tumble as they drift: each one spins at its own rate. */
	private val spin = (random.nextFloat() - 0.5f) * 0.12f

	init {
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
		xd = baseX + kotlin.math.sin(age * 0.15f + swayPhase) * 0.015
		zd = baseZ + kotlin.math.cos(age * 0.13f + swayPhase) * 0.015
		super.tick()
		xd = baseX
		zd = baseZ
		if (onGround) {
			alpha -= 0.05f
			if (alpha <= 0.05f) remove()
		}
	}

	override fun getLayer(): SingleQuadParticle.Layer = SingleQuadParticle.Layer.TRANSLUCENT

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
			random: RandomSource,
		): Particle = FalloutAshParticle(level, x, y, z, dx, dy, dz, sprites, random)
	}
}
