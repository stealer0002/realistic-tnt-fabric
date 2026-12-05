package dev.realistictnt.core

import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlin.math.abs
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StrikeTargetingTest {
	@Test
	fun targetValidationRejectsNonFiniteAndOutOfWorld() {
		assertTrue(StrikeTargeting.coordsValid(0.0, 0.0))
		assertTrue(StrikeTargeting.coordsValid(-4500.5, 12000.0))
		assertTrue(StrikeTargeting.coordsValid(30_000_000.0, -30_000_000.0))
		assertFalse(StrikeTargeting.coordsValid(Double.NaN, 0.0))
		assertFalse(StrikeTargeting.coordsValid(0.0, Double.POSITIVE_INFINITY))
		assertFalse(StrikeTargeting.coordsValid(30_000_001.0, 0.0))
		assertFalse(StrikeTargeting.coordsValid(0.0, -3.0e9))
	}

	@Test
	fun chunkPathCoversBothEndsWithoutDuplicatesAndStaysNearTheLine() {
		val fromX = -420.0
		val fromZ = 37.0
		val toX = 1300.0
		val toZ = -260.0
		val path = StrikeTargeting.chunkPath(fromX, fromZ, toX, toZ, pad = 1)
		assertEquals(path.size, path.toSet().size)
		assertTrue(path.contains(Int2(-420 shr 4, 37 shr 4)))
		assertTrue(path.contains(Int2(1300 shr 4, -260 shr 4)))
		// Every chunk lies within the pad (plus one for the chunk the line crosses) of the segment.
		val dx = toX - fromX
		val dz = toZ - fromZ
		val len = kotlin.math.sqrt(dx * dx + dz * dz)
		for (c in path) {
			val cx = c.x * 16 + 8.0
			val cz = c.z * 16 + 8.0
			val dist = abs((cx - fromX) * dz - (cz - fromZ) * dx) / len
			assertTrue(dist <= 16.0 * 2.5, "chunk $c is $dist blocks off the line")
		}
		// Contiguous: walking every 4 blocks, each sampled chunk is in the path.
		for (i in 0..1000) {
			val t = i / 1000.0
			val x = kotlin.math.floor(fromX + dx * t).toInt() shr 4
			val z = kotlin.math.floor(fromZ + dz * t).toInt() shr 4
			assertTrue(path.contains(Int2(x, z)))
		}
	}

	@Test
	fun chunkPathOfAPointIsItsPaddedSquare() {
		assertEquals(9, StrikeTargeting.chunkPath(5.0, 5.0, 5.0, 5.0, pad = 1).size)
		assertEquals(1, StrikeTargeting.chunkPath(5.0, 5.0, 5.0, 5.0, pad = 0).size)
	}
}

class ExploredMapCacheTest {
	private fun colors(seed: Int) = ByteArray(ExploredMapCache.CHUNK_BYTES) { (it * 7 + seed).toByte() }

	@Test
	fun encodeDecodeRoundTrip() {
		val cache = ExploredMapCache()
		cache.put(0, 0, colors(1))
		cache.put(-3, 70000, colors(2))
		cache.put(1875000, -1875000, colors(3))
		val bytes = ByteArrayOutputStream().also { cache.encode(it) }.toByteArray()
		val back = ExploredMapCache.decode(ByteArrayInputStream(bytes))
		assertEquals(3, back.size)
		assertContentEquals(colors(1), back.get(0, 0))
		assertContentEquals(colors(2), back.get(-3, 70000))
		assertContentEquals(colors(3), back.get(1875000, -1875000))
		assertEquals(colors(2)[5 * 16 + 9], back.colorAt(-3 * 16 + 9, 70000 * 16 + 5))
		assertEquals(0, back.colorAt(1000, 1000).toInt())
	}

	@Test
	fun boundedByLeastRecentlyUsed() {
		val cache = ExploredMapCache(maxChunks = 3)
		cache.put(1, 0, colors(1))
		cache.put(2, 0, colors(2))
		cache.put(3, 0, colors(3))
		cache.get(1, 0)
		cache.put(4, 0, colors(4))
		assertEquals(3, cache.size)
		assertNull(cache.get(2, 0))
		assertContentEquals(colors(1), cache.get(1, 0))
		// The order survives a save, and a smaller cap keeps the newest chunks.
		val bytes = ByteArrayOutputStream().also { cache.encode(it) }.toByteArray()
		val back = ExploredMapCache.decode(ByteArrayInputStream(bytes), maxChunks = 2)
		assertEquals(2, back.size)
		assertNull(back.get(3, 0))
	}

	@Test
	fun corruptOrForeignDataGivesAnEmptyCache() {
		val cache = ExploredMapCache()
		cache.put(0, 0, colors(1))
		cache.put(1, 0, colors(2))
		val bytes = ByteArrayOutputStream().also { cache.encode(it) }.toByteArray()
		assertEquals(0, ExploredMapCache.decode(ByteArrayInputStream(bytes.copyOf(bytes.size / 2))).size)
		assertEquals(0, ExploredMapCache.decode(ByteArrayInputStream(bytes.copyOf(bytes.size - 1))).size)
		bytes[bytes.size - 8] = (bytes[bytes.size - 8].toInt() xor 1).toByte()
		assertEquals(0, ExploredMapCache.decode(ByteArrayInputStream(bytes)).size)
		assertEquals(0, ExploredMapCache.decode(ByteArrayInputStream(ByteArray(0))).size)
		assertEquals(0, ExploredMapCache.decode(ByteArrayInputStream("not a map".toByteArray())).size)
	}
}
