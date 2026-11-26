package dev.realistictnt

import dev.realistictnt.core.BlastConfig
import dev.realistictnt.core.BlastConstants
import dev.realistictnt.core.BlastMath
import dev.realistictnt.core.BlastState
import dev.realistictnt.core.Int3
import dev.realistictnt.core.Trail
import net.minecraft.core.BlockPos
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.damagesource.DamageSource
import net.minecraft.world.damagesource.DamageTypes
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.item.PrimedTnt
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.phys.Vec3
import kotlin.math.cbrt
import kotlin.math.max
import kotlin.math.min

object BlastEngine {
	data class DetonateOutcome(
		val blocks: MutableList<BlockPos>,
		val yieldTnt: Float,
		val big: Boolean,
	)

	internal val blasts: MutableList<BlastState> = mutableListOf()
	internal var nextBlastId: Long = 1L
	internal val inShockwave: ThreadLocal<Boolean> = ThreadLocal.withInitial { false }

	fun isBigYield(yieldTnt: Float): Boolean =
		yieldTnt > BlastConstants.BIG_YIELD

	fun onExplosionStart(level: ServerLevel, source: Entity?, center: Vec3, radius: Float): Float {
		val worth = if (source is PrimedTnt) {
			source.getAttached(ModAttachments.WORTH)
		} else {
			null
		}
		val yieldTnt = worth?.toFloat() ?: BlastMath.yieldOf(radius)
		return min(yieldTnt, BlastConstants.MAX_YIELD)
	}

	fun onExplosionDetonate(
		level: ServerLevel,
		source: Entity?,
		center: Vec3,
		ownYield: Float,
		rawBlocks: List<BlockPos>,
	): DetonateOutcome {
		val mutableBlocks = rawBlocks.toMutableList()
		val dimension = WorldOps.dimensionId(level)
		val centerArr = doubleArrayOf(center.x, center.y, center.z)
		val cell = BlastMath.cellOf(centerArr)

		val (folded, foldedWorth) = BlastMath.tntCluster(cell, BlastConfig.get().maxFold) { p ->
			WorldOps.blockName(level, p.x, p.y, p.z)
		}
		if (folded.isNotEmpty()) {
			WorldOps.removeBlocksNoNotify(level, folded)
		}

		val added = min(ownYield + foldedWorth.toFloat(), BlastConstants.MAX_YIELD)
		val existing = blasts.firstOrNull { BlastMath.joins(it, dimension, centerArr) }
		if (existing != null) {
			existing.yieldTnt = min(existing.yieldTnt + added, BlastConstants.MAX_YIELD)
			existing.size = BlastMath.visualSize(existing.yieldTnt)
			existing.big = existing.big || existing.yieldTnt > BlastConstants.BIG_YIELD
			if (BlastMath.digsOver(existing, centerArr)) {
				mutableBlocks.clear()
			}
			return DetonateOutcome(mutableBlocks, existing.yieldTnt, existing.big)
		}

		val big = added > BlastConstants.BIG_YIELD
		if (big) {
			mutableBlocks.clear()
		} else {
			val valuedTargets = mutableListOf<Triple<BlockPos, BlockState, Long>>()
			for (pos in mutableBlocks) {
				val state = WorldOps.blockState(level, pos.x, pos.y, pos.z) ?: continue
				val name = WorldOps.blockName(state)
				val worth = BlastMath.tntWorth(name)
				if (worth != null && worth > 1L) {
					valuedTargets.add(Triple(pos, state, worth))
				}
			}
			if (valuedTargets.isNotEmpty()) {
				val targetSet = valuedTargets.map { it.first }.toHashSet()
				mutableBlocks.removeAll { it in targetSet }
				for ((pos, state, worth) in valuedTargets) {
					val p = Int3(pos.x, pos.y, pos.z)
					val fuse = 10 + (BlastMath.mix(p, 3uL) % 20uL).toInt()
					WorldOps.lightValuedBlock(level, p, state, worth, fuse, true)
				}
			}
		}

		val blockCoords = mutableBlocks.map { Int3(it.x, it.y, it.z) }
		val power = max(
			BlastMath.reach(centerArr, blockCoords),
			(BlastMath.craterRadius(added) * 0.6).toFloat()
		)
		val size = BlastMath.visualSize(added)
		val seed = BlastMath.unit(BlastMath.mix(cell, 77uL), 1uL).toFloat()
		val ground = BlastMath.groundUnder(centerArr) { p -> WorldOps.blockName(level, p.x, p.y, p.z) }

		val trails = mutableListOf<Trail>()
		val crumbs = mutableListOf<BlockState>()
		val air = Blocks.AIR.defaultBlockState()
		val kept = ArrayList<BlockPos>(mutableBlocks.size)
		var thrown = 0

		for (pos in mutableBlocks) {
			val p = Int3(pos.x, pos.y, pos.z)
			val roll = BlastMath.mix(p, 0uL)
			if (thrown >= BlastConstants.MAX_DEBRIS || (roll % 100uL) >= BlastConstants.DEBRIS_PERCENT.toULong()) {
				kept.add(pos)
				continue
			}
			val origState = WorldOps.blockState(level, pos.x, pos.y, pos.z)
			if (origState == null) {
				kept.add(pos)
				continue
			}
			val name = WorldOps.blockName(origState)
			if (!BlastMath.isDebris(name)) {
				kept.add(pos)
				continue
			}
			val thrownName = if (big) BlastMath.baked(name) else name
			val thrownState = thrownName?.let { WorldOps.stateOf(it) }
			if (thrownState == null) {
				kept.add(pos)
				continue
			}
			if (!WorldOps.setBlockStandard(level, pos.x, pos.y, pos.z, air)) {
				kept.add(pos)
				continue
			}
			val fx = pos.x.toDouble() + 0.5
			val fy = pos.y.toDouble()
			val fz = pos.z.toDouble() + 0.5
			val vel = BlastMath.launchVelocity(centerArr, p, power.toDouble(), roll)
			if (WorldOps.spawnFallingBlock(level, thrownState, fx, fy, fz, vel[0], vel[1], vel[2], dropItem = true, hurts = false)) {
				thrown++
				if (trails.size < BlastConstants.MAX_TRAILS) {
					trails.add(Trail(fx, fy + 0.5, fz, vel[0], vel[1], vel[2], 0))
				}
				if (crumbs.size < 3 && !crumbs.contains(thrownState)) {
					crumbs.add(thrownState)
				}
			} else {
				WorldOps.setBlockStandard(level, pos.x, pos.y, pos.z, origState)
				kept.add(pos)
			}
		}

		BlastEffects.onBlastBurst(level, centerArr, power, size, crumbs)

		val scorch = if (BlastConfig.get().scorch && ground != null && !big) {
			BlastMath.scorchColumns(centerArr, power).toMutableList()
		} else {
			mutableListOf()
		}

		if (blasts.size >= BlastConstants.MAX_BLASTS) {
			blasts.removeAt(0)
		}
		val blast = BlastState(
			id = nextBlastId++,
			dimension = dimension,
			center = centerArr,
			ground = ground,
			ticks = 0,
			power = power,
			yieldTnt = added,
			size = size,
			big = big,
			seed = seed,
			trails = trails,
			scorch = scorch,
		)
		blasts.add(blast)
		BlastEffects.onBlastCreated(level, blast)
		WorldOps.debug { "detonate dim=$dimension yield=$added big=$big folded=${folded.size} thrown=$thrown" }
		return DetonateOutcome(kept, added, big)
	}

