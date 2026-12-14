package dev.realistictnt

import dev.realistictnt.core.BlastConfig
import dev.realistictnt.core.FalloutMath
import dev.realistictnt.core.RadiationMath
import dev.realistictnt.core.Wind
import dev.realistictnt.core.WindMath
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking
import net.minecraft.core.BlockPos
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.effect.MobEffectInstance
import net.minecraft.world.effect.MobEffects
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.network.chat.Component
import net.minecraft.resources.ResourceLocation
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.world.entity.Mob
import net.minecraft.world.entity.ai.attributes.AttributeModifier
import net.minecraft.world.entity.ai.attributes.Attributes
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.player.Player
import net.minecraft.world.entity.decoration.ArmorStand
import dev.realistictnt.core.FalloutField
import net.minecraft.world.level.levelgen.Heightmap

/**
 * Radioactive fallout on the server: starts a plume when a nuclear device goes off, lets the wind carry
 * it (see [dev.realistictnt.core.FalloutField]), doses the players standing in it, and tells each client
 * what its Geiger counter, the black rain and the notebook map need to show.
 */
object FalloutEngine {
	/** Status packets go out this often (ticks). */
	private const val STATUS_TICKS = 10

	/** Exposure is integrated this often (ticks). */
	private const val DOSE_TICKS = 20

	/** Decayed chunks are dropped this often (ticks). */
	private const val PRUNE_TICKS = 1200

	/** Biggest map answer, in chunks (keeps the packet well under the vanilla limit). */
	private const val MAP_LIMIT = 8000

	/** Farthest a map request may reach, in blocks. */
	const val MAP_MAX_RADIUS = 4500.0

	fun wind(level: ServerLevel): Wind = WindMath.at(level.seed, level.gameTime, level.isRaining)

