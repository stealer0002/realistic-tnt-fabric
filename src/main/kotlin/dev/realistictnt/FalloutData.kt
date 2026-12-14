package dev.realistictnt

import com.mojang.serialization.Codec
import com.mojang.serialization.codecs.RecordCodecBuilder
import dev.realistictnt.core.FalloutEvent
import dev.realistictnt.core.FalloutField
import dev.realistictnt.core.FalloutPuff
import net.minecraft.core.HolderLookup
import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.NbtOps
import net.minecraft.server.level.ServerLevel
import net.minecraft.util.datafix.DataFixTypes
import net.minecraft.world.level.saveddata.SavedData
import java.util.stream.IntStream
import java.util.stream.LongStream

/**
 * Saved fallout of one dimension, built like [DeferredBlastData]: one SavedData per level, keyed by
 * chunk. Unlike the deferred craters it never needs the chunk loaded: a plume contaminates chunks
 * nobody has visited, and they are just as hot when someone walks in days later.
 */
class FalloutData(val field: FalloutField = FalloutField()) : SavedData() {
	override fun save(tag: CompoundTag, registries: HolderLookup.Provider): CompoundTag {
		CODEC.encodeStart(NbtOps.INSTANCE, this)
			.resultOrPartial { RealisticTnt.LOGGER.warn("Failed to encode FalloutData: {}", it) }
			.ifPresent { if (it is CompoundTag) tag.merge(it) }
		return tag
	}

	fun markChanged() = setDirty()

	companion object {
		private const val PUFF_FIELDS = 9

		private fun packPuffs(puffs: List<FalloutPuff>): List<Double> = puffs.flatMap {
			listOf(it.x, it.z, it.traveled, it.activity, it.lambda, it.angleOffset, it.speedFactor, it.sigma0, it.ageTicks.toDouble())
		}

		private fun unpackPuffs(flat: List<Double>): MutableList<FalloutPuff> {
			val out = mutableListOf<FalloutPuff>()
			var i = 0
			while (i + PUFF_FIELDS <= flat.size) {
				out.add(
					FalloutPuff(
						x = flat[i], z = flat[i + 1], traveled = flat[i + 2], activity = flat[i + 3],
						lambda = flat[i + 4], angleOffset = flat[i + 5], speedFactor = flat[i + 6],
						sigma0 = flat[i + 7], ageTicks = flat[i + 8].toLong(),
					)
				)
				i += PUFF_FIELDS
			}
			return out
		}

		private val EVENT_CODEC: Codec<FalloutEvent> = RecordCodecBuilder.create { g ->
			g.group(
				Codec.LONG.fieldOf("id").forGetter { it.id },
				Codec.DOUBLE.fieldOf("x").forGetter { it.x },
				Codec.DOUBLE.fieldOf("z").forGetter { it.z },
				Codec.LONG.fieldOf("tick").forGetter { it.detonationTick },
				Codec.DOUBLE.fieldOf("megatons").forGetter { it.megatons },
				Codec.LONG_STREAM.fieldOf("cell_keys").forGetter { e -> LongStream.of(*e.cells.keys.toLongArray()) },
				Codec.INT_STREAM.fieldOf("cell_r1").forGetter { e ->
					IntStream.of(*e.cells.keys.map { java.lang.Float.floatToRawIntBits(e.cells.getValue(it)) }.toIntArray())
				},
				Codec.DOUBLE.listOf().optionalFieldOf("puffs", emptyList()).forGetter { packPuffs(it.puffs) },
			).apply(g) { id, x, z, tick, mt, keys, r1, puffs ->
				val k = keys.toArray()
				val v = r1.toArray()
				val cells = HashMap<Long, Float>(k.size * 2)
				for (i in 0 until minOf(k.size, v.size)) cells[k[i]] = java.lang.Float.intBitsToFloat(v[i])
				FalloutEvent(id, x, z, tick, mt, cells, unpackPuffs(puffs))
			}
		}

		val CODEC: Codec<FalloutData> = RecordCodecBuilder.create { g ->
			g.group(
				Codec.LONG.optionalFieldOf("next_id", 1L).forGetter { it.field.nextId },
				EVENT_CODEC.listOf().optionalFieldOf("events", emptyList()).forGetter { it.field.events },
			).apply(g) { nextId, events ->
				val field = FalloutField()
				for (e in events) field.add(e)
				field.nextId = maxOf(field.nextId, nextId)
				FalloutData(field)
			}
		}

		val TYPE: SavedData.Factory<FalloutData> = SavedData.Factory(
			{ FalloutData() },
			{ tag, _ ->
				CODEC.parse(NbtOps.INSTANCE, tag)
					.resultOrPartial { RealisticTnt.LOGGER.warn("Failed to decode FalloutData: {}", it) }
					.orElseGet { FalloutData() }
			},
			DataFixTypes.LEVEL,
		)

		fun get(level: ServerLevel): FalloutData =
			level.dataStorage.computeIfAbsent(TYPE, "${RealisticTnt.MOD_ID}_fallout")
	}
}
