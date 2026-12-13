package dev.realistictnt.port

import dev.realistictnt.NuclearWinter
import dev.realistictnt.ModAttachments
import dev.realistictnt.ValuedTntBlock
import dev.realistictnt.WorldOps
import dev.realistictnt.core.*
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents
import net.minecraft.core.HolderLookup
import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.ListTag
import net.minecraft.nbt.Tag
import net.minecraft.world.level.saveddata.SavedData
import net.minecraft.core.BlockPos
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.server.level.ServerLevel
import net.minecraft.tags.BlockTags
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.item.PrimedTnt
import net.minecraft.world.level.ChunkPos
import net.minecraft.world.level.GameRules
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.levelgen.Heightmap
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import kotlin.math.*

/** World mutations run only on the server thread. Keep each delayed chunk as a bit set of columns. */
object Blasts {
    // One SavedData per dimension. The chunk index references jobs, so save each job only once.
    internal class Work : SavedData() {
        val queue = ArrayDeque<Job>()
        val baselines = RimBaselineTracker()
        val waiting = mutableMapOf<Long, MutableMap<Job, java.util.BitSet>>()

        override fun save(tag: CompoundTag, registries: HolderLookup.Provider): CompoundTag {
            val records = linkedMapOf<Job, CompoundTag>()
            fun record(job: Job) = records.getOrPut(job) { job.snapshot() }
            for (job in queue) record(job)
            for ((key, pending) in waiting) for ((job, bits) in pending) {
                record(job).getCompound("waiting").putLongArray(key.toString(), bits.toLongArray())
            }
            tag.put("jobs", ListTag().apply { addAll(records.values) })
            return tag
        }

        fun claim(chunk: ChunkPos) {
            val pending = waiting.remove(chunk.toLong()) ?: return
            for ((job, columns) in pending) {
                var bit = columns.nextSetBit(0)
                while (bit >= 0) {
                    job.columns.addLast(Int2(chunk.minBlockX + (bit and 15), chunk.minBlockZ + (bit shr 4)))
                    bit = columns.nextSetBit(bit + 1)
                }
                if (!job.queued) {
                    job.queued = true
                    queue.addLast(job)
                }
            }
            setDirty()
        }

        companion object {
            fun load(level: ServerLevel, tag: CompoundTag): Work {
                val work = Work()
                val entries = tag.getList("jobs", Tag.TAG_COMPOUND.toInt())
                for (index in entries.indices) {
                    val data = entries.getCompound(index)
                    // CompoundTag getters silently substitute zero for absent or mistyped fields.
                    // A truncated record must never restart an event at spawn or replay its first ring.
                    if (!data.contains("x", Tag.TAG_DOUBLE.toInt()) || !data.contains("y", Tag.TAG_DOUBLE.toInt()) ||
                        !data.contains("z", Tag.TAG_DOUBLE.toInt()) || !data.contains("front", Tag.TAG_DOUBLE.toInt())) continue
                    val origin = Vec3(data.getDouble("x"), data.getDouble("y"), data.getDouble("z"))
                    val mass = data.getFloat("mass")
                    val seed = data.getFloat("seed")
                    val front = data.getDouble("front")
                    if (!mass.isFinite() || mass <= 0 || mass > BlastConstants.MAX_YIELD_LONG.toFloat() ||
                        !origin.lengthSqr().isFinite() || !seed.isFinite() || !front.isFinite() || front < 0.0) continue
                    val job = Job(level, origin, mass, data.getBoolean("air"), data.getLong("id"), seed)
                    job.front = min(front, job.reach)
                    job.throwsLeft = data.getInt("throws").coerceIn(0, job.throwsLeft)
                    val xy = data.getIntArray("columns")
                    for (i in 0 until xy.size - 1 step 2) job.columns.addLast(Int2(xy[i], xy[i + 1]))
                    job.queued = data.getBoolean("queued")
                    if (job.queued) work.queue.addLast(job)
                    val deferred = data.getCompound("waiting")
                    for (key in deferred.allKeys) {
                        val chunk = key.toLongOrNull() ?: continue
                        val words = deferred.getLongArray(key)
                        if (words.size !in 1..4) continue
                        val bits = java.util.BitSet.valueOf(words)
                        if (!bits.isEmpty) work.waiting.getOrPut(chunk) { mutableMapOf() }[job] = bits
                    }
                }
                return work
            }
        }
    }

