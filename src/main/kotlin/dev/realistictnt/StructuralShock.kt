package dev.realistictnt

import dev.realistictnt.core.BlastConfig
import dev.realistictnt.core.BlastConstants
import dev.realistictnt.core.BlastMath
import dev.realistictnt.core.BlastState
import dev.realistictnt.core.CollapseMath
import dev.realistictnt.core.CoverKind
import dev.realistictnt.core.GlobalBlastBudget
import dev.realistictnt.core.Int3
import dev.realistictnt.core.ShockShadowField
import dev.realistictnt.core.Tuning
import net.minecraft.core.BlockPos
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.LevelEvent
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.block.state.properties.BlockStateProperties
import net.minecraft.world.level.levelgen.Heightmap
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * The shock front against buildings, and the shadow terrain casts.
 *
 * - [shadowOf] builds the blast's [ShockShadowField] from the live heightmaps (hills, ridges and buildings shield
 *   what is behind them). Every pass that applies the shock (surface lift, windows and facades, building walls,
 *   entities) scales its push by the field's attenuation.
 * - [sweep] runs with the shock front through every built block in range (planks, bricks, concrete, wool...; never
 *   natural ground or tree trunks) and tears out what the front's push, after the shadow, can break. The holes it
 *   leaves feed [StructuralCollapse], which brings down what lost its support.
 */
object StructuralShock {
	const val SECTIONS_PER_TICK: Int = 40
	const val BREAKS_PER_TICK: Int = 900
	private const val THROWS_PER_TICK: Int = 10
	private const val FX_PER_TICK: Int = 30

	/** Break tier of every block the shock may tear out of a building (absent = never). */
	private val builtTier: java.util.IdentityHashMap<Block, Int> by lazy {
		val out = java.util.IdentityHashMap<Block, Int>()
		for (entry in BuiltInRegistries.BLOCK.entrySet()) {
			val id = entry.key.location()
			if (id.namespace != "minecraft") continue
			val path = id.path
			val name = "minecraft:$path"
			val cover = BlastMath.coverOf(name)
			if (cover.kind != CoverKind.BREAKS || cover.breakTier == BlastConstants.SOIL) continue
			if (BlastMath.isFoliage(name) || BlastMath.isWindowGlass(path)) continue
			if (CollapseMath.isNaturalGround(path) || CollapseMath.isTreeTrunk(path)) continue
			out[entry.value] = cover.breakTier
		}
		out
	}

	private val builtPredicate: java.util.function.Predicate<BlockState> by lazy {
		java.util.function.Predicate { builtTier.containsKey(it.block) }
	}

	/** Radius out to which the shock can still break the weakest built block. */
	fun reach(blast: BlastState, tuning: Tuning = BlastConfig.get()): Double {
		if (!tuning.collapse || !blast.big || blast.yieldTnt < tuning.liftYield) return 0.0
		return BlastMath.pushReach(
			blast.yieldTnt,
			BlastMath.shockSize(blast.size, blast.shock),
			tuning.breaksAt[BlastConstants.FRAGILE] * 0.9,
			tuning,
		)
	}

