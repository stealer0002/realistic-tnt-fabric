package dev.realistictnt

import com.mojang.serialization.Codec
import com.mojang.serialization.codecs.RecordCodecBuilder
import dev.realistictnt.core.BlastConstants
import dev.realistictnt.core.BlastMath
import dev.realistictnt.core.DeferredBlastMath
import dev.realistictnt.core.Tuning
import net.minecraft.resources.Identifier
import net.minecraft.server.level.ServerLevel
import net.minecraft.util.datafix.DataFixTypes
import net.minecraft.world.level.saveddata.SavedData
import net.minecraft.world.level.saveddata.SavedDataType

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
) {
	fun centerArray(): DoubleArray = doubleArrayOf(cx, cy, cz)

	fun radius(): Double = BlastMath.craterRadius(yieldTnt)

	fun tuning(): Tuning = Tuning(
		liftYield = liftYield,
		breaksAt = if (breaksAt.size == 4) breaksAt else BlastConstants.DEFAULT_BREAKS_AT,
		scorch = scorch,
		fire = fire,
	)

	fun liftTo(): Double = BlastMath.liftsTo(yieldTnt, size, tuning())

	fun fireTo(): Double = BlastMath.firesTo(yieldTnt, size, tuning())

	fun maxReach(): Double = DeferredBlastMath.maxReach(
		radius = radius(),
		yieldTnt = yieldTnt,
		scorch = scorch,
		fire = fire,
		liftYield = liftYield,
		liftTo = liftTo(),
		fireTo = fireTo(),
	)

	companion object {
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
			).apply(instance, ::DeferredBlastRecord)
		}
	}
}

class DeferredBlastData(
	var nextUid: Long = 1L,
	val records: MutableList<DeferredBlastRecord> = mutableListOf(),
) : SavedData() {
	fun recordNew(
		blastId: Long,
		center: DoubleArray,
		yieldTnt: Float,
		size: Float,
		tuning: Tuning,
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
		)
		setDirty()
	}

	companion object {
		val CODEC: Codec<DeferredBlastData> = RecordCodecBuilder.create { instance ->
			instance.group(
				Codec.LONG.fieldOf("next_uid").forGetter { it.nextUid },
				DeferredBlastRecord.CODEC.listOf().fieldOf("records").forGetter { it.records },
			).apply(instance) { nextUid, list ->
				DeferredBlastData(nextUid, list.toMutableList())
			}
		}

		val TYPE: SavedDataType<DeferredBlastData> = SavedDataType(
			Identifier.fromNamespaceAndPath(RealisticTnt.MOD_ID, "deferred_blasts"),
			::DeferredBlastData,
			CODEC,
			DataFixTypes.LEVEL,
		)

		fun get(level: ServerLevel): DeferredBlastData =
			level.dataStorage.computeIfAbsent(TYPE)
	}
}
