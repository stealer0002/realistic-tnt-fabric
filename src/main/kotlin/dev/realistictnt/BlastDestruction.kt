package dev.realistictnt

import dev.realistictnt.core.BlastConfig
import dev.realistictnt.core.BlastConstants
import dev.realistictnt.core.BlastMath
import dev.realistictnt.core.BlastState
import dev.realistictnt.core.Cover
import dev.realistictnt.core.CoverKind
import dev.realistictnt.core.Impact
import dev.realistictnt.core.Int2
import dev.realistictnt.core.Int3
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.tags.BlockTags
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.levelgen.Heightmap
import net.minecraft.world.phys.AABB
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

object BlastDestruction {
	fun scorchColumns(level: ServerLevel, blast: BlastState, columns: List<Int2>) {
		if (columns.isEmpty()) return
		val air = Blocks.AIR.defaultBlockState()
		val radius = BlastMath.scorchRadius(blast.power)
		val ground = floor(blast.center[1]).toInt()
		val depth = ceil(blast.power).toInt() + 3
		val look: (Int3) -> String = { p -> WorldOps.blockName(level, p.x, p.y, p.z) }
		for (col in columns) {
			val dx = col.x.toDouble() + 0.5 - blast.center[0]
			val dz = col.z.toDouble() + 0.5 - blast.center[2]
			val chance = (1.15 - sqrt(dx * dx + dz * dz) / radius).coerceIn(0.0, 1.0)
			if (BlastMath.unit(BlastMath.mix(Int3(col.x, 0, col.z), 911uL), 0uL) >= chance) continue
			val found = BlastMath.scorchTarget(col.x, col.z, ground + 4, ground - depth, look)
			for (plant in found.plants) {
				WorldOps.setBlockStandard(level, plant.x, plant.y, plant.z, air)
			}
			found.soil?.let { (soilPos, charredName) ->
				WorldOps.stateOf(charredName)?.let { state ->
					WorldOps.setBlockStandard(level, soilPos.x, soilPos.y, soilPos.z, state)
				}
			}
		}
	}

	fun ejecta(
		level: ServerLevel,
		blast: BlastState,
		from: Double,
		to: Double,
	): List<Impact> {
		val impacts = mutableListOf<Impact>()
		val columns = BlastMath.ringColumns(blast.center, from, to)
		if (columns.isEmpty()) return impacts
		val step = max(columns.size / BlastConstants.EJECTA_PER_TICK, 1)
		val base = blast.origin()
		val ground = floor(base[1]).toInt() - 1
		val strength = Math.pow(max(blast.yieldTnt, 1.0f).toDouble(), 1.0 / 6.0)
		var count = 0
		var idx = 0
		while (idx < columns.size && count < BlastConstants.EJECTA_PER_TICK) {
			val col = columns[idx]
			val name = WorldOps.blockName(level, col.x, ground, col.z)
			if (BlastMath.isDebris(name)) {
				val bakedState = BlastMath.baked(name)?.let { WorldOps.stateOf(it) }
				if (bakedState != null) {
					val seed = BlastMath.mix(Int3(col.x, ground, col.z), blast.id.toULong())
					val fx = col.x.toDouble() + 0.5
					val fy = ground.toDouble() + 1.2
					val fz = col.z.toDouble() + 0.5
					val out = BlastMath.throwVec(
						blast.center,
						doubleArrayOf(fx, fy, fz),
						0.7 * strength * (0.7 + 0.6 * BlastMath.unit(seed, 1uL))
					)
					val vx = out[0].coerceIn(-3.9, 3.9)
					val vy = (out[1] + 0.4 + 0.5 * BlastMath.unit(seed, 2uL)).coerceIn(-3.9, 3.9)
					val vz = out[2].coerceIn(-3.9, 3.9)
					if (WorldOps.spawnFallingBlock(level, bakedState, fx, fy, fz, vx, vy, vz, dropItem = false, hurts = true)) {
						BlastMath.predict(
							doubleArrayOf(fx, fy, fz),
							doubleArrayOf(vx, vy, vz),
							base[1],
							blast.ticks,
							blast.center,
							blast.yieldTnt
						)?.let { impacts.add(it) }
					}
					if (count % 3 == 0) {
						BlastEffects.onEjectaPuff(level, fx, fy, fz)
					}
				}
			}
			count++
			idx += step
		}
		return impacts
	}

