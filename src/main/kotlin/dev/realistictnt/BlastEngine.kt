package dev.realistictnt

import dev.realistictnt.core.BlastConfig
import dev.realistictnt.core.BlastConstants
import dev.realistictnt.core.BlastMath
import dev.realistictnt.core.BlastPerfProfiler
import dev.realistictnt.core.BlastProfile
import dev.realistictnt.core.BlastState
import dev.realistictnt.core.DeferredBlastMath
import dev.realistictnt.core.GlobalBlastBudget
import dev.realistictnt.core.OrdnanceRegistry
import dev.realistictnt.core.OrdnanceSpec
import dev.realistictnt.core.ShockProfile
import dev.realistictnt.core.Int2
import dev.realistictnt.core.Int3
import dev.realistictnt.core.ShockSync
import dev.realistictnt.core.Trail
import net.minecraft.core.BlockPos
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.damagesource.DamageSource
import net.minecraft.world.damagesource.DamageTypes
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.item.PrimedTnt
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.chunk.LevelChunk
import net.minecraft.world.level.levelgen.Heightmap
import net.minecraft.world.phys.Vec3
import kotlin.math.cbrt
import kotlin.math.max
import kotlin.math.min

/** Implemented by ordnance entities that supply their own effective TNT yield (in kg). */
interface OrdnanceYieldSource {
	fun effectiveYield(): Float
}

object BlastEngine {
	private val airburst = ThreadLocal.withInitial { false }
	private val noCrater = ThreadLocal.withInitial { false }
	private val blastProfile = ThreadLocal.withInitial { BlastProfile.STANDARD }

	fun <T> withAirburst(action: () -> T): T =
		withBlastOptions(airburst = true, noCrater = false, profile = BlastProfile.STANDARD, action = action)

	fun <T> withBlastOptions(
		airburst: Boolean = false,
		noCrater: Boolean = false,
		profile: BlastProfile = BlastProfile.STANDARD,
		action: () -> T,
	): T {
		val prevAirburst = this.airburst.get()
		val prevNoCrater = this.noCrater.get()
		val prevProfile = this.blastProfile.get()
		this.airburst.set(airburst)
		this.noCrater.set(noCrater)
		this.blastProfile.set(profile)
		return try {
			action()
		} finally {
			this.airburst.set(prevAirburst)
			this.noCrater.set(prevNoCrater)
			this.blastProfile.set(prevProfile)
		}
	}

	data class DetonateOutcome(
		val blocks: MutableList<BlockPos>,
		val yieldTnt: Float,
		val big: Boolean,
		val deferVanillaHit: Boolean,
	)

	internal val blasts: MutableList<BlastState> = mutableListOf()
	internal var nextBlastId: Long = 1L
	internal val inShockwave: ThreadLocal<Boolean> = ThreadLocal.withInitial { false }

	/** Reach (2 * radius) of the vanilla explosion currently running hurtEntities, 0 otherwise. */
	val vanillaReach: ThreadLocal<Double> = ThreadLocal.withInitial { 0.0 }

	fun isBigYield(yieldTnt: Float): Boolean =
		yieldTnt > BlastConstants.BIG_YIELD

	fun shouldDeferVanillaHit(source: Entity?, yieldTnt: Float): Boolean =
		isBigYield(yieldTnt) || source is PrimedTnt

	fun onExplosionStart(level: ServerLevel, source: Entity?, center: Vec3, radius: Float): Float {
		if (source is OrdnanceYieldSource) {
			return min(source.effectiveYield(), BlastConstants.MAX_YIELD)
		}
		val worth = if (source is PrimedTnt) {
			source.getAttached(ModAttachments.WORTH)
				?: (source.blockState.block as? ValuedTntBlock)?.worth
		} else {
			null
		}
		val yieldTnt = worth?.toFloat() ?: BlastMath.yieldOf(radius)
		return min(yieldTnt, BlastConstants.MAX_YIELD)
	}

	/**
	 * Shock calibration for the blast of [source]. Ordnance entities are matched to their registry entry by
	 * ordnance/entity id, so only the four nuclear devices (Ivy Mike, Castle Bravo, RDS-37, Mk 16) get
	 * [OrdnanceSpec.MOAB_SHOCK] and everything else stays [ShockProfile.STANDARD].
	 */
	fun shockProfileOf(source: Entity?): ShockProfile {
		if (source is MoabEntity) return OrdnanceRegistry.shockFor(source.ordnanceId)
		if (source !is OrdnanceYieldSource) return ShockProfile.STANDARD
		return OrdnanceRegistry.shockFor(BuiltInRegistries.ENTITY_TYPE.getKey(source.type).path)
	}

