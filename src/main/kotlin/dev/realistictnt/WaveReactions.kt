package dev.realistictnt

import dev.realistictnt.core.BlastMath
import dev.realistictnt.core.BlastState
import dev.realistictnt.core.Int3
import dev.realistictnt.mixin.ServerLevelEntityManagerAccessor
import net.minecraft.server.level.ServerLevel
import net.minecraft.util.AbortableIterationConsumer
import net.minecraft.util.Continuation
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.boss.enderdragon.EndCrystal
import net.minecraft.world.entity.item.PrimedTnt
import net.minecraft.world.entity.monster.Creeper
import net.minecraft.world.level.chunk.LevelChunk
import net.minecraft.world.level.gamerules.GameRules
import net.minecraft.world.level.entity.EntityTypeTest
import net.minecraft.world.level.entity.LevelEntityGetter
import net.minecraft.world.level.ChunkPos
import net.minecraft.world.phys.AABB
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Bounded, loaded-section-only reactions as the physical shock front crosses the shell.
 * Each call covers only this tick's interval; work beyond its budgets is dropped, never queued late.
 */
object WaveReactions {
	const val MAX_REACTION_RANGE: Double = 32.0
	private const val BLOCK_STATE_CHECKS_PER_TICK = 16_384
	private const val SECTION_PALETTE_CHECKS_PER_TICK = 64
	private const val ENTITY_TYPE_QUERIES_PER_TICK = 64
	private const val ENTITY_CHECKS_PER_TICK = 64
	private const val ENTITY_CANDIDATES_PER_TYPE_SECTION = 8
	private const val ENTITY_REACTIONS_PER_TICK = 32
	private const val MAX_DEDUPED_ENTITIES_PER_BLAST = 512
	private const val TNT_BLOCKS_PER_TICK = 16
	private const val TNT_FUSE_TICKS = 12

	private data class SectionTarget(val chunkX: Int, val chunkZ: Int, val sectionY: Int)

	private data class Sweep(
		val from: Double,
		val to: Double,
		val sections: List<SectionTarget>,
		var blockSection: Int = 0,
		var blockIndex: Int = 0,
		var blockPaletteChecked: Boolean = false,
		var entitySection: Int = 0,
		val chunks: MutableMap<Long, LevelChunk?> = HashMap(),
	)

	private val reactedEntities = HashMap<Long, MutableSet<Int>>()