	/**
	 * A nuclear device went off at [center] with [yieldTnt] kg of TNT equivalent. Starts its fallout
	 * plume; how dirty it is depends on how close to the ground it burst.
	 */
	fun onNuclearBlast(level: ServerLevel, center: DoubleArray, yieldTnt: Float) {
		if (!BlastConfig.get().fallout) return
		val bx = kotlin.math.floor(center[0]).toInt()
		val bz = kotlin.math.floor(center[2]).toInt()
		val surface = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, bx, bz).toDouble()
		val hob = center[1] - surface
		val megatons = FalloutMath.megatonsOf(yieldTnt)
		val data = FalloutData.get(level)
		val event = FalloutMath.detonate(
			data.field.nextId++, center[0], center[2], level.gameTime, megatons, FalloutMath.groundFactor(hob),
		)
		data.field.add(event)
		data.markChanged()
		WorldOps.debug { "fallout: ${"%.2f".format(megatons)} Mt hob=${"%.0f".format(hob)} ground=${FalloutMath.groundFactor(hob)}" }
	}

	fun onLevelTick(level: ServerLevel) {
		val players = level.players()
		// Fallout switched off in the config: old plumes stay saved but stop moving and dosing.
		val data = if (!BlastConfig.get().fallout || FalloutData.get(level).field.isEmpty()) null else FalloutData.get(level)
		val now = level.gameTime
		if (data != null) {
			val field = data.field
			if (field.tick(now, wind(level))) data.markChanged()
			if (now % PRUNE_TICKS == 0L && field.prune(now)) data.markChanged()
		}
		if (players.isEmpty()) return
		val doseTick = now % DOSE_TICKS == 0L
		val statusTick = now % STATUS_TICKS == 0L
		if (!doseTick && !statusTick) return
		val sickness = BlastConfig.get().radiationSickness
		if (doseTick && sickness && data != null) exposeMobs(level, data.field, now)
		for (player in players) {
			val holdsGeiger = holdsGeiger(player)
			if (data == null && !holdsGeiger) {
				if (doseTick) repair(player)
				continue
			}
			val outdoor = data?.field?.rateAt(player.x, player.z, now) ?: 0.0
			val rate = outdoor * shielding(level, player)
			if (doseTick) {
				val age = data?.field?.youngestAge(now) ?: Long.MAX_VALUE
				expose(player, rate * RadiationMath.iodineFactor(iodineActive(player, now), age), sickness)
			}
			if (statusTick) {
				val (rain, ash) = data?.field?.precipitationAt(player.x, player.z) ?: (0.0 to 0.0)
				val w = wind(level)
				var clean = -1
				var hot = -1
				if (holdsGeiger && data != null && outdoor > 0.0) {
					val samples = DoubleArray(8) { i ->
						val (dx, dz) = RadiationMath.offset(i, RadiationMath.PROBE_DISTANCE)
						data.field.rateAt(player.x + dx, player.z + dz, now)
					}
					val dirs = RadiationMath.directions(outdoor, samples)
					clean = dirs.first
					hot = dirs.second
				}
				ServerPlayNetworking.send(
					player,
					FalloutStatusPayload(
						rate.toFloat(),
						outdoor.toFloat(),
						dose(player).toFloat(),
						rain.toFloat(),
						ash.toFloat(),
						w.headingDeg().toFloat(),
						w.speed.toFloat(),
						clean,
						hot,
						ticksLeft(player.getAttached(ModAttachments.IODINE_UNTIL), now),
						ticksLeft(player.getAttached(ModAttachments.PRUSSIAN_UNTIL), now),
					),
				)
			}
		}
	}

	private fun ticksLeft(until: Long?, now: Long): Int =
		if (until == null || until <= now) 0 else (until - now).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()

	fun iodineActive(player: ServerPlayer, now: Long): Boolean = (player.getAttached(ModAttachments.IODINE_UNTIL) ?: 0L) > now

	fun prussianActive(player: ServerPlayer, now: Long): Boolean = (player.getAttached(ModAttachments.PRUSSIAN_UNTIL) ?: 0L) > now

	private fun repairPerDoseTick(player: ServerPlayer): Double =
		FalloutMath.REPAIR_SV_PER_TICK * DOSE_TICKS * RadiationMath.repairFactor(prussianActive(player, player.level().gameTime))

	/** Takes a pill: [attachment] runs until now + [ticks] (a second pill only tops it up, it does not stack). */
	fun takePill(player: ServerPlayer, attachment: net.fabricmc.fabric.api.attachment.v1.AttachmentType<Long>, ticks: Long) {
		player.setAttached(attachment, player.level().gameTime + ticks)
	}

	private fun holdsGeiger(player: ServerPlayer): Boolean =
		player.mainHandItem.`is`(ModContent.GEIGER_COUNTER) || player.offhandItem.`is`(ModContent.GEIGER_COUNTER)

	private fun shielding(level: ServerLevel, entity: Entity): Double {
		val pos = BlockPos.containing(entity.x, entity.eyeY, entity.z)
		val surface = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, pos.x, pos.z)
		return FalloutMath.shielding(entity.y, surface, level.canSeeSky(pos))
	}

	/** Below this outdoor rate (R/h) a clean mob is skipped without any lookup beyond the rate. */
	private const val MOB_MIN_RATE = 0.01

	/**
	 * Every mob soaks up dose like players (same stages, same shelter factors) and gets the same Radiation
	 * Sickness, so herds in the plume sicken and die. Undead included: nothing escapes. A mob that lives
	 * through a heavy dose may mutate instead (see [mutate]).
	 */
	private fun exposeMobs(level: ServerLevel, field: FalloutField, now: Long) {
		for (e in level.getAllEntities()) {
			// Armor stands are LivingEntity too: the sickness would break them and mutation would rename them.
			if (e !is LivingEntity || e is Player || e is ArmorStand || !e.isAlive) continue
			val outdoor = field.rateAt(e.x, e.z, now)
			val old = e.getAttached(ModAttachments.RADIATION_DOSE) ?: 0.0
			if (outdoor < MOB_MIN_RATE && old <= 0.0) continue
			val rate = outdoor * shielding(level, e)
			val d = (old + FalloutMath.doseOver(rate, DOSE_TICKS) - FalloutMath.REPAIR_SV_PER_TICK * DOSE_TICKS).coerceAtLeast(0.0)
			if (d <= 0.0) e.removeAttached(ModAttachments.RADIATION_DOSE) else e.setAttached(ModAttachments.RADIATION_DOSE, d)
			val stage = FalloutMath.sicknessStage(d)
			if (isMutant(e)) continue
			if (stage in 2..4 && e.random.nextInt(MUTATION_ODDS) == 0) {
				mutate(e)
				continue
			}
			if (stage > 0) e.addEffect(MobEffectInstance(RadiationEffects.RADIATION_SICKNESS, 100, stage - 1, false, true, false))
		}
	}

	/** One roll per second at 1 to 8 Sv: about one mob in four that lingers there for 5 minutes mutates. */
	private const val MUTATION_ODDS = 1000

	private val MUTANT_ID = ResourceLocation.fromNamespaceAndPath(RealisticTnt.MOD_ID, "mutant")

	private fun isMutant(e: LivingEntity): Boolean = e.getAttribute(Attributes.MAX_HEALTH)?.hasModifier(MUTANT_ID) == true

	/**
	 * Radiation mutant: grows up to 1.8x, double health, hits harder, moves faster, glows sickly green
	 * in its name, never despawns, and has adapted, so the sickness no longer touches it.
	 */
	private fun mutate(e: LivingEntity) {
		val r = e.random
		fun boost(attr: net.minecraft.core.Holder<net.minecraft.world.entity.ai.attributes.Attribute>, amount: Double) {
			val inst = e.getAttribute(attr) ?: return
			if (!inst.hasModifier(MUTANT_ID)) {
				inst.addPermanentModifier(AttributeModifier(MUTANT_ID, amount, AttributeModifier.Operation.ADD_MULTIPLIED_BASE))
			}
		}
		boost(Attributes.MAX_HEALTH, 1.0)
		boost(Attributes.SCALE, 0.3 + r.nextDouble() * 0.5)
		boost(Attributes.ATTACK_DAMAGE, 0.5 + r.nextDouble() * 0.5)
		boost(Attributes.MOVEMENT_SPEED, 0.1 + r.nextDouble() * 0.15)
		e.removeEffect(RadiationEffects.RADIATION_SICKNESS)
		e.health = e.maxHealth
		// A name tag stays: only nameless mobs get the green "Mutated" name.
		if (!e.hasCustomName()) e.customName = Component.translatable("realistic_tnt.mutant", e.type.description).withStyle { it.withColor(0x9BE12B) }
		if (e is Mob) e.setPersistenceRequired()
		val level = e.level() as ServerLevel
		val w = e.bbWidth.toDouble()
		val h = e.bbHeight.toDouble()
		level.sendParticles(ParticleTypes.HAPPY_VILLAGER, e.x, e.y + h / 2, e.z, 40, w, h / 2, w, 0.1)
		level.playSound(null, e.x, e.y, e.z, SoundEvents.ZOMBIE_VILLAGER_CURE, SoundSource.HOSTILE, 1.0f, 0.5f)
	}

	fun dose(player: ServerPlayer): Double = player.getAttached(ModAttachments.RADIATION_DOSE) ?: 0.0

	private fun setDose(player: ServerPlayer, sv: Double) {
		if (sv <= 0.0) {
			if (player.getAttached(ModAttachments.RADIATION_DOSE) != null) player.removeAttached(ModAttachments.RADIATION_DOSE)
		} else {
			player.setAttached(ModAttachments.RADIATION_DOSE, sv)
		}
	}

	private fun repair(player: ServerPlayer) {
		val d = dose(player)
		if (d > 0.0) setDose(player, d - repairPerDoseTick(player))
	}

	private fun expose(player: ServerPlayer, rate: Double, sickness: Boolean) {
		if (player.isCreative || player.isSpectator) {
			repair(player)
			return
		}
		val gained = FalloutMath.doseOver(rate, DOSE_TICKS)
		val d = (dose(player) + gained - repairPerDoseTick(player)).coerceAtLeast(0.0)
		setDose(player, d)
		if (gained > 0.0) DosimeterItem.record(player, gained)
		if (sickness) applySickness(player, d)
	}

	/**
	 * Acute radiation syndrome by stage, as the mod's own [RadiationEffects.RADIATION_SICKNESS] (level I to V)
	 * plus waves of vanilla nausea for the vomiting. Refreshed every second while the dose stays high.
	 */
	private fun applySickness(player: ServerPlayer, doseSv: Double) {
		val stage = FalloutMath.sicknessStage(doseSv)
		if (stage <= 0) return
		player.addEffect(MobEffectInstance(RadiationEffects.RADIATION_SICKNESS, 100, stage - 1, false, true, true))
		if (player.random.nextInt(if (stage >= 3) 8 else 25) == 0) {
			player.addEffect(MobEffectInstance(MobEffects.CONFUSION, 140, 0, false, false, false))
		}
	}

	/** Answers a notebook map request: the hot chunks around ([x], [z]) and the puffs still in the air. */
	fun sendMap(player: ServerPlayer, x: Double, z: Double, radius: Double) {
		val level = player.serverLevel()
		val r = radius.coerceIn(64.0, MAP_MAX_RADIUS)
		val field = FalloutData.get(level).field
		val now = level.gameTime
		val hot = field.hotChunks(x, z, r, now, 0.1, MAP_LIMIT)
		val keys = LongArray(hot.size)
		val rates = FloatArray(hot.size)
		var i = 0
		for ((k, v) in hot) {
			keys[i] = k
			rates[i] = v
			i++
		}
		val puffs = ArrayList<Float>()
		for (e in field.events) {
			for (p in e.puffs) {
				if (puffs.size >= 3 * 128) break
				puffs.add(p.x.toFloat())
				puffs.add(p.z.toFloat())
				puffs.add(p.sigma.toFloat())
			}
		}
		val w = wind(level)
		ServerPlayNetworking.send(
			player,
			FalloutMapPayload(WorldOps.dimensionId(level), keys, rates, puffs.toFloatArray(), w.headingDeg().toFloat(), w.speed.toFloat()),
		)
	}

	/** Removes every trace of fallout in [level]. Returns how many events were cleared. */
	fun clear(level: ServerLevel): Int {
		val data = FalloutData.get(level)
		val n = data.field.events.size
		data.field.events.clear()
		data.markChanged()
		return n
	}

	fun resetDose(player: ServerPlayer) = setDose(player, 0.0)
}
