package dev.realistictnt

import dev.realistictnt.core.BlastConfig
import dev.realistictnt.core.FireHeatMap
import dev.realistictnt.core.FireMath
import dev.realistictnt.core.Wind
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.resources.ResourceKey
import net.minecraft.server.level.ServerLevel
import net.minecraft.tags.BlockTags
import net.minecraft.util.RandomSource
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.player.Player
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.BaseFireBlock
import net.minecraft.world.level.block.TntBlock
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.block.state.properties.BlockStateProperties
import net.minecraft.world.phys.AABB
import net.fabricmc.fabric.api.registry.FlammableBlockRegistry
import kotlin.math.sqrt

/**
 * Makes vanilla fire behave like real fire: embers ride the world wind and light blocks downwind, burnt
 * wood is left charred, burning blocks pour black smoke, and where enough burns at once the area turns
 * into a firestorm that sucks air (and mobs) in and spreads in every direction.
 *
 * Everything here runs from vanilla's own fire ticks, so it costs nothing where nothing burns, and the
 * extra work is capped per tick.
 */
object FireEngine {
	/** Most ember throws per level per tick. */
	private const val SPOT_BUDGET = 48

	/** Most smoke packets per level per tick. */
	private const val SMOKE_BUDGET = 24

	private const val STORM_TICKS = 10

	/** Most firestorm cores that pull mobs and raise a column per [STORM_TICKS]; the rest wait their turn. */
	private const val STORM_BUDGET = 6

	/** A firestorm core only pulls mobs and smokes while a player is this close (blocks). */
	private const val STORM_PLAYER_RANGE = 128.0
	private const val PRUNE_TICKS = 1200L

	private class LevelFire {
		val heat = FireHeatMap()
		var tick = -1L
		var wind: Wind = Wind(1.0, 0.0, 0.0)
		var spots = 0
		var smokes = 0
		var burnRate = 0.0
		var burnsThisSecond = 0
		/** Firestorm cores (chunk keys), refreshed every [STORM_TICKS] so fire ticks only do a set lookup. */
		var storms: Set<Long> = emptySet()
		var stormCursor = 0
	}

	private fun key(cx: Int, cz: Int): Long = (cx.toLong() shl 32) or (cz.toLong() and 0xffffffffL)

	private val levels = HashMap<ResourceKey<Level>, LevelFire>()

	private fun enabled(): Boolean = BlastConfig.get().realisticFire

	private fun state(level: ServerLevel): LevelFire {
		val s = levels.getOrPut(level.dimension()) { LevelFire() }
		val now = level.gameTime
		if (s.tick != now) {
			s.tick = now
			s.wind = FalloutEngine.wind(level)
			s.spots = 0
			s.smokes = 0
		}
		return s
	}

	fun burnRate(level: ServerLevel): Double = levels[level.dimension()]?.burnRate ?: 0.0

	fun isFirestorm(level: ServerLevel, pos: BlockPos): Boolean =
		levels[level.dimension()]?.storms?.contains(key(pos.x shr 4, pos.z shr 4)) ?: false

	/** A fire block at [pos] just ticked and spread the vanilla way. */
	@JvmStatic
	fun onFireTick(level: ServerLevel, pos: BlockPos, random: RandomSource) {
		PerfWatch.fireTicks++
		if (!enabled()) return
		val s = state(level)
		val storm = key(pos.x shr 4, pos.z shr 4) in s.storms

		if (s.smokes < SMOKE_BUDGET && random.nextDouble() < FireMath.SMOKE_CHANCE * (if (storm) 2.0 else 1.0)) {
			s.smokes++
			smoke(level, pos, s.wind, storm, random)
		}
		if (level.isRainingAt(pos)) return

		var chance = FireMath.spotChance(s.wind.speed)
		if (storm) chance = (chance + 0.1) * FireMath.FIRESTORM_SPOT_FACTOR
		if (s.spots >= SPOT_BUDGET || random.nextDouble() >= chance) return
		s.spots++
		val dist = FireMath.spotDistance(s.wind.speed, random.nextDouble())
		val off = if (storm) {
			// Firestorm: radiant heat lights everything around, wind or not.
			val a = random.nextDouble() * Math.PI * 2.0
			intArrayOf((kotlin.math.cos(a) * dist).toInt(), (kotlin.math.sin(a) * dist).toInt())
		} else {
			FireMath.downwind(s.wind, dist, random.nextDouble() * 2.0 - 1.0)
		}
		ignite(level, pos.offset(off[0], 0, off[1]))
	}

	/** Lights the first spot in a short column at [target] that has something flammable next to it. */
	private fun ignite(level: ServerLevel, target: BlockPos) {
		if (!level.isLoaded(target)) return
		val p = target.mutable()
		for (dy in intArrayOf(0, 1, -1, 2, -2)) {
			p.set(target.x, target.y + dy, target.z)
			if (!level.getBlockState(p).isAir || !touchesFuel(level, p)) continue
			if (level.isRainingAt(p)) return
			level.setBlock(p, BaseFireBlock.getState(level, p), 3)
			return
		}
	}

	private fun touchesFuel(level: ServerLevel, pos: BlockPos): Boolean {
		val reg = FlammableBlockRegistry.getDefaultInstance()
		for (d in Direction.entries) {
			val st = level.getBlockState(pos.relative(d))
			val entry = reg.get(st.block)
			if (st.ignitedByLava() || (entry != null && (entry.burnChance > 0 || entry.spreadChance > 0))) return true
		}
		return false
	}