    private fun workFor(level: ServerLevel): Work = level.dataStorage.computeIfAbsent(
        SavedData.Factory(::Work, { tag, _ -> Work.load(level, tag) }, net.minecraft.util.datafix.DataFixTypes.LEVEL), "realistic_tnt_pending"
    )

    fun init() {
        ServerChunkEvents.CHUNK_LOAD.register { level, chunk -> workFor(level).claim(chunk.pos) }
        ServerTickEvents.END_WORLD_TICK.register(::tick)
    }

    @JvmStatic fun fold(tnt: PrimedTnt): Boolean {
        val level = tnt.level() as? ServerLevel ?: return false
        // Subclasses registered by other mods own their explosion behavior.
        if (tnt.type != net.minecraft.world.entity.EntityType.TNT) return false
        val cell = tnt.blockPosition()
        val (cluster, _) = BlastMath.tntCluster(Int3(cell.x, cell.y, cell.z), BlastConfig.get().maxFold) { p ->
            val pos = BlockPos(p.x, p.y, p.z)
            if (level.worldBorder.isWithinBounds(pos)) WorldOps.blockName(level, p.x, p.y, p.z) else ""
        }
        // 1.21.1 saves the primed entity's block_state separately from Fabric's attachment.
        var mass = tnt.getAttached(ModAttachments.WORTH)?.takeIf { it in 1L..BlastConstants.MAX_YIELD_LONG }
            ?: (tnt.blockState.block as? ValuedTntBlock)?.worth ?: 1L
        if (cluster.isEmpty() && mass == 1L) return false
        for (p in cluster) {
            val pos = BlockPos(p.x, p.y, p.z)
            val worth = BlastMath.tntWorth(WorldOps.blockName(level, p.x, p.y, p.z)) ?: continue
            if (level.setBlock(pos, Blocks.AIR.defaultBlockState(), 18))
                mass = min(BlastConstants.MAX_YIELD_LONG, mass + worth)
        }
        if (mass == 1L) return false
        start(level, tnt.position(), mass.toFloat(), false)
        return true
    }

    @JvmStatic fun start(level: ServerLevel, origin: Vec3, yieldTnt: Float, air: Boolean) {
        require(yieldTnt.isFinite() && yieldTnt > 0)
        val work = workFor(level)
        work.setDirty()
        val job = Job(level, origin, yieldTnt, air)
        work.queue.addLast(job)
        NuclearWinter.onBlast(level, job.state)
        dev.realistictnt.TsunamiEngine.trySpawnFromBlast(level, job.state)
        WaveEvent.EVENT.invoker().onWave(level, origin.x, origin.y, origin.z, job.state.power)
    }

    private fun tick(level: ServerLevel) {
        val work = workFor(level)
        if (work.queue.isEmpty()) return
        work.setDirty()
        val deadline = GlobalBlastBudget.deadlineNs(System.nanoTime())
        var jobs = work.queue.size
        while (jobs-- > 0 && System.nanoTime() < deadline) {
            val job = work.queue.removeFirst()
            if (job.step(level, work, deadline)) work.queue.addLast(job) else job.queued = false
        }
    }