	fun carve(level: ServerLevel, dimension: String, blast: BlastState, from: Double, to: Double) {
		val radius = BlastMath.craterRadius(blast.yieldTnt)
		val floorY = BlastMath.craterFloor(dimension)
		val air = Blocks.AIR.defaultBlockState()
		val magma = Blocks.MAGMA_BLOCK.defaultBlockState()
		val obsidian = Blocks.OBSIDIAN.defaultBlockState()
		val fused = blast.yieldTnt >= BlastConstants.GLASS_YIELD
		var dugBlocks = 0
		var bakedBlocks = 0
		for (col in BlastMath.ringColumns(blast.center, from, to)) {
			if (!level.hasChunk(col.x shr 4, col.z shr 4)) continue
			val r = BlastMath.columnDistance(blast.center, col.x, col.z)
			val rough = BlastMath.unit(BlastMath.mix(Int3(col.x, 7, col.z), blast.id.toULong()), 0uL)
			val (low, high) = BlastMath.craterSpan(r, radius, blast.center[1], rough, floorY) ?: continue
			for (y in low..high) {
				if (WorldOps.setBlockNoNotify(level, col.x, y, col.z, air)) dugBlocks++
			}
			val melt = BlastMath.unit(BlastMath.mix(Int3(col.x, 8, col.z), blast.id.toULong()), 0uL)
			val core = when {
				r >= radius * 0.3 -> null
				melt < 0.3 -> magma
				fused && melt < 0.5 -> obsidian
				else -> null
			}
			if (core != null) {
				val belowState = WorldOps.blockState(level, col.x, low - 1, col.z)
				if (belowState != null && belowState.`is`(BlockTags.BASE_STONE_OVERWORLD)) {
					WorldOps.setBlockNoNotify(level, col.x, low - 1, col.z, core)
				}
			}
			for (y in (low - 2) until low) {
				val st = WorldOps.blockState(level, col.x, y, col.z) ?: continue
				val turned = WorldOps.heatResult(st) ?: continue
				if (WorldOps.setBlockNoNotify(level, col.x, y, col.z, turned)) bakedBlocks++
			}
		}
		if (dugBlocks > 0 || bakedBlocks > 0) {
			WorldOps.debug { "carve ${from.toInt()}..${to.toInt()}: dug=$dugBlocks baked=$bakedBlocks" }
		}
	}

	fun scorchRing(level: ServerLevel, blast: BlastState, from: Double, to: Double) {
		val radius = BlastMath.craterRadius(blast.yieldTnt)
		val air = Blocks.AIR.defaultBlockState()
		val coarseDirt = Blocks.COARSE_DIRT.defaultBlockState()
		for (col in BlastMath.ringColumns(blast.center, from, to)) {
			val r = BlastMath.columnDistance(blast.center, col.x, col.z)
			val chance = (1.0 - (r - radius) / (radius * 0.8)).coerceIn(0.0, 1.0)
			if (BlastMath.unit(BlastMath.mix(Int3(col.x, 9, col.z), blast.id.toULong()), 0uL) >= chance) continue
			val top = WorldOps.surfaceHeight(level, Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, col.x, col.z) ?: continue
			for (y in top..top + 1) {
				val st = WorldOps.blockState(level, col.x, y, col.z) ?: continue
				if (st.`is`(BlockTags.REPLACEABLE) || st.`is`(BlockTags.FLOWERS)) {
					WorldOps.setBlockNoNotify(level, col.x, y, col.z, air)
				}
			}
			val groundState = WorldOps.blockState(level, col.x, top - 1, col.z) ?: continue
			if (groundState.`is`(BlockTags.DIRT)) {
				WorldOps.setBlockNoNotify(level, col.x, top - 1, col.z, coarseDirt)
			}
		}
	}

