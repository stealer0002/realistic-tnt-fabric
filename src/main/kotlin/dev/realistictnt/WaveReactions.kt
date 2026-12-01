package dev.realistictnt

import dev.realistictnt.core.BlastMath
import dev.realistictnt.core.BlastState
import dev.realistictnt.core.Int3
import net.minecraft.core.BlockPos
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.entity.monster.Creeper
import net.minecraft.world.entity.boss.enderdragon.EndCrystal
import net.minecraft.world.entity.item.PrimedTnt
import net.minecraft.world.level.gamerules.GameRules
import net.minecraft.world.phys.AABB
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Bounded world reactions performed only as the physical shock front crosses a location. */
object WaveReactions {
	private const val BLOCK_CHECKS_PER_TICK = 512
	private const val ENTITY_CHECKS_PER_TICK = 64
	private const val ENTITY_REACTIONS_PER_TICK = 32
	private const val TNT_BLOCKS_PER_TICK = 16
	private const val TNT_FUSE_TICKS = 12

	private data class Sweep(
		val from: Double,
		val to: Double,
		var x: Int,
		var y: Int,
		var z: Int,
		val minX: Int,
		val minZ: Int,
		val maxX: Int,
		val maxY: Int,
		val maxZ: Int,
		val entities: List<net.minecraft.world.entity.Entity>,
		var entityIndex: Int = 0,
	)

	private val sweeps = HashMap<Long, Sweep>()
	private val reacted = HashMap<Long, MutableSet<Int>>()

	fun advance(level: ServerLevel, blast: BlastState, front: Double, followedTnt: Set<Int>) {
		if (front <= 0.0 || (blast.id !in sweeps && front <= (reached[blast.id] ?: 0.0))) return
		val sweep = sweeps.getOrPut(blast.id) {
			val from = (reached[blast.id] ?: 0.0)
			val to = max(from, front)
			val cx = blast.center[0]
			val cy = blast.center[1]
			val cz = blast.center[2]
			val ySpan = min(to, 256.0)
			val box = AABB(cx - to, max(level.minY.toDouble(), cy - ySpan), cz - to,
				cx + to, min(level.maxY.toDouble(), cy + ySpan), cz + to)
			val entities = buildList {
				addAll(level.getEntitiesOfClass(PrimedTnt::class.java, box) { true })
				addAll(level.getEntitiesOfClass(Creeper::class.java, box) { true })
				addAll(level.getEntitiesOfClass(EndCrystal::class.java, box) { true })
			}.distinctBy { it.id }
			val minY = max(level.minY, floor(cy - ySpan).toInt())
			val maxY = min(level.maxY - 1, floor(cy + ySpan).toInt())
			val minX = floor(cx - to).toInt()
			val minZ = floor(cz - to).toInt()
			Sweep(from, to, minX, minY, minZ, minX, minZ,
				floor(cx + to).toInt(), maxY, floor(cz + to).toInt(), entities)
		}
		var entityChecks = 0
		var entityReactions = 0
		val alreadyReacted = reacted.getOrPut(blast.id) { HashSet() }
		while (sweep.entityIndex < sweep.entities.size && entityChecks < ENTITY_CHECKS_PER_TICK && entityReactions < ENTITY_REACTIONS_PER_TICK) {
			val entity = sweep.entities[sweep.entityIndex++]
			entityChecks++
			if (entity.isRemoved || entity.id in followedTnt || entity.id in alreadyReacted) continue
			val dist = BlastMath.distance(doubleArrayOf(entity.x, entity.y, entity.z), blast.center)
			if (!crossed(sweep.from, sweep.to, dist)) continue
			alreadyReacted.add(entity.id)
			when (entity) {
				is PrimedTnt -> entity.fuse = min(entity.fuse, TNT_FUSE_TICKS)
				is Creeper -> entity.ignite()
				is EndCrystal -> entity.hurtServer(level, level.damageSources().explosion(null, null), 1.0f)
			}
			entityReactions++
		}

		var checked = 0
		var litTnt = 0
		val mutablePos = BlockPos.MutableBlockPos()
		while (checked < BLOCK_CHECKS_PER_TICK && sweep.y <= sweep.maxY) {
			val x = sweep.x
			val y = sweep.y
			val z = sweep.z
			advanceCursor(sweep)
			checked++
			val dx = x + 0.5 - blast.center[0]
			val dy = y + 0.5 - blast.center[1]
			val dz = z + 0.5 - blast.center[2]
			val distance = sqrt(dx * dx + dy * dy + dz * dz)
			if (!crossed(sweep.from, sweep.to, distance) || !level.hasChunk(x shr 4, z shr 4)) continue
			mutablePos.set(x, y, z)
			val state = level.getBlockState(mutablePos)
			if (litTnt >= TNT_BLOCKS_PER_TICK || !level.gameRules.get(GameRules.TNT_EXPLODES)) continue
			val worth = BlastMath.tntWorth(net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(state.block).toString()) ?: continue
			val fuse = TNT_FUSE_TICKS + (BlastMath.mix(Int3(x, y, z), blast.id.toULong()) % 8uL).toInt()
			val primed = FuseController.withFixedFuseSuppress {
				WorldOps.lightValuedBlock(level, Int3(x, y, z), state, worth, fuse, true)
			}
			if (primed != null) litTnt++
		}

		if (sweep.y > sweep.maxY && sweep.entityIndex >= sweep.entities.size) {
			reached[blast.id] = sweep.to
			sweeps.remove(blast.id)
		}
	}

	private val reached = HashMap<Long, Double>()

	internal fun crossed(from: Double, to: Double, distance: Double): Boolean = distance > from && distance <= to

	private fun advanceCursor(sweep: Sweep) {
		sweep.z++
		if (sweep.z > sweep.maxZ) {
			sweep.z = sweep.minZ
			sweep.x++
			if (sweep.x > sweep.maxX) {
				sweep.x = sweep.minX
				sweep.y++
			}
		}
	}

	fun forget(blastId: Long) {
		sweeps.remove(blastId)
		reached.remove(blastId)
		reacted.remove(blastId)
	}
}