    internal class Job(level: ServerLevel, val origin: Vec3, val mass: Float, val air: Boolean,
                       id: Long = level.random.nextLong(), seed: Float = level.random.nextFloat()) {
        val tuning = BlastConfig.get()
        val size = BlastMath.visualSize(mass, tuning)
        val center = doubleArrayOf(origin.x, origin.y, origin.z)
        val state = BlastState(id, WorldOps.dimensionId(level), center, null, 0,
            4f * cbrt(mass), mass, size, mass > BlastConstants.BIG_YIELD, seed = seed)
        val radius = BlastMath.craterRadius(mass, tuning)
        val range = BlastMath.destructionShockRange(mass, size, tuning = tuning)
        val glass = BlastMath.glassRange(mass, size, ShockProfile.STANDARD, tuning)
        val fire = BlastMath.firesTo(mass, size, tuning)
        val liftRange = BlastMath.liftsTo(mass, size, tuning)
        var throwsLeft = min(tuning.liftThrows, tuning.maxFalling)
        val reach = maxOf(range, glass, fire, liftRange, BlastMath.rimReach(mass, tuning))
        val columns = ArrayDeque<Int2>()
        var queued = true
        var front = 0.0

        fun snapshot() = CompoundTag().apply {
            putDouble("x", origin.x)
            putDouble("y", origin.y)
            putDouble("z", origin.z)
            putFloat("mass", mass)
            putBoolean("air", air)
            putLong("id", state.id)
            putFloat("seed", state.seed)
            putDouble("front", front)
            putInt("throws", throwsLeft)
            putBoolean("queued", queued)
            val coords = IntArray(columns.size * 2)
            for ((index, point) in columns.withIndex()) {
                coords[index * 2] = point.x
                coords[index * 2 + 1] = point.z
            }
            putIntArray("columns", coords)
            put("waiting", CompoundTag())
        }

        fun step(level: ServerLevel, work: Work, deadline: Long): Boolean {
            if (columns.isEmpty() && front < reach) {
                val next = min(reach, front + min(BlastMath.shockSpeed(size) / 20.0, 4.0))
                BlastMath.forEachRingColumn(center, front, next) { x, z -> columns.addLast(Int2(x, z)) }
                if (front < range) shock(level, min(range, next))
                front = next
            }
            while (columns.isNotEmpty() && System.nanoTime() < deadline) {
                val (x, z) = columns.removeFirst()
                if (!level.worldBorder.isWithinBounds(BlockPos(x, level.minBuildHeight, z))) continue
                if (level.chunkSource.getChunkNow(x shr 4, z shr 4) == null) {
                    if (tuning.deferredChunks) {
                        val key = ChunkPos.asLong(x shr 4, z shr 4)
                        val pending = work.waiting.getOrPut(key) { mutableMapOf() }
                        pending.getOrPut(this) { java.util.BitSet(256) }.set((x and 15) + 16 * (z and 15))
                    }
                } else column(level, work, x, z)
            }
            return columns.isNotEmpty() || front < reach
        }

        private fun shock(level: ServerLevel, next: Double) {
            val box = AABB.ofSize(origin, next * 2, next * 2, next * 2)
            for (e in level.getEntitiesOfClass(LivingEntity::class.java, box)) {
                if (e.isSpectator || e.id in state.hit) continue
                val delta = e.boundingBox.center.subtract(origin)
                val dist = delta.length()
                if (dist > next || (front > 0 && dist <= front)) continue
                val (damage, push) = BlastMath.shockEffect(dist, mass, size, tuning) ?: continue
                state.hit.add(e.id)
                e.hurt(level.damageSources().explosion(null, null), damage)
                if (!e.isInvulnerable) {
                    val impulse = delta.normalize().scale(push * tuning.knockback)
                    e.push(impulse.x, impulse.y, impulse.z)
                    e.hurtMarked = true
                }
            }
        }

        private fun lift(level: ServerLevel, x: Int, z: Int, top: Int, r: Double) {
            if (r < radius * 0.9 || r > liftRange || liftRange <= 0.0) return
            val impulse = BlastMath.shockEffect(r, mass, size, tuning)?.second ?: return
            val seed = BlastMath.mix(Int3(x, 13, z), state.id.toULong())
            val push = impulse * (0.75 + 0.5 * BlastMath.unit(seed, 0uL))
            if (push < BlastConstants.LIFT_PUSH) return
            val bottom = max(level.minBuildHeight, top + 1 - BlastMath.liftDepth(air, false))
            for (y in top downTo bottom) {
                val pos = BlockPos(x, y, z)
                val block = level.getBlockState(pos)
                if (block.isAir) continue
                if (!block.fluidState.isEmpty || block.getDestroySpeed(level, pos) < 0) break
                val name = BuiltInRegistries.BLOCK.getKey(block.block).toString()
                val cover = BlastMath.coverOf(name)
                if (cover.kind != CoverKind.BREAKS || cover.breakTier == BlastConstants.SOIL ||
                    push < tuning.breaksAt[cover.breakTier]) break
                val roll = BlastMath.mix(Int3(x, y, z), state.id.toULong())
                if (throwsLeft > 0 && !block.hasBlockEntity() && BlastMath.isLightBlock(name) &&
                    !BlastMath.isFoliage(name) && BlastMath.shouldThrowDebris(mass, roll, tuning.debrisPercent) &&
                    level.getNearestPlayer(x + 0.5, y.toDouble(), z + 0.5, BlastConstants.SEEN_FLYING, false) != null) {
                    val velocity = BlastMath.debrisVelocity(center, Int3(x, y, z), push, roll, mass, tuning.maxThrowSpeed)
                    val entity = net.minecraft.world.entity.item.FallingBlockEntity.fall(level, pos, block)
                    entity.dropItem = false
                    entity.setDeltaMovement(velocity[0], velocity[1], velocity[2])
                    throwsLeft--
                } else level.setBlock(pos, Blocks.AIR.defaultBlockState(), 18)
            }
        }

        private fun bake(level: ServerLevel, pos: BlockPos.MutableBlockPos, x: Int, z: Int, low: Int, top: Int) {
            for (y in max(low - 2, level.minBuildHeight + 1)..min(low - 1, top)) {
                pos.set(x, y, z)
                val old = level.getBlockState(pos)
                if (old.isAir || old.hasBlockEntity() || old.getDestroySpeed(level, pos) < 0) continue
                val name = BuiltInRegistries.BLOCK.getKey(old.block).toString()
                val baked = BlastMath.baked(name)
                if (baked == name) continue
                val replacement = if (baked == null) Blocks.AIR
                    else BuiltInRegistries.BLOCK.get(net.minecraft.resources.ResourceLocation.parse(baked))
                level.setBlock(pos, replacement.defaultBlockState(), 18)
            }
        }

        private fun column(level: ServerLevel, work: Work, x: Int, z: Int) {
            val chunk = level.chunkSource.getChunkNow(x shr 4, z shr 4) ?: return
            val r = BlastMath.columnDistance(center, x, z)
            val minY = level.minBuildHeight
            val top = chunk.getHeight(Heightmap.Types.WORLD_SURFACE, x and 15, z and 15)
            if (top < minY) return
            val id = state.id.toULong()
            val rough = BlastMath.unit(BlastMath.mix(Int3(x, 7, z), id), 0uL)
            val floorY = if (air) max(minY + 1, top + 1 - BlastMath.AIRBURST_TERRAIN_DEPTH) else minY + 1
            val span = BlastMath.craterSpan(r, radius, origin.y, rough, floorY)
            val pos = BlockPos.MutableBlockPos()
            if (span != null) {
                for (y in span.first..min(span.second, top)) {
                    pos.set(x, y, z)
                    val old = chunk.getBlockState(pos)
                    if (!old.isAir && old.getDestroySpeed(level, pos) >= 0)
                        level.setBlock(pos, Blocks.AIR.defaultBlockState(), 18)
                }
                if (!air && r < radius * 0.3 && span.first <= top + 1) {
                    pos.set(x, span.first - 1, z)
                    val old = chunk.getBlockState(pos)
                    val roll = BlastMath.unit(BlastMath.mix(Int3(x, 8, z), id), 0uL)
                    val core = when {
                        roll < ScorchMath.magmaChance(r, radius) -> Blocks.MAGMA_BLOCK
                        mass >= BlastConstants.GLASS_YIELD && roll < 0.5 -> Blocks.OBSIDIAN
                        else -> null
                    }
                    if (core != null && old.`is`(BlockTags.BASE_STONE_OVERWORLD) && old.getDestroySpeed(level, pos) >= 0)
                        level.setBlock(pos, core.defaultBlockState(), 18)
                }
            }
            if (r <= glass) {
                val dy = sqrt(max(0.0, glass * glass - r * r))
                val lo = max(minY, floor(origin.y - dy).toInt())
                val hi = min(top, floor(origin.y + dy).toInt())
                if (lo <= hi) {
                    for (index in chunk.getSectionIndex(lo)..chunk.getSectionIndex(hi)) {
                        val section = chunk.sections[index]
                        if (section.hasOnlyAir() || !section.maybeHas { state ->
                            BlastMath.isWindowGlass(BuiltInRegistries.BLOCK.getKey(state.block).path)
                        }) continue
                        val bottom = chunk.getSectionYFromSectionIndex(index) shl 4
                        for (y in max(lo, bottom)..min(hi, bottom + 15)) {
                            val old = section.getBlockState(x and 15, y and 15, z and 15)
                            if (old.isAir || !BlastMath.isWindowGlass(BuiltInRegistries.BLOCK.getKey(old.block).path)) continue
                            pos.set(x, y, z)
                            val dist = sqrt(r * r + (y + 0.5 - origin.y).pow(2))
                            if (old.getDestroySpeed(level, pos) >= 0 && BlastMath.glassShatters(Int3(x, y, z), state.seed, dist, glass))
                                level.setBlock(pos, old.fluidState.createLegacyBlock(), 18)
                        }
                    }
                }
            }
            if (span != null && !air) bake(level, pos, x, z, span.first, top)
            lift(level, x, z, top, r)
            if (r < radius * 0.9) return
            val ground = chunk.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x and 15, z and 15)
            if (ground < minY || abs(ground - origin.y) > radius + 4) return
            val base = chunk.getBlockState(pos.set(x, ground, z))
            if (!base.fluidState.isEmpty || base.getDestroySpeed(level, pos) < 0) return
            if (tuning.scorch && r <= BlastMath.scorchEnd(mass, tuning) && base.`is`(BlockTags.DIRT))
                level.setBlock(pos, Blocks.COARSE_DIRT.defaultBlockState(), 18)
            val raw = BlastMath.rimColumnRaw(x + 0.5 - origin.x, z + 0.5 - origin.z, radius, id)
            val seed = BlastMath.mix(Int3(x, 21, z), id)
            val wanted = raw.toInt() + if (raw >= 0.1 && BlastMath.unit(seed, 3uL) < raw % 1) 1 else 0
            var surface = ground
            if (wanted > 0) {
                val baseline = work.baselines.recordIfAbsent(x, z, ground)
                val count = BlastMath.cappedRimDeposit(ground, baseline, wanted, BlastMath.maxSingleRimHeight(radius))
                for (i in 1..count) {
                    pos.set(x, ground + i, z)
                    if (pos.y >= level.maxBuildHeight || !chunk.getBlockState(pos).isAir) break
                    val block = if (i == count) Blocks.COARSE_DIRT else Blocks.DIRT
                    if (level.setBlock(pos, block.defaultBlockState(), 18)) surface++
                }
            }
            if (r <= fire && fire > 0 && level.gameRules.getBoolean(GameRules.RULE_DOFIRETICK) &&
                BlastMath.unit(BlastMath.mix(Int3(x, 41, z), id), 0uL) < ScorchMath.fireChance(r, fire)) {
                pos.set(x, surface + 1, z)
                val flame = Blocks.FIRE.defaultBlockState()
                if (pos.y < level.maxBuildHeight && chunk.getBlockState(pos).isAir && flame.canSurvive(level, pos))
                    level.setBlock(pos, flame, 3)
            }
        }
    }
}
