package dev.realistictnt

import com.mojang.serialization.Codec
import com.mojang.serialization.MapCodec
import com.mojang.serialization.codecs.RecordCodecBuilder
import dev.realistictnt.core.BlastConfig
import dev.realistictnt.core.BlastConstants
import dev.realistictnt.core.BlastMath
import dev.realistictnt.core.BlastProfile
import dev.realistictnt.core.DeferredBlastMath
import dev.realistictnt.core.Tuning
import net.minecraft.core.HolderLookup
import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.NbtOps
import net.minecraft.server.level.ServerLevel
import net.minecraft.util.datafix.DataFixTypes
import net.minecraft.world.level.saveddata.SavedData

data class DeferredBlastRecord(
	val uid: Long,
	val blastId: Long,
	val cx: Double,
	val cy: Double,
	val cz: Double,
	val yieldTnt: Float,
	val size: Float,
	val scorch: Boolean,
	val fire: Boolean,
	val liftYield: Float,
	val breaksAt: List<Double>,
	val buried: Boolean = false,
	val airburst: Boolean = false,
	val noCrater: Boolean = false,
	val profile: BlastProfile = BlastProfile.STANDARD,
	val nuclear: Boolean = false,
	/** Live ring progress per pass (index = pass bit index): columns with r <= value were done live. */
	val liveDone: DoubleArray = DoubleArray(PASS_COUNT),
	/** Per chunk that the live pass missed: ring radius it had reached when the chunk was first missed. */
	val missedFrom: MutableMap<Long, DoubleArray> = HashMap(),
) {
	/**
	 * Columns of [chunkKey] with r <= the returned radius were already processed by the live pass of
	 * [passBit], so a deferred pass must not run them again (rim piles and lift tears are not idempotent).
	 */
	fun doneBefore(chunkKey: Long, passBit: Int): Double {
		val idx = passIndex(passBit)
		val missed = missedFrom[chunkKey]?.get(idx)
		return if (missed != null && !missed.isNaN()) missed else liveDone[idx]
	}

	@Transient
	private var cachedBaseTuning: Tuning? = null
	@Transient
	private var cachedTuning: Tuning? = null
	@Transient
	private var cachedRadius: Double = 0.0
	@Transient
	private var cachedLiftTo: Double = 0.0
	@Transient
	private var cachedFireTo: Double = 0.0
	@Transient
	private var cachedMaxReach: Double = 0.0

	private fun ensureCache() {
		val currentBase = BlastConfig.get()
		if (cachedBaseTuning === currentBase) return
		val t = currentBase.copy(
			liftYield = liftYield,
			breaksAt = if (breaksAt.size == 4) breaksAt else BlastConstants.DEFAULT_BREAKS_AT,
			scorch = scorch,
			fire = fire,
		)
		val r = BlastMath.craterRadius(yieldTnt, t, profile)
		val lt = BlastMath.liftsTo(yieldTnt, size, t)
		val ft = BlastMath.firesTo(yieldTnt, size, t, profile)
		cachedTuning = t
		cachedRadius = r
		cachedLiftTo = lt
		cachedFireTo = ft
		cachedMaxReach = DeferredBlastMath.maxReach(
			radius = r,
			yieldTnt = yieldTnt,
			scorch = scorch,
			fire = fire,
			liftYield = liftYield,
			liftTo = lt,
			fireTo = ft,
			tuning = t,
		)
		cachedBaseTuning = currentBase
	}

	fun centerArray(): DoubleArray = doubleArrayOf(cx, cy, cz)

	fun radius(): Double {
		ensureCache()
		return cachedRadius
	}

	fun tuning(): Tuning {
		ensureCache()
		return cachedTuning!!
	}

	fun liftTo(): Double {
		ensureCache()
		return cachedLiftTo
	}

	fun fireTo(): Double {
		ensureCache()
		return cachedFireTo
	}

	fun maxReach(): Double {
		ensureCache()
		return cachedMaxReach
	}

	companion object {
		private data class BlastFlags(
			val buried: Boolean,
			val airburst: Boolean,
			val noCrater: Boolean,
			val profile: BlastProfile,
			val nuclear: Boolean,
		)

		private val FLAGS_CODEC: MapCodec<BlastFlags> = RecordCodecBuilder.mapCodec { g ->
			g.group(
				Codec.BOOL.optionalFieldOf("buried", false).forGetter { it.buried },
				Codec.BOOL.optionalFieldOf("airburst", false).forGetter { it.airburst },
				Codec.BOOL.optionalFieldOf("no_crater", false).forGetter { it.noCrater },
				Codec.STRING.optionalFieldOf("profile", "standard").forGetter {
					if (it.profile == BlastProfile.THERMOBARIC) "thermobaric" else "standard"
				},
				Codec.BOOL.optionalFieldOf("nuclear", false).forGetter { it.nuclear },
			).apply(g) { buried, airburst, noCrater, prof, nuclear ->
				BlastFlags(
					buried = buried,
					airburst = airburst,
					noCrater = noCrater,
					profile = if (prof == "thermobaric") BlastProfile.THERMOBARIC else BlastProfile.STANDARD,
					nuclear = nuclear,
				)
			}
		}

		val CODEC: Codec<DeferredBlastRecord> = RecordCodecBuilder.create { instance ->
			instance.group(
				Codec.LONG.fieldOf("uid").forGetter { it.uid },
				Codec.LONG.fieldOf("blast_id").forGetter { it.blastId },
				Codec.DOUBLE.fieldOf("cx").forGetter { it.cx },
				Codec.DOUBLE.fieldOf("cy").forGetter { it.cy },
				Codec.DOUBLE.fieldOf("cz").forGetter { it.cz },
				Codec.FLOAT.fieldOf("yield").forGetter { it.yieldTnt },
				Codec.FLOAT.fieldOf("size").forGetter { it.size },
				Codec.BOOL.fieldOf("scorch").forGetter { it.scorch },
				Codec.BOOL.fieldOf("fire").forGetter { it.fire },
				Codec.FLOAT.fieldOf("lift_yield").forGetter { it.liftYield },
				Codec.DOUBLE.listOf().fieldOf("breaks_at").forGetter { it.breaksAt },
				FLAGS_CODEC.forGetter { BlastFlags(it.buried, it.airburst, it.noCrater, it.profile, it.nuclear) },
				Codec.DOUBLE.listOf().optionalFieldOf("live_done", emptyList()).forGetter { it.liveDone.toList() },
				Codec.LONG.listOf().optionalFieldOf("missed_chunks", emptyList()).forGetter { it.missedFrom.keys.toList() },
				Codec.DOUBLE.listOf().optionalFieldOf("missed_from", emptyList()).forGetter { r ->
					r.missedFrom.keys.flatMap { k -> r.missedFrom.getValue(k).toList() }
				},
			).apply(instance) { uid, blastId, cx, cy, cz, yieldTnt, size, scorch, fire, liftYield, breaksAt, flags, done, keys, froms ->
				val liveDone = DoubleArray(PASS_COUNT) { done.getOrNull(it) ?: 0.0 }
				val missed = HashMap<Long, DoubleArray>()
				for ((i, key) in keys.withIndex()) {
					missed[key] = DoubleArray(PASS_COUNT) { froms.getOrNull(i * PASS_COUNT + it) ?: Double.NaN }
				}
				DeferredBlastRecord(
					uid = uid,
					blastId = blastId,
					cx = cx,
					cy = cy,
					cz = cz,
					yieldTnt = yieldTnt,
					size = size,
					scorch = scorch,
					fire = fire,
					liftYield = liftYield,
					breaksAt = breaksAt,
					buried = flags.buried,
					airburst = flags.airburst,
					noCrater = flags.noCrater,
					profile = flags.profile,
					nuclear = flags.nuclear,
					liveDone = liveDone,
					missedFrom = missed,
				)
			}
		}

		const val PASS_COUNT: Int = 5

		fun passIndex(passBit: Int): Int = Integer.numberOfTrailingZeros(passBit)
	}
}

