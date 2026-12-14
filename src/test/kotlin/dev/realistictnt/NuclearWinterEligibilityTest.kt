package dev.realistictnt

import com.mojang.serialization.JsonOps
import dev.realistictnt.core.BlastConstants
import dev.realistictnt.core.BlastProfile
import dev.realistictnt.core.BlastState
import dev.realistictnt.core.OrdnanceRegistry
import dev.realistictnt.core.OrdnanceSpec
import dev.realistictnt.core.ShockProfile
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NuclearWinterEligibilityTest {
	private fun blastWith(shock: ShockProfile, yieldTnt: Float, profile: BlastProfile = BlastProfile.STANDARD): BlastState =
		BlastState(
			id = 1L,
			dimension = "minecraft:overworld",
			center = doubleArrayOf(0.5, 64.0, 0.5),
			ground = 64.0,
			ticks = 0,
			power = 32.0f,
			yieldTnt = yieldTnt,
			size = 48.0f,
			big = true,
			shock = shock,
			profile = profile,
		)

	@Test
	fun onlyTheFourNuclearDevicesTriggerNuclearWinter() {
		val expectedNuclear = setOf("moab", "castle_bravo", "rds37", "mk16")
		val actualNuclear = OrdnanceRegistry.ALL
			.filter { NuclearWinter.isNuclearOrdnance(it) }
			.map { it.id }
			.toSet()
		assertEquals(expectedNuclear, actualNuclear)
		assertEquals(expectedNuclear, NuclearWinter.NUCLEAR_ORDNANCE_IDS)

		for (id in expectedNuclear) {
			val entry = requireNotNull(OrdnanceRegistry.byId(id)) { "Missing nuclear entry $id" }
			assertTrue(NuclearWinter.isNuclearOrdnanceId(id), "$id should be nuclear")
			assertTrue(NuclearWinter.isNuclearOrdnance(entry), "${entry.displayName} should be nuclear")
			assertTrue(
				NuclearWinter.isNuclearBlast(blastWith(OrdnanceRegistry.shockFor(id), entry.baseYield, entry.blastProfile)),
				"Blast from $id should trigger nuclear winter",
			)
		}
	}

	@Test
	fun conventionalOrdnanceAndTntNeverTriggerNuclearWinter() {
		val conventionalIds = listOf("trocano", "gbu43", "sc500")
		for (id in conventionalIds) {
			val entry = requireNotNull(OrdnanceRegistry.byId(id)) { "Missing conventional entry $id" }
			assertFalse(NuclearWinter.isNuclearOrdnanceId(id), "$id must NOT be nuclear")
			assertFalse(NuclearWinter.isNuclearOrdnance(entry), "${entry.displayName} must NOT be nuclear")
			assertFalse(
				NuclearWinter.isNuclearBlast(blastWith(OrdnanceRegistry.shockFor(id), entry.baseYield, entry.blastProfile)),
				"Blast from $id must NOT trigger nuclear winter",
			)
		}

		// Vanilla TNT, valued TNT (even x1000000), and unknown/null ids never trigger nuclear winter.
		assertFalse(NuclearWinter.isNuclearOrdnanceId(null))
		assertFalse(NuclearWinter.isNuclearOrdnanceId("tnt"))
		assertFalse(NuclearWinter.isNuclearOrdnanceId("tnt_x1000000"))
		assertFalse(NuclearWinter.isNuclearShock(ShockProfile.STANDARD))
		assertFalse(NuclearWinter.isNuclearBlast(blastWith(ShockProfile.STANDARD, 1_000_000.0f)))
		assertFalse(NuclearWinter.isNuclearBlast(blastWith(ShockProfile.STANDARD, 1_000_000.0f, BlastProfile.THERMOBARIC)))
		assertTrue(NuclearWinter.isNuclearShock(OrdnanceSpec.MOAB_SHOCK))
	}

	@Test
	fun deferredBlastRecordPersistsNuclearFlagAndLegacyDefaultsFalse() {
		val nuclearRecord = DeferredBlastRecord(
			uid = 1L,
			blastId = 1L,
			cx = 0.5,
			cy = 64.0,
			cz = 0.5,
			yieldTnt = OrdnanceSpec.MOAB_BASE_YIELD,
			size = 64.0f,
			scorch = true,
			fire = true,
			liftYield = 4.0f,
			breaksAt = BlastConstants.DEFAULT_BREAKS_AT,
			nuclear = true,
		)
		val encoded = DeferredBlastRecord.CODEC.encodeStart(JsonOps.INSTANCE, nuclearRecord).result().orElseThrow()
		val decoded = DeferredBlastRecord.CODEC.parse(JsonOps.INSTANCE, encoded).result().orElseThrow()
		assertTrue(decoded.nuclear)

		encoded.asJsonObject.remove("nuclear")
		val legacy = DeferredBlastRecord.CODEC.parse(JsonOps.INSTANCE, encoded).result().orElseThrow()
		assertFalse(legacy.nuclear)
	}
}