	fun onExplosionDetonate(
		level: ServerLevel,
		source: Entity?,
		center: Vec3,
		ownYield: Float,
		rawBlocks: List<BlockPos>,
	): DetonateOutcome {
		val mutableBlocks = rawBlocks.toMutableList()
		val shock = shockProfileOf(source)
		val dimension = WorldOps.dimensionId(level)
		val centerArr = doubleArrayOf(center.x, center.y, center.z)
		val airburstMode = airburst.get()
		val noCraterMode = noCrater.get()
		val profileMode = blastProfile.get()
		if (noCraterMode) {
			mutableBlocks.clear()
		} else if (airburstMode) {
			// Airbursts disturb only the surface skin, leaving the deeper ground intact.
			val surfaces = HashMap<Int2, Int?>()
			mutableBlocks.removeIf { pos ->
				val column = Int2(pos.x, pos.z)
				val surfaceHeight = if (surfaces.containsKey(column)) {
					surfaces[column]
				} else {
					level.chunkSource.getChunkNow(pos.x shr 4, pos.z shr 4)
						?.let { it.getHeight(Heightmap.Types.WORLD_SURFACE, pos.x and 15, pos.z and 15) + 1 }
						.also { surfaces[column] = it }
				}
				!BlastMath.keepsAirburstSurfaceBlock(pos.y, surfaceHeight)
			}
		}
		val cell = BlastMath.cellOf(centerArr)
		val chunkSource = level.chunkSource
		val mPos = BlockPos.MutableBlockPos()
		var cachedChunkKey = Long.MIN_VALUE
		var cachedChunk: LevelChunk? = null
		val fastBlockName: (Int3) -> String = { p ->
			val ck = net.minecraft.world.level.ChunkPos.asLong(p.x shr 4, p.z shr 4)
			val ch = if (ck == cachedChunkKey) cachedChunk else {
				cachedChunkKey = ck
				chunkSource.getChunkNow(p.x shr 4, p.z shr 4).also { cachedChunk = it }
			}
			if (ch == null || p.y !in level.minBuildHeight until level.maxBuildHeight) ""
			else WorldOps.blockName(ch.getBlockState(mPos.set(p.x, p.y, p.z)))
		}

		val (folded, foldedWorth) = BlastMath.tntCluster(cell, BlastConfig.get().maxFold, fastBlockName)
		val clusterTopY = if (folded.isNotEmpty()) {
			BlastMath.boundsOf(folded, cell).second.y
		} else {
			cell.y
		}
		val buried = BlastMath.isBuriedBlast(cell, clusterTopY, fastBlockName)
		if (folded.isNotEmpty()) {
			WorldOps.removeBlocksNoNotify(level, folded)
		}

		val tuning = BlastConfig.get()
		val added = min(ownYield + foldedWorth.toFloat(), BlastConstants.MAX_YIELD)
		if (buried) {
			BurialBlastEffects.onBuriedBlast(level, cell, clusterTopY, BlastMath.visualSize(added, tuning))
		}
		val deferVanillaFromSource = source is PrimedTnt
		val existing = blasts.firstOrNull {
			BlastMath.sameAirburstMode(it.airburst, airburstMode) &&
				it.noCrater == noCraterMode &&
				it.profile == profileMode &&
				NuclearWinter.isNuclearShock(it.shock) == NuclearWinter.isNuclearShock(shock) &&
				BlastMath.joins(it, dimension, centerArr)
		}
		if (existing != null) {
			existing.yieldTnt = min(existing.yieldTnt + added, BlastConstants.MAX_YIELD)
			existing.size = BlastMath.visualSize(existing.yieldTnt, tuning)
			existing.big = existing.big || existing.yieldTnt > BlastConstants.BIG_YIELD
			existing.deferVanillaHit = existing.deferVanillaHit || existing.big || deferVanillaFromSource
			if (existing.big && tuning.deferredChunks) {
				val data = DeferredBlastData.get(level)
				val shockSize = BlastMath.shockSize(existing.size, existing.shock)
				if (existing.deferredUid <= 0L) {
					existing.deferredUid = data.recordNew(
						existing.id,
						existing.center,
						existing.yieldTnt,
						shockSize,
						tuning,
						existing.buried,
						existing.airburst,
						existing.noCrater,
						existing.profile,
						NuclearWinter.isNuclearBlast(existing),
					).uid
				} else {
					data.updateExisting(
						existing.deferredUid,
						existing.yieldTnt,
						shockSize,
						tuning,
						existing.airburst,
						existing.noCrater,
						existing.profile,
						NuclearWinter.isNuclearBlast(existing),
					)
				}
			}
			if (BlastMath.digsOver(existing, centerArr)) {
				mutableBlocks.clear()
			}
			StrikeChunkHolds.onBlast(source, existing.id)
			BlastEffects.onBlastUpdated(level, existing)
			TsunamiEngine.onBlastMerged(level, existing)
			return DetonateOutcome(mutableBlocks, existing.yieldTnt, existing.big, existing.deferVanillaHit)
		}

		val big = added > BlastConstants.BIG_YIELD
		val deferVanillaHit = big || deferVanillaFromSource
		if (!big && mutableBlocks.isNotEmpty()) {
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

		val blockCoords = if (big) emptyList() else mutableBlocks.map { Int3(it.x, it.y, it.z) }
		val power = max(
			BlastMath.reach(centerArr, blockCoords),
			(BlastMath.craterRadius(added, tuning, profileMode) * 0.6).toFloat()
		)
		val size = BlastMath.visualSize(added, tuning)
		val seed = BlastMath.unit(BlastMath.mix(cell, 77uL), 1uL).toFloat()
		val ground = if (noCraterMode) {
			null
		} else {
			BlastMath.groundUnder(centerArr) { p -> WorldOps.blockName(level, p.x, p.y, p.z) }
		}

		val trails = mutableListOf<Trail>()
		val crumbs = mutableListOf<BlockState>()
		val air = Blocks.AIR.defaultBlockState()
		val kept = if (big) ArrayList<BlockPos>(0) else ArrayList(mutableBlocks)
		val maxDebris = if (buried) BlastConstants.MAX_DEBRIS * 2 else BlastConstants.MAX_DEBRIS
		val effectivePercent = if (buried) (tuning.debrisPercent * 2).coerceAtMost(100) else tuning.debrisPercent
		var thrown = 0
		var groundDustCount = 0

		if (!big) {
			val seenCols = HashSet<Long>()
			for (pos in mutableBlocks) {
				val colKey = (pos.x.toLong() shl 32) or (pos.z.toLong() and 0xFFFF_FFFFL)
				if (seenCols.add(colKey)) {
					BlastDestruction.recordBaselineIfAbsent(level, pos.x, pos.z)
				}
				if (crumbs.size >= 3) continue
				val st = WorldOps.blockState(level, pos.x, pos.y, pos.z) ?: continue
				if (st.isAir || !st.fluidState.isEmpty || WorldOps.isIndestructible(st)) continue
				if (!crumbs.contains(st)) {
					crumbs.add(st)
				}
			}
		} else if (!noCraterMode) {
			val maxRim = BlastMath.maxSingleRimHeight(BlastMath.craterRadius(added, tuning, profileMode))
			// Sample blocks near the core for initial debris trails & burst crumbs (mutableBlocks is withheld so carve runs per tick).
			val fallbackCrumbs = mutableListOf<BlockState>()
			outer@ for (dy in 2 downTo -2) {
				for (dx in -3..3) {
					for (dz in -3..3) {
						val bx = cell.x + dx
						val by = cell.y + dy
						val bz = cell.z + dz
						val origState = WorldOps.blockState(level, bx, by, bz) ?: continue
						if (origState.isAir || !origState.fluidState.isEmpty || WorldOps.isIndestructible(origState)) continue
						if (fallbackCrumbs.size < 3 && !fallbackCrumbs.contains(origState)) {
							fallbackCrumbs.add(origState)
						}
						if (trails.size >= BlastConstants.MAX_TRAILS) {
							if (crumbs.size >= 3) break@outer
							continue
						}
						val p = Int3(bx, by, bz)
						val roll = BlastMath.mix(p, 0uL)
						val name = WorldOps.blockName(origState)
						val canThrowMaterial = !BlastMath.isFoliage(name) &&
							(if (buried) BlastMath.isDebris(name) else BlastMath.isLightBlock(name))
						if (!canThrowMaterial || thrown >= maxDebris || !BlastMath.shouldThrowDebris(added, roll, effectivePercent)) {
							if (groundDustCount < 8 && !canThrowMaterial && (roll and 31uL) == 0uL) {
								BlastEffects.onGroundDust(level, origState, bx + 0.5, by.toDouble(), bz + 0.5, 1.2)
								groundDustCount++
							}
							continue
						}
						val thrownName = BlastMath.baked(name)
						val thrownState = thrownName?.let { WorldOps.stateOf(it) } ?: continue
						BlastDestruction.recordBaselineIfAbsent(level, bx, bz)
						if (!WorldOps.setBlockStandard(level, bx, by, bz, air)) continue
						val fx = bx.toDouble() + 0.5
						val fy = by.toDouble()
						val fz = bz.toDouble() + 0.5
						val vel = BlastMath.debrisVelocity(centerArr, p, power.toDouble(), roll, added, tuning.maxThrowSpeed, profileMode)
						if (WorldOps.spawnFallingBlock(level, thrownState, fx, fy, fz, vel[0], vel[1], vel[2], dropItem = true, hurts = false, maxSingleRim = maxRim)) {
							thrown++
							if (trails.size < BlastConstants.MAX_TRAILS) {
								trails.add(Trail(fx, fy + 0.5, fz, vel[0], vel[1], vel[2], 0))
							}
							if (crumbs.size < 3 && !crumbs.contains(thrownState)) {
								crumbs.add(thrownState)
							}
						} else {
							WorldOps.setBlockStandard(level, bx, by, bz, origState)
						}
					}
				}
			}
			for (st in fallbackCrumbs) {
				if (crumbs.size >= 3) break
				if (!crumbs.contains(st)) crumbs.add(st)
			}
		}

		BlastEffects.onBlastBurst(level, centerArr, power, size, crumbs)

		val scorch = if (tuning.scorch && ground != null && !big) {
			BlastMath.scorchColumns(centerArr, power).toMutableList()
		} else {
			mutableListOf()
		}

		if (blasts.size >= BlastConstants.MAX_BLASTS) {
			// Drop the oldest small blast first: a TNT field lit by a nuke's shock must not evict the nuke mid-sweep.
			val evicted = blasts.removeAt(blasts.indexOfFirst { !it.big }.coerceAtLeast(0))
			forgetEffect(evicted.id)
			UnderwaterBlastEffects.onBlastRemoved(evicted.id)
		}
		val deferredUid = if (big && tuning.deferredChunks) {
			DeferredBlastData.get(level).recordNew(
				nextBlastId,
				centerArr,
				added,
				BlastMath.shockSize(size, shock),
				tuning,
				buried,
				airburstMode,
				noCraterMode,
				profileMode,
				NuclearWinter.isNuclearShock(shock),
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
			deferVanillaHit = deferVanillaHit,
			airburst = airburstMode,
			shock = shock,
			noCrater = noCraterMode,
			profile = profileMode,
		)
		blasts.add(blast)
		StrikeChunkHolds.onBlast(source, blast.id)
		BlastEffects.onBlastCreated(level, blast, crumbs)
		// Only the four nuclear devices (Ivy Mike, Castle Bravo, RDS-37, Mk 16) carry MOAB_SHOCK; conventional bombs/TNT never leave fallout.
		if (NuclearWinter.isNuclearShock(shock)) {
			FalloutEngine.onNuclearBlast(level, centerArr, added)
		}
		UnderwaterBlastEffects.onBlastCreated(level, blast)
		TsunamiEngine.trySpawnFromBlast(level, blast)
		WorldOps.debug { "detonate dim=$dimension yield=$added big=$big buried=$buried folded=${folded.size} thrown=$thrown" }
		return DetonateOutcome(kept, added, big, deferVanillaHit)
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
			b.dimension == dim && b.deferVanillaHit && b.ticks == 0 && (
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
		pendingDeferVanilla: Boolean,
	): Vec3 {
		if (entity.id in followedTntIds()) {
			return Vec3.ZERO
		}
		val dim = WorldOps.dimensionId(level)
		val centerArr = doubleArrayOf(center.x, center.y, center.z)
		val matched = blasts
			.filter { it.dimension == dim && it.ticks <= BlastConstants.MERGE_TICKS }
			.firstOrNull { BlastMath.distance(it.center, centerArr) <= BlastMath.craterRadius(it.yieldTnt, profile = it.profile) + 6.0 }
		val deferVanilla = matched?.deferVanillaHit ?: pendingDeferVanilla
		if (deferVanilla) {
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

	fun onLevelTick(level: ServerLevel, deadlineNs: Long = System.nanoTime() + BlastConstants.TOTAL_MOD_TICK_BUDGET_NS) {
		BlastPerfProfiler.measure(BlastPerfProfiler.Stage.GLASS) {
			BlastDestruction.tickShardSounds(level)
		}
		WorldOps.tickTrackedDebrisImpacts(level)
		val dimension = WorldOps.dimensionId(level)
		val tuning = BlastConfig.get()
		val active = mutableListOf<BlastState>()
		for (b in blasts) {
			if (b.dimension != dimension) continue
			b.ticks += 1
			active.add(b)
			UnderwaterBlastEffects.onBlastTick(level, b)
		}
		if (active.isEmpty()) return

		val viewers = level.players().map { CinematicSessions.viewPos(it).let { v -> doubleArrayOf(v.x, v.y, v.z) } }
		val followedTnt = followedTntIds()
		val tickEnterNs = System.nanoTime()
		val budget = GlobalBlastBudget.beginTick(deadlineNs)
		val busyBig = active.count { it.big && !it.passesDone }.coerceAtLeast(1)
		val effectiveBudgetMs = max(1.0, ((deadlineNs - tickEnterNs).coerceAtLeast(1_000_000L) / 1_000_000.0) / busyBig)
		val budgetMs = min(tuning.tickBudgetMs.toDouble() / busyBig, effectiveBudgetMs)
		val startOffset = GlobalBlastBudget.nextOffset(dimension, active.size)
		var processedBlasts = 0

		for (stepIdx in active.indices) {
			val b = active[(startOffset + stepIdx) % active.size]
			processedBlasts++
			val jobStart = System.nanoTime()
			val lap = LongArray(8)
			var lapAt = jobStart
			fun lap(i: Int) {
				if (!WorldOps.debugOn) return
				val now = System.nanoTime()
				lap[i] += now - lapAt
				lapAt = now
			}

			val scorchCols = if (b.ticks >= 3 && b.scorch.isNotEmpty() && budget.hasTime()) {
				val take = min(b.scorch.size, BlastConstants.SCORCH_PER_TICK)
				val fromIdx = b.scorch.size - take
				val slice = b.scorch.subList(fromIdx, b.scorch.size).toList()
				b.scorch.subList(fromIdx, b.scorch.size).clear()
				slice
			} else {
				emptyList()
			}

			val base = b.origin()
			BlastEffects.onPlumeTick(level, b.ticks, base, b.power, b.size)
			if (b.ground != null) {
				BlastEffects.onDustRing(level, b.id, b.ticks, base, b.size)
			}
			BlastEffects.onTrailTick(level, b.trails)
			if (scorchCols.isNotEmpty()) {
				BlastPerfProfiler.measure(BlastPerfProfiler.Stage.SCORCH) {
					BlastDestruction.scorchColumns(level, b, scorchCols, budget.deadlineNs)
				}
			}
			lap(0)

			val speed = BlastMath.shockSpeed(b.size).toDouble()
			val front = speed * b.ticks.toDouble() / 20.0
			val radius = BlastMath.craterRadius(b.yieldTnt, tuning, b.profile)
			val carveEnd = radius * 1.1
			val scorchStart = BlastMath.surfacePassStart(radius, b.noCrater)
			val scorchEnd = BlastMath.scorchEnd(b.yieldTnt, tuning, b.profile)
			val liftStart = BlastMath.surfacePassStart(radius, b.noCrater)
			val liftTo = BlastMath.liftsTo(b.yieldTnt, BlastMath.shockSize(b.size, b.shock), tuning)
			val rimStart = radius * BlastConstants.RIM_START
			val rimTo = BlastMath.rimReach(b.yieldTnt, tuning, b.profile)
			val fireStart = radius * 0.9
			val fireTo = BlastMath.firesTo(b.yieldTnt, BlastMath.shockSize(b.size, b.shock), tuning, b.profile)
			var ranRingWork = false

			if (b.noCrater) {
				b.carved = carveEnd
				b.rimmed = rimTo
			} else if (b.big && b.carved < carveEnd && budget.ringColumnsRemaining > 0.0 && budget.hasTime()) {
				val prev = b.carved
				val cap = GlobalBlastBudget.carveColumnsCap(radius, budget.ringColumnsRemaining, b.workScale)
				val to = BlastMath.cappedRing(prev, min(front, carveEnd), cap)
				b.carved = to
				if (to > prev) {
					ranRingWork = true
					budget.consumeRingColumns(prev, to)
					if (budget.ejectaRemaining > 0) {
						val thrown = BlastPerfProfiler.measure(BlastPerfProfiler.Stage.EJECTA) {
							BlastDestruction.ejecta(level, b, prev, to, budget.ejectaRemaining)
						}
						budget.ejectaRemaining = max(0, budget.ejectaRemaining - 1)
						addImpacts(b, thrown)
					}
					BlastPerfProfiler.measure(BlastPerfProfiler.Stage.CARVE) {
						BlastDestruction.carve(level, dimension, b, prev, to)
					}
					DeferredBlastEngine.onLivePassAdvanced(level, b, DeferredBlastMath.PASS_CARVE, prev, to, 0.0, carveEnd)
				}
			}
			lap(1)

			if (tuning.scorch && b.big && b.scorched < scorchEnd && budget.ringColumnsRemaining > 0.0 && budget.hasTime()) {
				val prev = b.scorched
				val from = max(prev, scorchStart)
				val cap = GlobalBlastBudget.passColumnsCap(budget.ringColumnsRemaining, b.workScale)
				val to = BlastMath.cappedRing(prev, min(front, scorchEnd), cap)
				b.scorched = to
				if (to > from) {
					ranRingWork = true
					budget.consumeRingColumns(from, to)
					BlastPerfProfiler.measure(BlastPerfProfiler.Stage.SCORCH) {
						BlastDestruction.scorchRing(level, b, from, to)
					}
					DeferredBlastEngine.onLivePassAdvanced(level, b, DeferredBlastMath.PASS_SCORCH, prev, to, scorchStart, scorchEnd)
				}
			}
			lap(2)

			val dug = if (b.carved >= carveEnd) Double.POSITIVE_INFINITY else b.carved
			if (!b.noCrater && b.big && b.rimmed < rimTo && budget.ringColumnsRemaining > 0.0 && budget.hasTime()) {
				val prev = b.rimmed
				val from = max(prev, rimStart)
				val cap = GlobalBlastBudget.passColumnsCap(budget.ringColumnsRemaining, b.workScale)
				val to = BlastMath.cappedRing(from, min(min(front, dug), rimTo), cap)
				b.rimmed = to
				if (to > from) {
					ranRingWork = true
					budget.consumeRingColumns(from, to)
					BlastPerfProfiler.measure(BlastPerfProfiler.Stage.RIM) {
						BlastDestruction.rim(level, b, from, to)
					}
					DeferredBlastEngine.onLivePassAdvanced(level, b, DeferredBlastMath.PASS_RIM, prev, to, rimStart, rimTo)
				}
			}
			lap(3)

			val slump = !b.noCrater && b.big && dug.isInfinite() && radius >= 6.0 &&
				b.slumped < BlastMath.slumpTicks(radius) && budget.slumpTriesRemaining > 0 && budget.hasTime()
			if (slump) {
				b.slumped += 1
				val used = BlastPerfProfiler.measure(BlastPerfProfiler.Stage.SLUMP) {
					BlastDestruction.slump(level, b, budget.slumpTriesRemaining, budget.deadlineNs)
				}
				budget.slumpTriesRemaining = max(0, budget.slumpTriesRemaining - used)
			}
			lap(4)

			// Shock shadow: march the terrain rays a little ahead of every shock pass, so hills and buildings are
			// read before the front knocks them down.
			val shadow = StructuralShock.shadowOf(level, b, tuning)
			if (shadow != null && budget.hasTime()) {
				val ahead = max(front, max(b.shockReached, b.lifted)) + 24.0
				BlastPerfProfiler.measure(BlastPerfProfiler.Stage.SHOCKWAVE) {
					shadow.prewarm(ahead.toInt(), budget.deadlineNs)
				}
			}

			if (b.big && b.yieldTnt >= tuning.liftYield && b.lifted < liftTo &&
				budget.liftColumnsRemaining > 0.0 && budget.hasTime()
			) {
				val prev = b.lifted
				val from = max(prev, liftStart)
				val cap = GlobalBlastBudget.liftColumnsCap(budget.liftColumnsRemaining, b.workScale)
				val to = BlastMath.cappedRing(from, min(front, liftTo), cap)
				b.lifted = to
				if (to > from) {
					ranRingWork = true
					budget.consumeLiftColumns(from, to)
					val thrown = BlastPerfProfiler.measure(BlastPerfProfiler.Stage.LIFT) {
						BlastDestruction.lift(level, viewers, b, from, to)
					}
					addImpacts(b, thrown)
					DeferredBlastEngine.onLivePassAdvanced(level, b, DeferredBlastMath.PASS_LIFT, prev, to, liftStart, liftTo)
				}
			}
			lap(5)

			if (tuning.fire && b.big && b.yieldTnt >= BlastConstants.FIRE_YIELD && b.fired < fireTo &&
				budget.fireColumnsRemaining > 0.0 && budget.hasTime()
			) {
				val prev = b.fired
				val from = max(prev, fireStart)
				val cap = GlobalBlastBudget.fireColumnsCap(budget.fireColumnsRemaining, b.workScale)
				val to = BlastMath.cappedRing(from, min(front, fireTo), cap)
				b.fired = to
				if (to > from) {
					ranRingWork = true
					budget.consumeFireColumns(from, to)
					BlastPerfProfiler.measure(BlastPerfProfiler.Stage.FIRE) {
						BlastDestruction.ignite(level, b, from, to, budget.deadlineNs)
					}
					DeferredBlastEngine.onLivePassAdvanced(level, b, DeferredBlastMath.PASS_IGNITE, prev, to, fireStart, fireTo)
				}
			}
			lap(6)

			b.passesDone = b.carved >= carveEnd &&
				(b.yieldTnt < tuning.liftYield || b.lifted >= liftTo) &&
				b.rimmed >= rimTo &&
				(!tuning.scorch || b.scorched >= scorchEnd) &&
				(!(tuning.fire && b.yieldTnt >= BlastConstants.FIRE_YIELD) || b.fired >= fireTo)

			val computedFront = if (b.big) {
				ShockSync.heldFront(
					front,
					ShockSync.destructionFront(
						front,
						listOf(
							doubleArrayOf(0.0, carveEnd, b.carved),
							doubleArrayOf(liftStart, if (b.yieldTnt >= tuning.liftYield) liftTo else 0.0, b.lifted),
							doubleArrayOf(rimStart, rimTo, b.rimmed),
						),
					),
					speed,
				)
			} else {
				front
			}
			b.destructionFront = max(b.destructionFront, computedFront)

			val range = BlastMath.destructionShockRange(b.yieldTnt, b.size, b.shock, tuning)
			val shockFront = ShockSync.entityShockFront(speed, b.ticks, b.destructionFront, range, b.shockReached)
			if (shockFront != null && budget.hasTime()) {
				BlastPerfProfiler.measure(BlastPerfProfiler.Stage.SHOCKWAVE) {
					val previousShockFront = b.shockReached
					val shockDeadline = if (shockFront < range) budget.deadlineNs else Long.MAX_VALUE
					val reached = BlastDestruction.shockwave(level, b, shockFront, followedTnt, shockDeadline)
					b.hit.addAll(reached)
					WaveReactions.advance(level, b, previousShockFront, shockFront, followedTnt, budget.deadlineNs)
					b.shockReached = shockFront
				}
			}
			if (b.profile == BlastProfile.THERMOBARIC && b.suctions.isNotEmpty()) {
				BlastPerfProfiler.measure(BlastPerfProfiler.Stage.SHOCKWAVE) {
					BlastDestruction.tickSuction(level, b)
				}
			}
			// Claude M31: windows shatter with the shock front, out to the end of the shock range.
			// A calibrated profile (the MOAB) keeps the window front running past the structural shock range.
			val glassTo = if (b.shock.id == ShockProfile.STANDARD.id) {
				b.shockReached
			} else {
				min(BlastMath.glassRange(b.yieldTnt, b.size, b.shock, tuning), max(b.shockReached, front))
			}
			if (b.glassReached < glassTo && budget.glassSectionsRemaining > 0 && budget.hasTime()) {
				val prevGlass = b.glassReached
				val nextGlass = BlastPerfProfiler.measure(BlastPerfProfiler.Stage.GLASS) {
					BlastDestruction.shatterWindows(
						level, b, prevGlass, glassTo, budget.deadlineNs, budget.glassSectionsRemaining
					)
				}
				b.glassReached = nextGlass
				if (nextGlass <= prevGlass) {
					budget.glassSectionsRemaining = 0
				} else {
					budget.glassSectionsRemaining = max(0, budget.glassSectionsRemaining - 16)
				}
			}
			// The shock front against buildings: walls give way where the push beats them, and what loses its
			// support comes down through StructuralCollapse.
			val structTo = min(StructuralShock.reach(b, tuning), b.shockReached)
			if (b.structReached < structTo && budget.hasTime()) {
				b.structReached = BlastPerfProfiler.measure(BlastPerfProfiler.Stage.GLASS) {
					StructuralShock.sweep(level, b, viewers, b.structReached, structTo, budget.deadlineNs)
				}
			}
			lap(7)

			if (b.big && ranRingWork) adaptWorkScale(b, (System.nanoTime() - jobStart) / 1_000_000.0, budgetMs)
			if (WorldOps.debugOn && b.big && b.ticks <= 400) {
				val ms = (System.nanoTime() - jobStart) / 1_000_000.0
				WorldOps.debug {
					"perf blast=${b.id} t=${b.ticks} front=%.1f carved=%.1f lifted=%.1f rimmed=%.1f scale=%.3f ms=%.2f [%s]".format(
						front, b.carved, b.lifted, b.rimmed, b.workScale, ms,
						listOf("fx", "carve", "scorch", "rim", "slump", "lift", "fire", "shock").indices.joinToString(" ") { i ->
							listOf("fx", "carve", "scorch", "rim", "slump", "lift", "fire", "shock")[i] + "=" + (lap[i] / 100_000) / 10.0
						},
					)
				}
			}
			if (!budget.hasTime()) break
		}
		GlobalBlastBudget.advanceOffset(dimension, processedBlasts, active.size)

		if (budget.hasTime()) {
			BlastPerfProfiler.measure(BlastPerfProfiler.Stage.IMPACTS) {
				processDueImpacts(level, active, budget.impactsRemaining, budget.deadlineNs)
			}
		}
		BlastEffects.sendSync(level, active)
		val expired = blasts.filter {
			val destRange = BlastMath.destructionShockRange(it.yieldTnt, it.size, it.shock, tuning)
			val gRange = BlastMath.glassRange(it.yieldTnt, it.size, it.shock, tuning)
			val shockDone = it.shockReached >= destRange - 1e-3 &&
				it.glassReached >= min(gRange, it.shockReached) - 1e-3 &&
				it.structReached >= min(StructuralShock.reach(it, tuning), it.shockReached) - 1e-3
			val remove = it.dimension == dimension && it.impacts.isEmpty() && it.suctions.isEmpty() && it.ticks > BlastMath.lifeTicks(it.size) &&
				((!it.big && shockDone) || (it.passesDone && shockDone) || it.ticks > BlastMath.lifeTicks(it.size) * 3)
			if (remove) forgetEffect(it.id)
			remove
		}
		if (expired.isNotEmpty()) {
			val expiredIds = expired.mapTo(HashSet()) { it.id }
			blasts.removeAll { it.id in expiredIds }
			expiredIds.forEach(UnderwaterBlastEffects::onBlastRemoved)
		}
	}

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
		if (!blast.big || incoming.isEmpty()) return
		val room = (BlastConstants.MAX_IMPACTS - blast.impacts.size).coerceAtLeast(0)
		if (room > 0) {
			for (impact in incoming.asSequence().filter(BlastMath::isLargeDebrisImpact).take(room)) {
				if (blast.impacts.none { it === impact }) blast.impacts.add(impact)
			}
		}
	}

	internal fun reservePendingImpact(blast: BlastState, predicted: dev.realistictnt.core.Impact): dev.realistictnt.core.Impact? {
		if (!blast.big || !BlastMath.isLargeDebrisImpact(predicted)) return null
		val pending = predicted.copy(due = Int.MAX_VALUE)
		addImpacts(blast, listOf(pending))
		return pending.takeIf { queued -> blast.impacts.any { it === queued } }
	}

	fun confirmPendingImpact(
		blastId: Long,
		dimension: String,
		pending: dev.realistictnt.core.Impact,
		x: Double,
		y: Double,
		z: Double,
	): Boolean {
		val blast = blasts.firstOrNull { it.id == blastId && it.dimension == dimension } ?: return false
		val index = blast.impacts.indexOfFirst { it === pending }
		if (index < 0) return false
		blast.impacts[index] = dev.realistictnt.core.Impact(blast.ticks, x, y, z, pending.radius)
		return true
	}

	fun cancelPendingImpact(blastId: Long, dimension: String, pending: dev.realistictnt.core.Impact) {
		blasts.firstOrNull { it.id == blastId && it.dimension == dimension }?.impacts?.removeAll { it === pending }
	}

	private fun processDueImpacts(
		level: ServerLevel,
		active: List<BlastState>,
		maxImpacts: Int = BlastConstants.MAX_IMPACTS_PER_LEVEL_TICK,
		deadlineNs: Long = Long.MAX_VALUE,
	) {
		if (active.isEmpty() || maxImpacts <= 0 || System.nanoTime() >= deadlineNs) return
		var remaining = min(BlastConstants.MAX_IMPACTS_PER_LEVEL_TICK, maxImpacts)
		val start = (level.gameTime % active.size).toInt()
		for (offset in active.indices) {
			if (remaining <= 0 || System.nanoTime() >= deadlineNs) break
			val blast = active[(start + offset) % active.size]
			val due = ArrayList<dev.realistictnt.core.Impact>(BlastConstants.MAX_IMPACTS_PER_BLAST_TICK)
			val waiting = ArrayList<dev.realistictnt.core.Impact>(blast.impacts.size)
			val perBlastLimit = min(BlastConstants.MAX_IMPACTS_PER_BLAST_TICK, remaining)
			for (impact in blast.impacts) {
				if (impact.due <= blast.ticks && due.size < perBlastLimit) due.add(impact) else waiting.add(impact)
			}
			blast.impacts.clear()
			blast.impacts.addAll(waiting)
			if (due.isNotEmpty()) {
				BlastDestruction.impacts(level, due)
				remaining -= due.size
			}
		}
	}

	private fun forgetEffect(id: Long) {
		WaveReactions.forget(id)
		BlastEffects.forget(id)
	}

	fun onLevelUnload(level: ServerLevel) {
		val dim = WorldOps.dimensionId(level)
		blasts.removeAll {
			if (it.dimension != dim) return@removeAll false
			forgetEffect(it.id)
			true
		}
		UnderwaterBlastEffects.onLevelUnload(level)
		BlastDestruction.clearLevel(level)
		GlobalBlastBudget.clearDimension(dim)
		WorldOps.clearDimension(dim)
	}

	fun onServerStopping() {
		blasts.forEach { forgetEffect(it.id) }
		blasts.clear()
		UnderwaterBlastEffects.onServerStopping()
		BlastDestruction.clearAll()
		GlobalBlastBudget.clear()
		WorldOps.clearAll()
	}

	fun onChunkUnload(level: ServerLevel, chunk: LevelChunk) {
		UnderwaterBlastEffects.onChunkUnload(level, chunk)
	}
}
