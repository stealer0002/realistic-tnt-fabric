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
		val data = if (FalloutData.get(level).field.isEmpty()) null else FalloutData.get(level)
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

	private fun shielding(level: ServerLevel, player: ServerPlayer): Double {
		val pos = BlockPos.containing(player.x, player.eyeY, player.z)
		val surface = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, pos.x, pos.z)
		return FalloutMath.shielding(player.y, surface, level.canSeeSky(pos))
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
	 * Acute radiation syndrome by stage: nausea from ~0.4 Sv, then weakness and hunger, then the
	 * gut and blood stages (poison), and past ~8 Sv the body gives out (wither).
	 */
	private fun applySickness(player: ServerPlayer, doseSv: Double) {
		val stage = FalloutMath.sicknessStage(doseSv)
		if (stage <= 0) return
		val rng = player.random
		fun give(effect: net.minecraft.core.Holder<net.minecraft.world.effect.MobEffect>, ticks: Int, amp: Int) {
			player.addEffect(MobEffectInstance(effect, ticks, amp, false, false, true))
		}
		if (rng.nextInt(if (stage >= 3) 6 else 20) == 0) give(MobEffects.NAUSEA, 160, 0)
		if (stage >= 2) {
			give(MobEffects.HUNGER, 60, if (stage >= 4) 1 else 0)
			give(MobEffects.WEAKNESS, 60, if (stage >= 3) 1 else 0)
		}
		if (stage >= 3) {
			give(MobEffects.SLOWNESS, 60, 0)
			give(MobEffects.MINING_FATIGUE, 60, 0)
		}
		if (stage >= 4 && rng.nextInt(15) == 0) give(MobEffects.POISON, 80, 0)
		if (stage >= 5) give(MobEffects.WITHER, 60, if (doseSv >= 12.0) 1 else 0)
	}

	/** Answers a notebook map request: the hot chunks around ([x], [z]) and the puffs still in the air. */
	fun sendMap(player: ServerPlayer, x: Double, z: Double, radius: Double) {
		val level = player.level()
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