	/** The blast's shock shadow, built on first use. Null when shadows are off or the blast is too small to need one. */
	fun shadowOf(level: ServerLevel, blast: BlastState, tuning: Tuning = BlastConfig.get()): ShockShadowField? {
		if (!tuning.shockShadow || !blast.big) return null
		blast.shadow?.let { return it }
		val crater = BlastMath.craterRadius(blast.yieldTnt, tuning, blast.profile)
		val rim = if (blast.noCrater) 0.0 else BlastMath.rimReach(blast.yieldTnt, tuning, blast.profile)
		val start = ceil(max(max(crater * 1.1, rim), 4.0)).toInt()
		val shockSize = BlastMath.shockSize(blast.size, blast.shock)
		val far = maxOf(
			BlastMath.liftsTo(blast.yieldTnt, shockSize, tuning),
			reach(blast, tuning),
			BlastMath.destructionShockRange(blast.yieldTnt, blast.size, blast.shock, tuning),
			BlastMath.glassRange(blast.yieldTnt, blast.size, blast.shock, tuning),
		)
		val maxR = min(ceil(far).toInt() + 2, ShockShadowField.MAX_FIELD_RADIUS)
		if (maxR <= start + 2) return null
		val chunkSource = level.chunkSource
		val field = ShockShadowField(blast.center[0], blast.center[1], blast.center[2], start, maxR) { x, z ->
			val chunk = chunkSource.getChunkNow(x shr 4, z shr 4)
			if (chunk == null) {
				ShockShadowField.UNKNOWN
			} else {
				chunk.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x and 15, z and 15) + 1
			}
		}
		blast.shadow = field
		WorldOps.debug { "shadow: blast=${blast.id} start=$start max=$maxR bins=${field.bins}" }
		return field
	}

	/** Shadow attenuation for the block at (x, y, z); 1 when there is no field. */
	fun factor(blast: BlastState, x: Int, y: Int, z: Int): Double = blast.shadow?.factor(x, y, z) ?: 1.0

	/**
	 * Breaks the built blocks between [from] and [to] blocks from the blast whose push (after the shadow) beats
	 * their break threshold. Resumable like the window sweep: stops on [deadlineNs] / [maxSections] / the
	 * per-tick break cap and returns how far it got.
	 */
	fun sweep(
		level: ServerLevel,
		blast: BlastState,
		viewers: List<DoubleArray>,
		from: Double,
		to: Double,
		deadlineNs: Long = Long.MAX_VALUE,
		maxSections: Int = SECTIONS_PER_TICK,
	): Double {
		if (to <= from || maxSections <= 0 || System.nanoTime() >= deadlineNs) return from
		val tuning = BlastConfig.get()
		val effectiveTo = min(to, from + 16.0)
		if (blast.structScanTarget != effectiveTo) {
			blast.structScanTarget = effectiveTo
			blast.structScanCursor = 0
		}
		val cx = blast.center[0]
		val cy = blast.center[1]
		val cz = blast.center[2]
		val shockSize = BlastMath.shockSize(blast.size, blast.shock)
		val minY = level.minBuildHeight
		val maxY = level.maxBuildHeight - 1
		val dyMax = max(abs(minY - cy), abs(maxY + 1 - cy))
		val from2 = from * from
		val to2 = effectiveTo * effectiveTo
		val innerFlat = sqrt(max(0.0, from2 - dyMax * dyMax))
		val chunkSource = level.chunkSource
		val blastId = blast.id.toULong()
		val maxSpeed = tuning.maxThrowSpeed
		val pos = BlockPos.MutableBlockPos()
		var broken = 0
		var thrown = 0
		var fx = 0
		var sectionsScanned = 0
		val minCx = floor((cx - effectiveTo) / 16.0).toInt()
		val maxCx = floor((cx + effectiveTo) / 16.0).toInt()
		val minCz = floor((cz - effectiveTo) / 16.0).toInt()
		val maxCz = floor((cz + effectiveTo) / 16.0).toInt()
		val spanZ = maxCz - minCz + 1
		val totalChunkCells = (maxCx - minCx + 1) * spanZ
		var cellIdx = blast.structScanCursor.coerceIn(0, totalChunkCells)
		while (cellIdx < totalChunkCells) {
			if (sectionsScanned >= maxSections || broken >= BREAKS_PER_TICK || System.nanoTime() >= deadlineNs) {
				blast.structScanCursor = cellIdx
				return from
			}
			val chx = minCx + cellIdx / spanZ
			val chz = minCz + cellIdx % spanZ
			cellIdx++

			val x0 = chx * 16.0
			val nearX = max(0.0, max(x0 - cx, cx - (x0 + 16.0)))
			val farX = max(abs(x0 - cx), abs(x0 + 16.0 - cx))
			val z0 = chz * 16.0
			val nearZ = max(0.0, max(z0 - cz, cz - (z0 + 16.0)))
			val farZ = max(abs(z0 - cz), abs(z0 + 16.0 - cz))
			val near2 = nearX * nearX + nearZ * nearZ
			if (near2 > to2) continue
			if (sqrt(farX * farX + farZ * farZ) < innerFlat) continue
			val chunk = chunkSource.getChunkNow(chx, chz) ?: continue
			val sections = chunk.sections
			for (si in sections.indices) {
				if (broken >= BREAKS_PER_TICK || (broken > 0 && System.nanoTime() >= deadlineNs)) {
					blast.structScanCursor = (cellIdx - 1).coerceAtLeast(0)
					return from
				}
				val section = sections[si]
				if (section.hasOnlyAir()) continue
				val sy0 = (chunk.minSection + si) * 16.0
				val nearY = max(0.0, max(sy0 - cy, cy - (sy0 + 16.0)))
				if (near2 + nearY * nearY > to2) continue
				val farY = max(abs(sy0 - cy), abs(sy0 + 16.0 - cy))
				if (farX * farX + farZ * farZ + farY * farY < from2) continue
				sectionsScanned++
				if (!section.getStates().maybeHas(builtPredicate)) continue
				val baseY = sy0.toInt()
				for (ly in 0 until 16) {
					val y = baseY + ly
					val dy = y + 0.5 - cy
					for (lz in 0 until 16) {
						val z = chz * 16 + lz
						val dz = z + 0.5 - cz
						for (lx in 0 until 16) {
							val state = section.getBlockState(lx, ly, lz)
							val tier = builtTier[state.block] ?: continue
							val x = chx * 16 + lx
							val dx = x + 0.5 - cx
							val d2 = dx * dx + dy * dy + dz * dz
							if (d2 <= from2 || d2 > to2) continue
							if (state.hasBlockEntity()) continue
							// Doors and other two-block parts come down with the collapse, never half-torn.
							if (state.hasProperty(BlockStateProperties.DOUBLE_BLOCK_HALF)) continue
							val dist = sqrt(d2)
							val rawPush = BlastMath.shockEffect(dist, blast.yieldTnt, shockSize, tuning, blast.profile)?.second
								?: continue
							val shade = factor(blast, x, y, z)
							val push = rawPush * shade
							val chance = CollapseMath.breakChance(push, tuning.breaksAt[tier])
							if (chance <= 0.0) continue
							val seed = BlastMath.mix(Int3(x, y, z), blastId xor 0x5712uL)
							if (BlastMath.unit(seed, 0uL) >= chance) continue
							if (!WorldOps.setBlockNoNotify(level, x, y, z, state.fluidState.createLegacyBlock())) continue
							broken++
							StructuralCollapse.noteRemoved(level, x, y, z)

							var threwThis = false
							val near = nearest(viewers, x + 0.5, y + 0.5, z + 0.5)
							val name = WorldOps.blockName(state)
							if (thrown < THROWS_PER_TICK && near <= BlastConstants.SEEN_FLYING &&
								BlastMath.isLightBlock(name) && BlastMath.unit(seed, 1uL) < 0.35
							) {
								val out = BlastMath.throwVec(
									blast.center,
									doubleArrayOf(x + 0.5, y + 0.5, z + 0.5),
									min(push, maxSpeed) * (0.5 + 0.5 * BlastMath.unit(seed, 2uL)),
								)
								if (WorldOps.spawnFallingBlock(
										level, state.block.defaultBlockState(), x + 0.5, y.toDouble(), z + 0.5,
										out[0].coerceIn(-maxSpeed, maxSpeed),
										out[1].coerceIn(-maxSpeed, maxSpeed),
										out[2].coerceIn(-maxSpeed, maxSpeed),
										dropItem = false, hurts = true,
									)
								) {
									thrown++
									threwThis = true
								}
							}
							if (!threwThis && fx < FX_PER_TICK && near <= 160.0) {
								pos.set(x, y, z)
								level.levelEvent(LevelEvent.PARTICLES_DESTROY_BLOCK, pos, Block.getId(state))
								fx++
							}
							if (broken >= BREAKS_PER_TICK || ((broken and 31) == 0 && System.nanoTime() >= deadlineNs)) {
								blast.structScanCursor = (cellIdx - 1).coerceAtLeast(0)
								return from
							}
						}
					}
				}
			}
		}
		blast.structScanCursor = 0
		blast.structScanTarget = -1.0
		if (broken > 0) {
			WorldOps.debug { "struct: blast=${blast.id} r=%.1f..%.1f broke $broken threw $thrown".format(from, effectiveTo) }
		}
		return effectiveTo
	}

	private fun nearest(viewers: List<DoubleArray>, x: Double, y: Double, z: Double): Double {
		var best = Double.POSITIVE_INFINITY
		for (v in viewers) {
			val dx = v[0] - x
			val dy = v[1] - y
			val dz = v[2] - z
			val d = dx * dx + dy * dy + dz * dz
			if (d < best) best = d
		}
		return sqrt(best)
	}
}