	/**
	 * FireBlock.checkBurnOut ran at [pos]; [before] is what stood there before it. If fire ate it, count
	 * the heat, maybe leave a charred block, and tell the listeners.
	 */
	@JvmStatic
	fun afterBurnCheck(level: ServerLevel, pos: BlockPos, before: BlockState?) {
		if (before == null || before.isAir || before.block is BaseFireBlock || before.block is TntBlock) return
		val after = level.getBlockState(pos)
		if (after === before || !(after.isAir || after.block is BaseFireBlock)) return
		val now = level.gameTime
		val s = state(level)
		s.heat.add(pos.x shr 4, pos.z shr 4, now)
		s.burnsThisSecond++
		val storm = key(pos.x shr 4, pos.z shr 4) in s.storms
		if (enabled() && after.isAir) char(level, pos, before)
		FireEvents.fire(level, pos, before, storm)
	}

	private fun char(level: ServerLevel, pos: BlockPos, before: BlockState) {
		val r = level.random.nextDouble()
		val charred: BlockState = when {
			before.`is`(BlockTags.LOGS) && r < FireMath.CHAR_LOG_CHANCE -> {
				val base = ModContent.CHARRED_LOG.defaultBlockState()
				if (before.hasProperty(BlockStateProperties.AXIS)) base.setValue(BlockStateProperties.AXIS, before.getValue(BlockStateProperties.AXIS)) else base
			}
			before.`is`(BlockTags.PLANKS) && r < FireMath.CHAR_PLANKS_CHANCE -> ModContent.CHARRED_PLANKS.defaultBlockState()
			else -> return
		}
		level.setBlock(pos, charred, 3)
	}

	private fun smoke(level: ServerLevel, pos: BlockPos, wind: Wind, storm: Boolean, random: RandomSource) {
		val drift = 0.02 + wind.speed * 0.006
		val x = pos.x + 0.5 + (random.nextDouble() - 0.5) * 0.6
		val z = pos.z + 0.5 + (random.nextDouble() - 0.5) * 0.6
		// count = 0 makes (dx, dy, dz) the particle velocity: black smoke leaning with the wind.
		level.sendParticles(ParticleTypes.LARGE_SMOKE, x, pos.y + 0.8, z, 0, wind.dirX * drift, 0.12, wind.dirZ * drift, 1.0)
		if (storm || random.nextInt(4) == 0) {
			level.sendParticles(ParticleTypes.CAMPFIRE_SIGNAL_SMOKE, x, pos.y + 1.0, z, 0, wind.dirX * drift, 0.07, wind.dirZ * drift, 1.0)
		}
	}

	fun onLevelTick(level: ServerLevel) {
		val s = levels[level.dimension()] ?: return
		val now = level.gameTime
		if (now % 20L == 0L) {
			s.burnRate = s.burnRate * (1.0 - 1.0 / 30.0) + s.burnsThisSecond / 30.0
			s.burnsThisSecond = 0
		}
		if (now % PRUNE_TICKS == 0L) s.heat.prune(now)
		if (now % STORM_TICKS != 0L) return
		if (s.heat.size == 0) {
			s.storms = emptySet()
			return
		}
		val cores = s.heat.firestorms(now)
		s.storms = cores.mapTo(HashSet(cores.size)) { key(it[0], it[1]) }
		if (!enabled() || cores.isEmpty() || level.players().isEmpty()) return
		// Big nukes light thousands of chunks: only work the cores near players, a few per cycle, round-robin.
		var done = 0
		for (i in cores.indices) {
			if (done >= STORM_BUDGET) break
			val core = cores[(s.stormCursor + i) % cores.size]
			val x = (core[0] shl 4) + 8.0
			val z = (core[1] shl 4) + 8.0
			if (level.players().none { (it.x - x) * (it.x - x) + (it.z - z) * (it.z - z) < STORM_PLAYER_RANGE * STORM_PLAYER_RANGE }) continue
			storm(level, core[0], core[1])
			done++
		}
		s.stormCursor = (s.stormCursor + STORM_BUDGET) % cores.size
	}

	/** Inflow winds and searing heat around a firestorm core chunk. */
	private fun storm(level: ServerLevel, cx: Int, cz: Int) {
		val x = (cx shl 4) + 8.0
		val z = (cz shl 4) + 8.0
		if (!level.hasChunk(cx, cz)) return
		val reach = 40.0
		val y = level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING, x.toInt(), z.toInt()).toDouble()
		val box = AABB(x - reach, y - 24.0, z - reach, x + reach, y + 32.0, z + reach)
		for (e in level.getEntitiesOfClass(LivingEntity::class.java, box)) {
			if (e is Player && (e.isCreative || e.isSpectator)) continue
			val dx = x - e.x
			val dz = z - e.z
			val d = sqrt(dx * dx + dz * dz)
			if (d < 0.5) continue
			val pull = FireMath.inflow(d, reach)
			if (pull <= 0.0) continue
			e.push(dx / d * pull, 0.0, dz / d * pull)
			if (e is net.minecraft.server.level.ServerPlayer) e.connection.send(net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket(e))
			if (d < 12.0 && !e.isInWater && !e.fireImmune()) e.igniteForSeconds(3.0f)
		}
		// Pyrocumulus: a tall black column over the core.
		val r = level.random
		for (i in 0 until 3) {
			level.sendParticles(
				ParticleTypes.CAMPFIRE_SIGNAL_SMOKE,
				x + (r.nextDouble() - 0.5) * 14.0, y + 2.0 + r.nextDouble() * 6.0, z + (r.nextDouble() - 0.5) * 14.0,
				0, 0.0, 0.2, 0.0, 1.0,
			)
		}
	}

	fun onServerStopping() {
		levels.clear()
	}
}