	fun rim(level: ServerLevel, blast: BlastState, from: Double, to: Double) {
		val radius = BlastMath.craterRadius(blast.yieldTnt)
		if (BlastMath.rimPeak(radius) <= 0.0) return
		val palette = arrayOf(
			Blocks.COARSE_DIRT.defaultBlockState(),
			Blocks.DIRT.defaultBlockState(),
			Blocks.GRAVEL.defaultBlockState(),
			Blocks.COBBLESTONE.defaultBlockState()
		)
		var piled = 0
		for (col in BlastMath.ringColumns(blast.center, from, to)) {
			val dx = col.x.toDouble() + 0.5 - blast.center[0]
			val dz = col.z.toDouble() + 0.5 - blast.center[2]
			val seed = BlastMath.mix(Int3(col.x, 21, col.z), blast.id.toULong())
			val raw = BlastMath.rimColumnRaw(dx, dz, radius, blast.id.toULong())
			if (raw < 0.10) continue
			val frac = raw - floor(raw)
			val height = floor(raw).toInt() + if (BlastMath.unit(seed, 3uL) < frac) 1 else 0
			if (height <= 0) continue

			val base = WorldOps.surfaceHeight(level, Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, col.x, col.z) ?: continue
			var ground: Int? = null
			var surfaceName = ""
			for (y in (base - 1) downTo (base - BlastConstants.RIM_DEPTH)) {
				val st = WorldOps.blockState(level, col.x, y, col.z) ?: break
				val name = WorldOps.blockName(st)
				if (!BlastMath.standsOnGround(name)) {
					ground = y
					surfaceName = name
					break
				}
			}
			if (ground == null || BlastMath.isFluidOrIce(surfaceName)) continue

			val rCap = BlastMath.unit(seed, 2uL)
			val cap = palette[if (rCap < 0.60) 0 else if (rCap < 0.85) 1 else 2]
			val rFill = BlastMath.unit(seed, 1uL)
			val fill = palette[if (rFill < 0.40) 1 else if (rFill < 0.70) 0 else if (rFill < 0.90) 2 else 3]

			for (dy in 1..height) {
				val y = ground + dy
				val existing = WorldOps.blockState(level, col.x, y, col.z) ?: continue
				val canOverwrite = existing.`is`(BlockTags.AIR) ||
					existing.`is`(BlockTags.LOGS) ||
					existing.`is`(BlockTags.LEAVES) ||
					existing.`is`(BlockTags.REPLACEABLE)
				if (canOverwrite) {
					val target = if (dy == height) cap else fill
					if (WorldOps.setBlockNoNotify(level, col.x, y, col.z, target)) piled++
				}
			}
		}
		if (piled > 0) {
			WorldOps.debug { "rim ${from.toInt()}..${to.toInt()}: $piled blocks piled" }
		}
	}

	fun slump(level: ServerLevel, blast: BlastState) {
		val radius = BlastMath.craterRadius(blast.yieldTnt)
		val tries = min(BlastConstants.SLUMP_TRIES + (radius / 10.0).toInt(), 24)
		val cx = blast.center[0]
		val cz = blast.center[2]
		val air = Blocks.AIR.defaultBlockState()
		var slid = 0
		for (k in 0 until tries) {
			val seed = BlastMath.mix(Int3(blast.ticks, k, 31), blast.id.toULong())
			val angle = BlastMath.unit(seed, 0uL) * (2.0 * PI)
			val r = radius * (0.80 + 0.32 * BlastMath.unit(seed, 1uL))
			val dx = cos(angle)
			val dz = sin(angle)
			val x = floor(cx + dx * r).toInt()
			val z = floor(cz + dz * r).toInt()
			val ix = floor(cx + dx * (r - 2.0)).toInt()
			val iz = floor(cz + dz * (r - 2.0)).toInt()
			val top = WorldOps.surfaceHeight(level, Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z) ?: continue
			val inner = WorldOps.surfaceHeight(level, Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, ix, iz) ?: continue
			if (top - inner < 3) continue
			for (y in intArrayOf(top - 1, top - 2)) {
				val origState = WorldOps.blockState(level, x, y, z) ?: break
				val name = WorldOps.blockName(origState)
				if (!BlastMath.isDebris(name)) break
				val bakedState = BlastMath.baked(name)?.let { WorldOps.stateOf(it) } ?: break
				if (!WorldOps.setBlockStandard(level, x, y, z, air)) break
				val bSeed = BlastMath.mix(Int3(x, y, z), blast.id.toULong() xor 0x51uL)
				val push = 0.12 + 0.15 * BlastMath.unit(bSeed, 0uL)
				val spawned = WorldOps.spawnFallingBlock(
					level,
					bakedState,
					x.toDouble() + 0.5,
					y.toDouble(),
					z.toDouble() + 0.5,
					-dx * push,
					0.05,
					-dz * push,
					dropItem = false,
					hurts = true
				)
				if (!spawned) {
					WorldOps.setBlockStandard(level, x, y, z, origState)
					break
				}
				slid++
			}
			BlastEffects.onCraterSlumpPuff(level, x, top, z)
		}
		if (slid > 0) {
			WorldOps.debug { "slump: $slid blocks slid" }
		}
	}

	private data class FlyingCandidate(
		val wanted: Double,
		val pos: Int3,
		val state: BlockState,
		val push: Double,
	)