class DeferredBlastData(
	var nextUid: Long = 1L,
	val records: MutableList<DeferredBlastRecord> = mutableListOf(),
) : SavedData() {
	override fun save(tag: CompoundTag, registries: HolderLookup.Provider): CompoundTag {
		CODEC.encodeStart(NbtOps.INSTANCE, this)
			.resultOrPartial { RealisticTnt.LOGGER.warn("Failed to encode DeferredBlastData: {}", it) }
			.ifPresent { if (it is CompoundTag) tag.merge(it) }
		return tag
	}
	fun recordNew(
		blastId: Long,
		center: DoubleArray,
		yieldTnt: Float,
		size: Float,
		tuning: Tuning,
		buried: Boolean = false,
		airburst: Boolean = false,
		noCrater: Boolean = false,
		profile: BlastProfile = BlastProfile.STANDARD,
		nuclear: Boolean = false,
	): DeferredBlastRecord {
		val record = DeferredBlastRecord(
			uid = nextUid++,
			blastId = blastId,
			cx = center[0],
			cy = center[1],
			cz = center[2],
			yieldTnt = yieldTnt,
			size = size,
			scorch = tuning.scorch,
			fire = tuning.fire,
			liftYield = tuning.liftYield,
			breaksAt = tuning.breaksAt.toList(),
			buried = buried,
			airburst = airburst,
			noCrater = noCrater,
			profile = profile,
			nuclear = nuclear,
		)
		while (records.size >= BlastConstants.MAX_DEFERRED_BLASTS) {
			records.removeAt(0)
		}
		records.add(record)
		setDirty()
		return record
	}

	fun updateExisting(
		uid: Long,
		yieldTnt: Float,
		size: Float,
		tuning: Tuning,
		airburst: Boolean? = null,
		noCrater: Boolean? = null,
		profile: BlastProfile? = null,
		nuclear: Boolean? = null,
	) {
		val idx = records.indexOfFirst { it.uid == uid }
		if (idx < 0) return
		val old = records[idx]
		records[idx] = old.copy(
			yieldTnt = yieldTnt,
			size = size,
			scorch = tuning.scorch,
			fire = tuning.fire,
			liftYield = tuning.liftYield,
			breaksAt = tuning.breaksAt.toList(),
			airburst = airburst ?: old.airburst,
			noCrater = noCrater ?: old.noCrater,
			profile = profile ?: old.profile,
			nuclear = nuclear ?: old.nuclear,
		)
		setDirty()
	}

	fun recordMissed(uid: Long, chunkKey: Long, passBit: Int, from: Double) {
		val record = records.firstOrNull { it.uid == uid } ?: return
		val idx = DeferredBlastRecord.passIndex(passBit)
		val froms = record.missedFrom.getOrPut(chunkKey) { DoubleArray(DeferredBlastRecord.PASS_COUNT) { Double.NaN } }
		if (froms[idx].isNaN()) {
			froms[idx] = from
			setDirty()
		}
	}

	fun noteLiveProgress(uid: Long, passBit: Int, progress: Double) {
		val record = records.firstOrNull { it.uid == uid } ?: return
		val idx = DeferredBlastRecord.passIndex(passBit)
		if (progress > record.liveDone[idx]) {
			record.liveDone[idx] = progress
			setDirty()
		}
	}

	/** Drop missed-chunk bookkeeping for passes the deferred engine has now applied to [chunkKey]. */
	fun clearMissed(uid: Long, chunkKey: Long, ranMask: Int) {
		val record = records.firstOrNull { it.uid == uid } ?: return
		val froms = record.missedFrom[chunkKey] ?: return
		for (i in 0 until DeferredBlastRecord.PASS_COUNT) {
			if ((ranMask and (1 shl i)) != 0) froms[i] = Double.NaN
		}
		if (froms.all { it.isNaN() }) record.missedFrom.remove(chunkKey)
		setDirty()
	}

	companion object {
		val CODEC: Codec<DeferredBlastData> = RecordCodecBuilder.create { instance ->
			instance.group(
				Codec.LONG.optionalFieldOf("next_uid", 1L).forGetter { it.nextUid },
				DeferredBlastRecord.CODEC.listOf().optionalFieldOf("records", emptyList()).forGetter { it.records },
			).apply(instance) { nextUid, list ->
				DeferredBlastData(nextUid, list.toMutableList())
			}
		}

		val TYPE: SavedData.Factory<DeferredBlastData> = SavedData.Factory(
			{ DeferredBlastData() },
			{ tag, _ ->
				CODEC.parse(NbtOps.INSTANCE, tag)
					.resultOrPartial { RealisticTnt.LOGGER.warn("Failed to decode DeferredBlastData: {}", it) }
					.orElseGet { DeferredBlastData() }
			},
			DataFixTypes.LEVEL,
		)

		fun get(level: ServerLevel): DeferredBlastData =
			level.dataStorage.computeIfAbsent(TYPE, "${RealisticTnt.MOD_ID}_deferred_blasts")
	}
}