	fun advance(
		level: ServerLevel,
		blast: BlastState,
		previousFront: Double,
		front: Double,
		followedTnt: Set<Int>,
		deadlineNs: Long = Long.MAX_VALUE,
	) {
		if (System.nanoTime() >= deadlineNs) return
		val interval = crossingInterval(previousFront, front) ?: return
		val sweep = Sweep(interval.first, interval.second, shellSections(level, blast.center, interval.first, interval.second))
		var paletteChecks = 0
		var blockChecks = 0
		var blocksLit = 0
		var entityQueries = 0
		var entityChecks = 0
		var entityReactions = 0
		val seenEntities = reactedEntities.getOrPut(blast.id) { HashSet() }

		if (!level.gameRules.get(GameRules.TNT_EXPLODES)) {
			sweep.blockSection = sweep.sections.size
		} else {
			blockScan@ while (sweep.blockSection < sweep.sections.size &&
				paletteChecks < SECTION_PALETTE_CHECKS_PER_TICK &&
				blockChecks < BLOCK_STATE_CHECKS_PER_TICK && blocksLit < TNT_BLOCKS_PER_TICK &&
				System.nanoTime() < deadlineNs) {
				val target = sweep.sections[sweep.blockSection]
				val chunk = loadedChunk(level, sweep, target)
				if (chunk == null) {
					nextBlockSection(sweep)
					continue
				}
				val section = section(chunk, target) ?: run {
					nextBlockSection(sweep)
					continue
				}
				if (!sweep.blockPaletteChecked) {
					paletteChecks++
					sweep.blockPaletteChecked = true
					if (!section.getStates().maybeHas(::isTnt)) {
						nextBlockSection(sweep)
						continue
					}
				}
				while (sweep.blockIndex < 4096 && blockChecks < BLOCK_STATE_CHECKS_PER_TICK && blocksLit < TNT_BLOCKS_PER_TICK) {
					val index = sweep.blockIndex++
					blockChecks++
					val localX = index and 15
					val localZ = (index shr 4) and 15
					val localY = (index shr 8) and 15
					val x = target.chunkX * 16 + localX
					val y = target.sectionY * 16 + localY
					val z = target.chunkZ * 16 + localZ
					val dx = x + 0.5 - blast.center[0]
					val dy = y + 0.5 - blast.center[1]
					val dz = z + 0.5 - blast.center[2]
					if (!crossed(sweep.from, sweep.to, sqrt(dx * dx + dy * dy + dz * dz))) continue
					val state = section.getBlockState(localX, localY, localZ)
					val worth = tntWorth(state) ?: continue
					val fuse = TNT_FUSE_TICKS + (BlastMath.mix(Int3(x, y, z), blast.id.toULong()) % 8uL).toInt()
					val primed = FuseController.withFixedFuseSuppress {
						WorldOps.lightValuedBlock(level, Int3(x, y, z), state, worth, fuse, true)
					}
					if (primed != null) blocksLit++
				}
				if (sweep.blockIndex >= 4096) nextBlockSection(sweep)
				else break@blockScan
			}
		}

		val entityGetter = (level as ServerLevelEntityManagerAccessor).getRealisticTntEntityManager().getEntityGetter()
		while (sweep.entitySection < sweep.sections.size && entityQueries + 3 <= ENTITY_TYPE_QUERIES_PER_TICK &&
			entityChecks < ENTITY_CHECKS_PER_TICK && entityReactions < ENTITY_REACTIONS_PER_TICK &&
			System.nanoTime() < deadlineNs) {
			val target = sweep.sections[sweep.entitySection]
			val chunk = loadedChunk(level, sweep, target)
			if (chunk == null || section(chunk, target) == null) {
				sweep.entitySection++
				continue
			}
			val box = sectionBox(target)
			entityQueries += 3
			val tntQuery = querySection(entityGetter, PrimedTnt::class.java, box, target, sweep, blast, followedTnt, seenEntities,
				entityChecks, entityReactions) { it.fuse = min(it.fuse, TNT_FUSE_TICKS) }
			entityChecks += tntQuery.checks
			entityReactions += tntQuery.reactions
			if (entityChecks < ENTITY_CHECKS_PER_TICK && entityReactions < ENTITY_REACTIONS_PER_TICK) {
				val creeperQuery = querySection(entityGetter, Creeper::class.java, box, target, sweep, blast, followedTnt, seenEntities,
					entityChecks, entityReactions) { it.ignite() }
				entityChecks += creeperQuery.checks
				entityReactions += creeperQuery.reactions
			}
			if (entityChecks < ENTITY_CHECKS_PER_TICK && entityReactions < ENTITY_REACTIONS_PER_TICK) {
				val crystalQuery = querySection(entityGetter, EndCrystal::class.java, box, target, sweep, blast, followedTnt, seenEntities,
					entityChecks, entityReactions) { it.hurtServer(level, level.damageSources().explosion(null, null), 1.0f) }
				entityChecks += crystalQuery.checks
				entityReactions += crystalQuery.reactions
			}
			sweep.entitySection++
		}

	}

	private data class QueryResult(val checks: Int, val reactions: Int)

	private fun <T : Entity> querySection(
		getter: LevelEntityGetter<Entity>,
		type: Class<T>,
		box: AABB,
		target: SectionTarget,
		sweep: Sweep,
		blast: BlastState,
		followedTnt: Set<Int>,
		seen: MutableSet<Int>,
		checksBefore: Int,
		reactionsBefore: Int,
		react: (T) -> Unit,
	): QueryResult {
		var checked = 0
		var reacted = 0
		val checkLimit = min(ENTITY_CHECKS_PER_TICK - checksBefore, ENTITY_CANDIDATES_PER_TYPE_SECTION)
		val reactionLimit = ENTITY_REACTIONS_PER_TICK - reactionsBefore
		val candidateLimit = boundedCandidateLimit(checkLimit, reactionLimit)
		val candidates = ArrayList<T>(candidateLimit)
		getter.get(EntityTypeTest.forClass(type), box, AbortableIterationConsumer { entity ->
			if (checked >= checkLimit || candidates.size >= candidateLimit) return@AbortableIterationConsumer Continuation.ABORT
			checked++
			if (entity.isRemoved || entity.id in followedTnt || entity.id in seen) return@AbortableIterationConsumer Continuation.CONTINUE
			val entitySection = entity.blockPosition()
			if ((entitySection.x shr 4) != target.chunkX || (entitySection.z shr 4) != target.chunkZ ||
				(entitySection.y shr 4) != target.sectionY) return@AbortableIterationConsumer Continuation.CONTINUE
			val distance = BlastMath.distance(doubleArrayOf(entity.x, entity.y, entity.z), blast.center)
			if (!crossed(sweep.from, sweep.to, distance)) return@AbortableIterationConsumer Continuation.CONTINUE
			if (seen.size >= MAX_DEDUPED_ENTITIES_PER_BLAST) return@AbortableIterationConsumer Continuation.CONTINUE
			candidates.add(entity)
			Continuation.CONTINUE
		})
		// Reactions can remove entities (notably end crystals), so mutate only after iteration returns.
		for (entity in candidates) {
			if (seen.size >= MAX_DEDUPED_ENTITIES_PER_BLAST) break
			if (seen.add(entity.id)) {
				react(entity)
				reacted++
			}
		}
		return QueryResult(checked, reacted)
	}