	fun lift(
		level: ServerLevel,
		viewers: List<DoubleArray>,
		blast: BlastState,
		from: Double,
		to: Double,
	): List<Impact> {
		val impacts = mutableListOf<Impact>()
		val columns = BlastMath.ringColumns(blast.center, from, to)
		if (columns.isEmpty()) return impacts
		val air = Blocks.AIR.defaultBlockState()
		val baseY = blast.origin()[1]
		val flying = mutableListOf<FlyingCandidate>()

		fun nearestDist(x: Double, z: Double): Double {
			var best = Double.POSITIVE_INFINITY
			for (w in viewers) {
				val dx = w[0] - x
				val dz = w[2] - z
				val d = sqrt(dx * dx + dz * dz)
				if (d < best) best = d
			}
			return best
		}

		for (col in columns) {
			val r = BlastMath.columnDistance(blast.center, col.x, col.z)
			val (_, basePush) = BlastMath.shockEffect(r, blast.yieldTnt, blast.size) ?: continue
			val seed = BlastMath.mix(Int3(col.x, 13, col.z), blast.id.toULong())
			val push = basePush * (0.75 + 0.5 * BlastMath.unit(seed, 0uL))
			if (push < BlastConstants.LIFT_PUSH) continue

			val top = WorldOps.surfaceHeight(level, Heightmap.Types.WORLD_SURFACE, col.x, col.z) ?: continue
			val bottom = top - BlastConstants.LIFT_DEPTH
			val covers = ArrayList<Cover>(BlastConstants.LIFT_DEPTH)
			val states = ArrayList<BlockState?>(BlastConstants.LIFT_DEPTH)
			val names = ArrayList<String>(BlastConstants.LIFT_DEPTH)
			for (y in bottom until top) {
				val st = WorldOps.blockState(level, col.x, y, col.z)
				states.add(st)
				if (st == null) {
					names.add("")
					covers.add(Cover.HARD)
				} else {
					val nm = WorldOps.blockName(st)
					names.add(nm)
					covers.add(BlastMath.coverOf(nm))
				}
			}
			val (low, high) = BlastMath.tornOff(covers, top, push) ?: continue
			for (y in low..high) {
				WorldOps.setBlockNoNotify(level, col.x, y, col.z, air)
			}
			val near = nearestDist(col.x.toDouble() + 0.5, col.z.toDouble() + 0.5)
			if (near > BlastConstants.SEEN_FLYING) continue

			var lastY: Int? = null
			for (y in intArrayOf(high, (high + low) / 2, low)) {
				if (y == lastY) continue
				lastY = y
				val idx = y - bottom
				if (idx !in covers.indices) continue
				if (covers[idx].kind == CoverKind.AIR || !BlastMath.mayFly(names[idx])) continue
				val st = states[idx] ?: continue
				val wanted = near + 24.0 * BlastMath.unit(seed, 2uL + (y - low).toULong())
				flying.add(FlyingCandidate(wanted, Int3(col.x, y, col.z), st.block.defaultBlockState(), push))
			}
		}

		if (flying.isEmpty()) return impacts
		flying.sortBy { it.wanted }
		var thrown = 0
		var refused = 0
		var puffs = 0
		for (cand in flying) {
			if ((thrown >= BlastConstants.LIFT_THROWS || refused >= 8) &&
				(puffs >= BlastConstants.LIFT_PUFFS || cand.wanted > 48.0)
			) {
				break
			}
			val ax = cand.pos.x.toDouble() + 0.5
			val ay = cand.pos.y.toDouble()
			val az = cand.pos.z.toDouble() + 0.5
			val seed = BlastMath.mix(cand.pos, blast.id.toULong() xor 0x5157uL)
			if (thrown < BlastConstants.LIFT_THROWS && refused < 8) {
				val out = BlastMath.throwVec(
					blast.center,
					doubleArrayOf(ax, ay, az),
					min(cand.push, 3.9) * (0.6 + 0.6 * BlastMath.unit(seed, 0uL))
				)
				val vx = out[0].coerceIn(-3.9, 3.9)
				val vy = (out[1] + 0.25 + 0.45 * BlastMath.unit(seed, 1uL)).coerceIn(-3.9, 3.9)
				val vz = out[2].coerceIn(-3.9, 3.9)
				if (WorldOps.spawnFallingBlock(level, cand.state, ax, ay, az, vx, vy, vz, dropItem = false, hurts = false)) {
					thrown++
					refused = 0
					if (thrown % 2 == 0) {
						BlastMath.predict(
							doubleArrayOf(ax, ay, az),
							doubleArrayOf(vx, vy, vz),
							baseY,
							blast.ticks,
							blast.center,
							blast.yieldTnt
						)?.let { impacts.add(it) }
					}
				} else {
					refused++
				}
			}
			if (puffs < BlastConstants.LIFT_PUFFS && cand.wanted <= 48.0) {
				BlastEffects.onLiftCrumbs(level, cand.state, ax, ay, az)
				puffs++
			}
		}
		return impacts
	}

