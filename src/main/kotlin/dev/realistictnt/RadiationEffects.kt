package dev.realistictnt

import net.minecraft.core.Holder
import net.minecraft.core.Registry
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.core.registries.Registries
import net.minecraft.resources.ResourceLocation
import net.minecraft.resources.ResourceKey
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.damagesource.DamageSource
import net.minecraft.world.damagesource.DamageType
import net.minecraft.world.effect.MobEffect
import net.minecraft.world.effect.MobEffectCategory
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.ai.attributes.AttributeModifier
import net.minecraft.world.entity.ai.attributes.Attributes
import net.minecraft.world.entity.player.Player

/**
 * Acute radiation syndrome as the mod's own status effect. Level I to V follow the dose stages of
 * [dev.realistictnt.core.FalloutMath.sicknessStage]:
 *  - I   (0.4 Sv+) nausea waves, a little extra hunger
 *  - II  (1 Sv+)   fatigue: weaker, slower, burns food fast
 *  - III (2 Sv+)   bone marrow failing: radiation damage now and then
 *  - IV  (4 Sv+)   marrow collapse, around the LD50 (~3.5-4 Gy untreated): frequent radiation damage
 *  - V   (8 Sv+)   gut failing too (GI syndrome from ~6-10 Gy, LD100 ~10 Gy): steady damage, the body gives out
 * Milk clears the icon but not the dose: the server puts it back while the dose stays high.
 */
class RadiationSicknessEffect : MobEffect(MobEffectCategory.HARMFUL, COLOR) {
	override fun shouldApplyEffectTickThisTick(duration: Int, amplifier: Int): Boolean = duration % 20 == 0

	override fun applyEffectTick(entity: LivingEntity, amplifier: Int): Boolean {
		val level = entity.level() as? ServerLevel ?: return true
		val stage = amplifier + 1
		if (entity is Player) {
			entity.causeFoodExhaustion(0.4f * stage)
		}
		val rng = entity.random
		val hit = when (stage) {
			1, 2 -> false
			3 -> rng.nextInt(12) == 0
			4 -> rng.nextInt(4) == 0
			else -> true
		}
		if (hit) {
			entity.hurt(RadiationEffects.damage(level), if (stage >= 5) 2.0f else 1.0f)
		}
		return true
	}

	companion object {
		/** Sickly yellow-green: the colour of the effect icon border and of its particles. */
		const val COLOR: Int = 0x9BE12B
	}
}

object RadiationEffects {
	val DAMAGE_KEY: ResourceKey<DamageType> =
		ResourceKey.create(Registries.DAMAGE_TYPE, ResourceLocation.fromNamespaceAndPath(RealisticTnt.MOD_ID, "radiation"))

	val RADIATION_SICKNESS: Holder<MobEffect> = Registry.registerForHolder(
		BuiltInRegistries.MOB_EFFECT,
		ResourceLocation.fromNamespaceAndPath(RealisticTnt.MOD_ID, "radiation_sickness"),
		RadiationSicknessEffect()
			.addAttributeModifier(
				Attributes.MOVEMENT_SPEED,
				ResourceLocation.fromNamespaceAndPath(RealisticTnt.MOD_ID, "effect.radiation_sickness.speed"),
				-0.05,
				AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL,
			)
			.addAttributeModifier(
				Attributes.ATTACK_DAMAGE,
				ResourceLocation.fromNamespaceAndPath(RealisticTnt.MOD_ID, "effect.radiation_sickness.attack"),
				-0.08,
				AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL,
			),
	)

	fun damage(level: ServerLevel): DamageSource =
		DamageSource(level.registryAccess().lookupOrThrow(Registries.DAMAGE_TYPE).getOrThrow(DAMAGE_KEY))

	fun init() {
		// Triggers static registration.
	}
}