	fun allowDamage(entity: LivingEntity, source: DamageSource): Boolean {
		if (inShockwave.get()) return true
		if (!source.`is`(DamageTypes.EXPLOSION) && !source.`is`(DamageTypes.PLAYER_EXPLOSION)) {
			return true
		}
		val level = entity.level() as? ServerLevel ?: return true
		val dim = WorldOps.dimensionId(level)
		val srcPos = source.sourcePosition?.let { doubleArrayOf(it.x, it.y, it.z) }
		val victimPos = doubleArrayOf(entity.x, entity.y, entity.z)
		val cancel = blasts.any { b ->
			b.dimension == dim && b.big && b.ticks == 0 && (
				(srcPos != null && BlastMath.distance(b.center, srcPos) <= 2.0) ||
					BlastMath.distance(b.center, victimPos) <= 10.0
				)
		}
		return !cancel
	}

	fun scaleKnockback(
		level: ServerLevel,
		center: Vec3,
		entity: Entity,
		vec: Vec3,
		pendingYield: Float,
		pendingBig: Boolean,
	): Vec3 {
		if (entity.id in followedTntIds()) {
			return Vec3.ZERO
		}
		val dim = WorldOps.dimensionId(level)
		val centerArr = doubleArrayOf(center.x, center.y, center.z)
		val matched = blasts
			.filter { it.dimension == dim && it.ticks <= BlastConstants.MERGE_TICKS }
			.firstOrNull { BlastMath.distance(it.center, centerArr) <= BlastMath.craterRadius(it.yieldTnt) + 6.0 }
		val isBig = matched?.big ?: pendingBig
		if (isBig) {
			return Vec3.ZERO
		}
		val yieldTnt = matched?.yieldTnt ?: pendingYield
		val factor = BlastConfig.get().knockback * cbrt(max(yieldTnt, 1.0f).toDouble())
		return Vec3(
			(vec.x * factor).coerceIn(-3.9, 3.9),
			(vec.y * factor).coerceIn(-3.9, 3.9),
			(vec.z * factor).coerceIn(-3.9, 3.9),
		)
	}

	fun followedTntIds(): Set<Int> {
		// Wired in M5 by FuseController; empty until then.
		return emptySet()
	}

	fun onLevelUnload(level: ServerLevel) {
		val dim = WorldOps.dimensionId(level)
		blasts.removeAll { it.dimension == dim }
		WorldOps.clearDimension(dim)
	}

	fun onServerStopping() {
		blasts.clear()
		WorldOps.clearAll()
	}
}
