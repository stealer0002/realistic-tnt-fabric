package dev.realistictnt

import dev.realistictnt.core.BlastConfig
import dev.realistictnt.core.BlastConstants
import dev.realistictnt.core.BlastMath
import dev.realistictnt.core.BlastState
import dev.realistictnt.core.DeferredBlastMath
import dev.realistictnt.core.Int3
import dev.realistictnt.core.ShockSync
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

	/** Reach (2 * radius) of the vanilla explosion currently running hurtEntities, 0 otherwise. */
	val vanillaReach: ThreadLocal<Double> = ThreadLocal.withInitial { 0.0 }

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
		val clusterTopY = if (folded.isNotEmpty()) {
			BlastMath.boundsOf(folded, cell).second.y
		} else {
			cell.y
		}
		val buried = BlastMath.isBuriedBlast(cell, clusterTopY) { p ->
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
			val tuning = BlastConfig.get()
			if (existing.big && tuning.deferredChunks) {
				val data = DeferredBlastData.get(level)
				if (existing.deferredUid <= 0L) {
					existing.deferredUid = data.recordNew(
						existing.id,
						existing.center,
						existing.yieldTnt,
						existing.size,
						tuning,
					).uid
				} else {
					data.updateExisting(existing.deferredUid, existing.yieldTnt, existing.size, tuning)
				}
			}
			if (BlastMath.digsOver(existing, centerArr)) {
				mutableBlocks.clear()
			}
			BlastEffects.onBlastUpdated(level, existing)
			TsunamiEngine.onBlastMerged(level, existing)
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
					// Goes off a moment later as its worth, like vanilla TNT caught in a blast: keep the
					// short fuse instead of letting ENTITY_LOAD stretch it into a mass countdown.
					FuseController.withFixedFuseSuppress {
						WorldOps.lightValuedBlock(level, p, state, worth, fuse, true)
					}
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
		val tuning = BlastConfig.get()
		val maxDebris = if (buried) BlastConstants.MAX_DEBRIS * 2 else BlastConstants.MAX_DEBRIS
		val effectivePercent = if (buried) (tuning.debrisPercent * 2).coerceAtMost(100) else tuning.debrisPercent
		var thrown = 0
		var groundDustCount = 0

		if (!big) {
			kept.addAll(mutableBlocks)
		} else {
			for (pos in mutableBlocks) {
				val p = Int3(pos.x, pos.y, pos.z)
				val roll = BlastMath.mix(p, 0uL)
				val origState = WorldOps.blockState(level, pos.x, pos.y, pos.z)
				if (origState == null) {
					kept.add(pos)
					continue
				}
				val name = WorldOps.blockName(origState)
				val canThrowMaterial = if (buried) BlastMath.isDebris(name) else BlastMath.isLightBlock(name)
				if (!canThrowMaterial || thrown >= maxDebris || !BlastMath.shouldThrowDebris(added, roll, effectivePercent)) {
					if (!origState.isAir && groundDustCount < 8 && !canThrowMaterial && (roll and 31uL) == 0uL) {
						BlastEffects.onGroundDust(level, origState, pos.x + 0.5, pos.y.toDouble(), pos.z + 0.5, 1.2)
						groundDustCount++
					}
					kept.add(pos)
					continue
				}
				val thrownName = BlastMath.baked(name)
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
				val vel = BlastMath.debrisVelocity(centerArr, p, power.toDouble(), roll, added, tuning.maxThrowSpeed)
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
		}

		BlastEffects.onBlastBurst(level, centerArr, power, size, crumbs)

		val scorch = if (tuning.scorch && ground != null && !big) {
			BlastMath.scorchColumns(centerArr, power).toMutableList()
		} else {
			mutableListOf()
		}

		if (blasts.size >= BlastConstants.MAX_BLASTS) {
			blasts.removeAt(0)
		}
		val deferredUid = if (big && tuning.deferredChunks) {
			DeferredBlastData.get(level).recordNew(
				nextBlastId,
				centerArr,
				added,
				size,
				tuning,
			).uid
		} else {
			0L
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
			deferredUid = deferredUid,
			buried = buried,
		)
		blasts.add(blast)
		BlastEffects.onBlastCreated(level, blast, crumbs)
		TsunamiEngine.trySpawnFromBlast(level, blast)
		WorldOps.debug { "detonate dim=$dimension yield=$added big=$big buried=$buried folded=${folded.size} thrown=$thrown" }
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
		val reach = max(10.0, vanillaReach.get() + 1.0)
		val cancel = blasts.any { b ->
			b.dimension == dim && b.big && b.ticks == 0 && (
				(srcPos != null && BlastMath.distance(b.center, srcPos) <= 2.0) ||
					BlastMath.distance(b.center, victimPos) <= reach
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

	fun followedTntIds(): Set<Int> = FuseController.followedTntIds()

	private data class PassAdvance(
		val prev: Double,
		val from: Double,
		val to: Double,
		val passStart: Double,
		val passEnd: Double,
	)

	private data class TickWork(
		val blast: BlastState,
		val scorchCols: List<dev.realistictnt.core.Int2>,
		val carve: PassAdvance?,
		val scorchRing: PassAdvance?,
		val lift: PassAdvance?,
		val rim: PassAdvance?,
		val fire: PassAdvance?,
		val slump: Boolean,
		val dueImpacts: List<dev.realistictnt.core.Impact>,
		val shockFront: Double?,
	)

	fun onLevelTick(level: ServerLevel) {
		val dimension = WorldOps.dimensionId(level)
		val tuning = BlastConfig.get()
		val work = mutableListOf<TickWork>()

		val it = blasts.iterator()
		while (it.hasNext()) {
			val b = it.next()
			if (b.dimension != dimension) continue
			b.ticks += 1

			val scorchCols = if (b.ticks >= 3 && b.scorch.isNotEmpty()) {
				val take = min(b.scorch.size, BlastConstants.SCORCH_PER_TICK)
				val fromIdx = b.scorch.size - take
				val slice = b.scorch.subList(fromIdx, b.scorch.size).toList()
				b.scorch.subList(fromIdx, b.scorch.size).clear()
				slice
			} else {
				emptyList()
			}

			val speed = BlastMath.shockSpeed(b.size).toDouble()
			val front = speed * b.ticks.toDouble() / 20.0
			val radius = BlastMath.craterRadius(b.yieldTnt)

			val carveEnd = radius * 1.1
			val carve = if (b.big && b.carved < carveEnd) {
				val prev = b.carved
				val to = BlastMath.cappedRing(prev, min(front, carveEnd), BlastConstants.CARVE_PER_TICK * b.workScale)
				b.carved = to
				if (to > prev) PassAdvance(prev, prev, to, 0.0, carveEnd) else null
			} else null

			val scorchStart = radius * 0.9
			val scorchEnd = radius * 1.7
			val scorchRing = if (tuning.scorch && b.big && b.scorched < scorchEnd) {
				val prev = b.scorched
				val from = max(prev, scorchStart)
				val to = BlastMath.cappedRing(prev, min(front, scorchEnd), BlastConstants.CARVE_PER_TICK * b.workScale)
				b.scorched = to
				if (to > from) PassAdvance(prev, from, to, scorchStart, scorchEnd) else null
			} else null

			val liftStart = radius * 0.9
			val liftTo = BlastMath.liftsTo(b.yieldTnt, b.size, tuning)
			val lift = if (b.big && b.yieldTnt >= tuning.liftYield && b.lifted < liftTo) {
				val prev = b.lifted
				val from = max(prev, liftStart)
				val to = BlastMath.cappedRing(from, min(front, liftTo), BlastConstants.LIFT_PER_TICK * b.workScale)
				b.lifted = to
				if (to > from) PassAdvance(prev, from, to, liftStart, liftTo) else null
			} else null

			val dug = if (b.carved >= carveEnd) Double.POSITIVE_INFINITY else b.carved
			val rimStart = radius * BlastConstants.RIM_START
			val rimTo = radius * BlastConstants.RIM_REACH
			val rim = if (b.big && b.rimmed < rimTo) {
				val prev = b.rimmed
				val from = max(prev, rimStart)
				val to = BlastMath.cappedRing(from, min(min(front, dug), rimTo), BlastConstants.CARVE_PER_TICK * b.workScale)
				b.rimmed = to
				if (to > from) PassAdvance(prev, from, to, rimStart, rimTo) else null
			} else null

			val fireStart = radius * 0.9
			val fireTo = BlastMath.firesTo(b.yieldTnt, b.size, tuning)
			val fire = if (tuning.fire && b.big && b.yieldTnt >= BlastConstants.FIRE_YIELD && b.fired < fireTo) {
				val prev = b.fired
				val from = max(prev, fireStart)
				val to = BlastMath.cappedRing(from, min(front, fireTo), BlastConstants.CARVE_PER_TICK * b.workScale)
				b.fired = to
				if (to > from) PassAdvance(prev, from, to, fireStart, fireTo) else null
			} else null

			b.passesDone = b.carved >= carveEnd &&
				(b.yieldTnt < tuning.liftYield || b.lifted >= liftTo) &&
				b.rimmed >= rimTo &&
				(!tuning.scorch || b.scorched >= scorchEnd) &&
				(!(tuning.fire && b.yieldTnt >= BlastConstants.FIRE_YIELD) || b.fired >= fireTo)

			val slump = b.big && dug.isInfinite() && radius >= 6.0 && b.slumped < BlastMath.slumpTicks(radius)
			if (slump) {
				b.slumped += 1
			}

			val nowTick = b.ticks
			val (due, waiting) = b.impacts.partition { it.due <= nowTick }
			b.impacts.clear()
			b.impacts.addAll(waiting)

			val range = BlastMath.shockRange(b.size).toDouble()
			val shockFront = if (front - speed / 20.0 < range) min(front, range) else null

			b.destructionFront = if (b.big) {
				ShockSync.destructionFront(
					front,
					listOf(
						doubleArrayOf(0.0, carveEnd, b.carved),
						doubleArrayOf(liftStart, if (b.yieldTnt >= tuning.liftYield) liftTo else 0.0, b.lifted),
						doubleArrayOf(rimStart, rimTo, b.rimmed),
					),
				)
			} else {
				front
			}

			work.add(TickWork(b, scorchCols, carve, scorchRing, lift, rim, fire, slump, due, shockFront))
		}

		BlastEffects.sendSync(level, blasts.filter { it.dimension == dimension })
		// A big blast whose ring passes were slowed by the time budget lives on until they finish (at most
		// three lives), so a huge crater is completed by the live passes instead of being cut short.
		blasts.removeAll {
			it.dimension == dimension && it.ticks > BlastMath.lifeTicks(it.size) &&
				(!it.big || it.passesDone || it.ticks > BlastMath.lifeTicks(it.size) * 3)
		}

		if (work.isEmpty()) return

		val viewers = level.players().map { doubleArrayOf(it.x, it.y, it.z) }
		val followedTnt = followedTntIds()
		val busyBig = work.count { it.blast.big && it.hasRingWork() }.coerceAtLeast(1)
		val budgetMs = BlastConstants.BLAST_TICK_BUDGET_MS / busyBig

		for (job in work) {
			val b = job.blast
			val jobStart = System.nanoTime()
			// Debug-only per-pass timing: fx, carve, scorch, rim, slump, lift, fire, impacts+shock.
			val lap = LongArray(8)
			var lapAt = jobStart
			fun lap(i: Int) {
				if (!WorldOps.debugOn) return
				val now = System.nanoTime()
				lap[i] += now - lapAt
				lapAt = now
			}
			val base = b.origin()
			BlastEffects.onPlumeTick(level, b.ticks, base, b.power, b.size)
			if (b.ground != null) {
				BlastEffects.onDustRing(level, b.id, b.ticks, base, b.size)
			}
			BlastEffects.onTrailTick(level, b.trails)

			BlastDestruction.scorchColumns(level, b, job.scorchCols)
			lap(0)

			if (job.carve != null) {
				val adv = job.carve
				val thrown = BlastDestruction.ejecta(level, b, adv.from, adv.to)
				addImpacts(b, thrown)
				BlastDestruction.carve(level, dimension, b, adv.from, adv.to)
				DeferredBlastEngine.onLivePassAdvanced(
					level, b, DeferredBlastMath.PASS_CARVE, adv.prev, adv.to, adv.passStart, adv.passEnd
				)
			}
			lap(1)
			if (job.scorchRing != null) {
				val adv = job.scorchRing
				BlastDestruction.scorchRing(level, b, adv.from, adv.to)
				DeferredBlastEngine.onLivePassAdvanced(
					level, b, DeferredBlastMath.PASS_SCORCH, adv.prev, adv.to, adv.passStart, adv.passEnd
				)
			}
			lap(2)
			if (job.rim != null) {
				val adv = job.rim
				BlastDestruction.rim(level, b, adv.from, adv.to)
				DeferredBlastEngine.onLivePassAdvanced(
					level, b, DeferredBlastMath.PASS_RIM, adv.prev, adv.to, adv.passStart, adv.passEnd
				)
			}
			lap(3)
			if (job.slump) {
				BlastDestruction.slump(level, b)
			}
			lap(4)
			if (job.lift != null) {
				val adv = job.lift
				val thrown = BlastDestruction.lift(level, viewers, b, adv.from, adv.to)
				addImpacts(b, thrown)
				DeferredBlastEngine.onLivePassAdvanced(
					level, b, DeferredBlastMath.PASS_LIFT, adv.prev, adv.to, adv.passStart, adv.passEnd
				)
			}
			lap(5)
			if (job.fire != null) {
				val adv = job.fire
				BlastDestruction.ignite(level, b, adv.from, adv.to)
				DeferredBlastEngine.onLivePassAdvanced(
					level, b, DeferredBlastMath.PASS_IGNITE, adv.prev, adv.to, adv.passStart, adv.passEnd
				)
			}
			lap(6)
			BlastDestruction.impacts(level, job.dueImpacts)
			if (job.shockFront != null) {
				val reached = BlastDestruction.shockwave(level, b, job.shockFront, followedTnt)
				b.hit.addAll(reached)
			}
			lap(7)
			if (b.big && job.hasRingWork()) adaptWorkScale(b, (System.nanoTime() - jobStart) / 1_000_000.0, budgetMs)
			if (WorldOps.debugOn && b.big && b.ticks <= 400) {
				val ms = (System.nanoTime() - jobStart) / 1_000_000.0
				val front = BlastMath.shockSpeed(b.size).toDouble() * b.ticks / 20.0
				WorldOps.debug {
					"perf blast=${b.id} t=${b.ticks} front=%.1f carved=%.1f lifted=%.1f rimmed=%.1f scale=%.3f ms=%.2f [%s]".format(
						front, b.carved, b.lifted, b.rimmed, b.workScale, ms,
						listOf("fx", "carve", "scorch", "rim", "slump", "lift", "fire", "shock").indices.joinToString(" ") { i ->
							listOf("fx", "carve", "scorch", "rim", "slump", "lift", "fire", "shock")[i] + "=" + (lap[i] / 100_000) / 10.0
						},
					)
				}
			}
		}
	}

	private fun TickWork.hasRingWork(): Boolean =
		carve != null || scorchRing != null || lift != null || rim != null || fire != null

	/**
	 * Claude M18: scale this blast's ring caps by how its last tick compared to its share of the budget.
	 * Down at once on an expensive tick, back up gently (at most +25% per tick) when cheap.
	 */
	private fun adaptWorkScale(b: BlastState, ms: Double, budgetMs: Double) {
		if (ms <= 0.01) return
		val ratio = budgetMs / ms
		b.workScale = if (ratio < 1.0) {
			max(BlastConstants.MIN_WORK_SCALE, b.workScale * ratio)
		} else {
			min(1.0, b.workScale * min(1.25, ratio))
		}
	}

	private fun addImpacts(blast: BlastState, incoming: List<dev.realistictnt.core.Impact>) {
		if (incoming.isEmpty()) return
		val room = (BlastConstants.MAX_IMPACTS - blast.impacts.size).coerceAtLeast(0)
		if (room > 0) {
			blast.impacts.addAll(incoming.take(room))
		}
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
