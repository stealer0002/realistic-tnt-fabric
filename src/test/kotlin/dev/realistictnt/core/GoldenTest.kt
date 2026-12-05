package dev.realistictnt.core

import com.google.gson.JsonParser
import org.junit.jupiter.api.Test
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class GoldenTest {
	@Test
	fun matchesRustGoldenValues() {
		val stream = javaClass.getResourceAsStream("/golden.json")
		assertNotNull(stream, "golden.json must exist on test classpath")
		val root = JsonParser.parseReader(stream.reader()).asJsonObject

		for (el in root.getAsJsonArray("mix")) {
			val obj = el.asJsonObject
			val posArr = obj.getAsJsonArray("pos")
			val pos = Int3(posArr[0].asInt, posArr[1].asInt, posArr[2].asInt)
			val salt = obj.get("salt").asString.toULong()
			val expected = obj.get("out").asString.toULong()
			assertEquals(expected, BlastMath.mix(pos, salt), "mix($pos, $salt)")
		}

		for (el in root.getAsJsonArray("unit")) {
			val obj = el.asJsonObject
			val seed = obj.get("seed").asString.toULong()
			val k = obj.get("k").asString.toULong()
			val expected = obj.get("out").asDouble
			val actual = BlastMath.unit(seed, k)
			assertTrue(abs(actual - expected) <= 1e-9, "unit($seed, $k): actual=$actual expected=$expected")
		}

		for (el in root.getAsJsonArray("yield_of")) {
			val obj = el.asJsonObject
			val radius = obj.get("radius").asFloat
			val expected = obj.get("out").asFloat
			val actual = BlastMath.yieldOf(radius)
			assertTrue(abs(actual - expected) <= 1e-5f, "yieldOf($radius): actual=$actual expected=$expected")
		}

		// Scale golden changes vs pre-0.1.4 Rust baseline:
		// - CRATER = 0.45 (was 4.5): scales crater_radius by 0.1x at Y=0.4, Y=64, Y=1000, Y=1e6.
		// - MIN_CRATER_RADIUS = 2.5 for Y >= 1 (about one vanilla TNT hole): floors crater_radius at 2.5 for
		//   Y=1, Y=2, Y=10 and Y=64 (0.45*cbrt(64) = 1.8 is raised to the floor).
		// - VISUAL_MAX_RADIUS = 1500: caps visual_size to 400.0 and shock_speed to ~383.4058 at Y=1e6.
		for (el in root.getAsJsonArray("scale")) {
			val obj = el.asJsonObject
			val y = obj.get("yield").asFloat
			val crExp = obj.get("crater_radius").asDouble
			val vsExp = obj.get("visual_size").asFloat
			val ssExp = obj.get("shock_speed").asFloat
			val crAct = BlastMath.craterRadius(y)
			val vsAct = BlastMath.visualSize(y)
			val ssAct = BlastMath.shockSpeed(vsAct)
			assertTrue(abs(crAct - crExp) <= 1e-9, "craterRadius($y): $crAct vs $crExp")
			assertTrue(abs(vsAct - vsExp) <= 1e-5f, "visualSize($y): $vsAct vs $vsExp")
			assertTrue(abs(ssAct - ssExp) <= 1e-5f, "shockSpeed($y): $ssAct vs $ssExp")
		}

		for (el in root.getAsJsonArray("launch_velocity")) {
			val obj = el.asJsonObject
			val cArr = obj.getAsJsonArray("center")
			val pArr = obj.getAsJsonArray("pos")
			val outArr = obj.getAsJsonArray("out")
			val center = doubleArrayOf(cArr[0].asDouble, cArr[1].asDouble, cArr[2].asDouble)
			val pos = Int3(pArr[0].asInt, pArr[1].asInt, pArr[2].asInt)
			val power = obj.get("power").asDouble
			val seed = obj.get("seed").asString.toULong()
			val actual = BlastMath.launchVelocity(center, pos, power, seed)
			for (i in 0..2) {
				val exp = outArr[i].asDouble
				assertTrue(abs(actual[i] - exp) <= 1e-9, "launchVelocity[$i]: ${actual[i]} vs $exp")
			}
		}

		for (el in root.getAsJsonArray("rim_column_raw")) {
			val obj = el.asJsonObject
			val dx = obj.get("dx").asDouble
			val dz = obj.get("dz").asDouble
			val radius = obj.get("radius").asDouble
			val blastId = obj.get("blast_id").asString.toULong()
			val expected = obj.get("out").asDouble
			val actual = BlastMath.rimColumnRaw(dx, dz, radius, blastId)
			assertTrue(abs(actual - expected) <= 1e-9, "rimColumnRaw($dx,$dz,$radius): $actual vs $expected")
		}

		for (el in root.getAsJsonArray("scorch_columns")) {
			val obj = el.asJsonObject
			val cArr = obj.getAsJsonArray("center")
			val center = doubleArrayOf(cArr[0].asDouble, cArr[1].asDouble, cArr[2].asDouble)
			val power = obj.get("power").asFloat
			val expected = obj.getAsJsonArray("out").map {
				val pair = it.asJsonArray
				Int2(pair[0].asInt, pair[1].asInt)
			}
			val actual = BlastMath.scorchColumns(center, power)
			assertEquals(expected, actual, "scorchColumns($power)")
		}
	}
}