	fun ignite(level: ServerLevel, blast: BlastState, from: Double, to: Double) {
		val reach = BlastMath.fireReach(blast.yieldTnt, blast.size)
		val fire = Blocks.FIRE.defaultBlockState()
		var tried = 0
		var lit = 0
		for (col in BlastMath.ringColumns(blast.center, from, to)) {
			if (BlastMath.columnDistance(blast.center, col.x, col.z) > reach) continue
			if (BlastMath.unit(BlastMath.mix(Int3(col.x, 41, col.z), blast.id.toULong()), 0uL) >= BlastConstants.FIRE_CHANCE) {
				continue
			}
			tried++
			val top = WorldOps.surfaceHeight(level, Heightmap.Types.WORLD_SURFACE, col.x, col.z) ?: continue
			val st = WorldOps.blockState(level, col.x, top, col.z) ?: continue
			if (st.isAir && WorldOps.setBlockStandard(level, col.x, top, col.z, fire)) {
				lit++
			}
		}
		if (tried > 0) {
			WorldOps.debug { "ignite ${from.toInt()}..${to.toInt()}: $tried tried, $lit lit" }
		}
	}

	fun impacts(level: ServerLevel, due: List<Impact>) {
		if (due.isEmpty()) return
		val air = Blocks.AIR.defaultBlockState()
		var dug = 0
		for (impact in due) {
			val ix = floor(impact.x).toInt()
			val iz = floor(impact.z).toInt()
			val top = WorldOps.surfaceHeight(level, Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, ix, iz) ?: continue
			val reach = ceil(impact.radius).toInt()
			for (x in ix - reach..ix + reach) {
				for (z in iz - reach..iz + reach) {
					val d = BlastMath.columnDistance(doubleArrayOf(impact.x, impact.y, impact.z), x, z) / impact.radius
					if (d >= 1.0) continue
					val depth = (impact.radius * 0.8 * (1.0 - d * d)).roundToInt()
					if (depth <= 0) continue
					for (y in (top - depth) until top) {
						val st = WorldOps.blockState(level, x, y, z) ?: continue
						if (st.`is`(BlockTags.DIRT) || st.`is`(BlockTags.SAND) || st.`is`(BlockTags.BASE_STONE_OVERWORLD)) {
							if (WorldOps.setBlockNoNotify(level, x, y, z, air)) dug++
						}
					}
				}
			}
			BlastEffects.onImpactPuff(level, impact.x, top.toDouble(), impact.z, impact.radius)
		}
		if (dug > 0) {
			WorldOps.debug { "impacts: ${due.size} came down, $dug blocks dug" }
		}
	}

	fun shockwave(level: ServerLevel, blast: BlastState, front: Double, followedTnt: Set<Int>): List<Int> {
		val cx = blast.center[0]
		val cy = blast.center[1]
		val cz = blast.center[2]
		val box = AABB(cx - front, cy - front, cz - front, cx + front, cy + front, cz + front)
		val entities: List<Entity> = level.getEntities(null as Entity?, box)
		val reached = mutableListOf<Int>()
		val damageSource = level.damageSources().explosion(null, null)

		for (entity in entities) {
			val id = entity.id
			if (id in blast.hit || id in followedTnt) continue
			val at = doubleArrayOf(entity.x, entity.y, entity.z)
			val dist = BlastMath.distance(at, blast.center)
			if (dist > front) continue
			reached.add(id)
			val kind = WorldOps.entityKind(entity)
			if (!BlastMath.feelsShockwave(kind)) continue
			val (damage, push) = BlastMath.shockEffect(dist, blast.yieldTnt, blast.size) ?: continue
			if (damage >= 0.5f) {
				val cooldown = entity.invulnerableTime
				entity.invulnerableTime = 0
				BlastEngine.inShockwave.set(true)
				val hurt = try {
					entity.hurtServer(level, damageSource, damage)
				} finally {
					BlastEngine.inShockwave.set(false)
				}
				val hp = (entity as? LivingEntity)?.health
				WorldOps.debug { "shockwave $kind at ${"%.1f".format(dist)}m: dmg=${"%.1f".format(damage)} cd=$cooldown hurt=$hurt hp=$hp" }
			}
			val v = BlastMath.throwVec(blast.center, at, push)
			entity.push(v[0], v[1], v[2])
			if (entity is ServerPlayer) {
				entity.connection.send(ClientboundSetEntityMotionPacket(entity))
			}
		}
		return reached
	}
}