	private fun loadedChunk(level: ServerLevel, sweep: Sweep, target: SectionTarget): LevelChunk? {
		val key = ChunkPos.pack(target.chunkX, target.chunkZ)
		if (sweep.chunks.containsKey(key)) return sweep.chunks[key]
		val chunk = level.chunkSource.getChunkNow(target.chunkX, target.chunkZ)
		sweep.chunks[key] = chunk
		return chunk
	}

	private fun section(chunk: LevelChunk, target: SectionTarget) =
		chunk.sections.getOrNull(target.sectionY - chunk.minSectionY)

	private fun nextBlockSection(sweep: Sweep) {
		sweep.blockSection++
		sweep.blockIndex = 0
		sweep.blockPaletteChecked = false
	}

	private fun shellSections(level: ServerLevel, center: DoubleArray, from: Double, to: Double): List<SectionTarget> {
		if (to <= from || to <= 0.0) return emptyList()
		val targets = ArrayList<SectionTarget>()
		val minChunkX = floor((center[0] - to) / 16.0).toInt()
		val maxChunkX = floor((center[0] + to) / 16.0).toInt()
		val minChunkZ = floor((center[2] - to) / 16.0).toInt()
		val maxChunkZ = floor((center[2] + to) / 16.0).toInt()
		val minSectionY = max(level.minY shr 4, floor((center[1] - to) / 16.0).toInt())
		val maxSectionY = min((level.maxY - 1) shr 4, floor((center[1] + to) / 16.0).toInt())
		for (chunkX in minChunkX..maxChunkX) for (chunkZ in minChunkZ..maxChunkZ) for (sectionY in minSectionY..maxSectionY) {
			val x0 = chunkX * 16.0
			val z0 = chunkZ * 16.0
			val y0 = sectionY * 16.0
			val nearestX = distanceToInterval(center[0], x0, x0 + 16.0)
			val nearestY = distanceToInterval(center[1], y0, y0 + 16.0)
			val nearestZ = distanceToInterval(center[2], z0, z0 + 16.0)
			val farthestX = max(kotlin.math.abs(center[0] - x0), kotlin.math.abs(center[0] - (x0 + 16.0)))
			val farthestY = max(kotlin.math.abs(center[1] - y0), kotlin.math.abs(center[1] - (y0 + 16.0)))
			val farthestZ = max(kotlin.math.abs(center[2] - z0), kotlin.math.abs(center[2] - (z0 + 16.0)))
			val nearest = sqrt(nearestX * nearestX + nearestY * nearestY + nearestZ * nearestZ)
			val farthest = sqrt(farthestX * farthestX + farthestY * farthestY + farthestZ * farthestZ)
			if (nearest <= to && farthest > from) targets.add(SectionTarget(chunkX, chunkZ, sectionY))
		}
		return targets
	}

	private fun sectionBox(target: SectionTarget) = AABB(
		target.chunkX * 16.0,
		target.sectionY * 16.0,
		target.chunkZ * 16.0,
		target.chunkX * 16.0 + 16.0,
		target.sectionY * 16.0 + 16.0,
		target.chunkZ * 16.0 + 16.0,
	)

	private fun distanceToInterval(value: Double, min: Double, max: Double): Double =
		when {
			value < min -> min - value
			value > max -> value - max
			else -> 0.0
		}

	private fun isTnt(state: net.minecraft.world.level.block.state.BlockState): Boolean = tntWorth(state) != null

	private fun tntWorth(state: net.minecraft.world.level.block.state.BlockState): Long? =
		BlastMath.tntWorth(net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(state.block).toString())

	internal fun effectiveRange(front: Double): Double = min(front, MAX_REACTION_RANGE)

	internal fun boundedCandidateLimit(remainingChecks: Int, remainingReactions: Int): Int =
		min(ENTITY_CANDIDATES_PER_TYPE_SECTION, min(remainingChecks, remainingReactions)).coerceAtLeast(0)

	internal fun crossingInterval(previousFront: Double, front: Double): Pair<Double, Double>? {
		val from = effectiveRange(previousFront)
		val to = effectiveRange(front)
		return if (to > from) from to to else null
	}

	internal fun crossed(from: Double, to: Double, distance: Double): Boolean = distance > from && distance <= to

	fun forget(blastId: Long) {
		reactedEntities.remove(blastId)
	}
}
