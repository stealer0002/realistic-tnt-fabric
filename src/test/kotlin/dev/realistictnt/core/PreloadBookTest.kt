package dev.realistictnt.core

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PreloadBookTest {
	@Test
	fun `a new target replaces the players previous one`() {
		val book = PreloadBook<String, String>(1200)
		assertNull(book.set("p", "A", 0))
		assertEquals("A", book.set("p", "B", 10))
		assertEquals("B", book.get("p"))
		assertEquals(1, book.size)
	}

	@Test
	fun `players are independent`() {
		val book = PreloadBook<String, String>(1200)
		book.set("p", "A", 0)
		assertNull(book.set("q", "B", 0))
		assertEquals(2, book.size)
		assertEquals("A", book.take("p"))
		assertEquals("B", book.get("q"))
	}

	@Test
	fun `same target again keeps the value and restarts the deadline`() {
		val book = PreloadBook<String, String>(100)
		book.set("p", "A", 0)
		assertEquals("A", book.set("p", "A", 90))
		assertTrue(book.takeExpired(150).isEmpty())
		assertEquals(listOf("p" to "A"), book.takeExpired(190))
	}

	@Test
	fun `entries expire after the ttl and only once`() {
		val book = PreloadBook<String, String>(100)
		book.set("p", "A", 0)
		book.set("q", "B", 50)
		assertTrue(book.takeExpired(99).isEmpty())
		assertEquals(listOf("p" to "A"), book.takeExpired(100))
		assertTrue(book.takeExpired(100).isEmpty())
		assertEquals(listOf("q" to "B"), book.takeExpired(500))
		assertEquals(0, book.size)
	}

	@Test
	fun `take and takeWhere release entries`() {
		val book = PreloadBook<String, Int>(100)
		book.set("p", 1, 0)
		book.set("q", 2, 0)
		assertEquals(listOf("q" to 2), book.takeWhere { _, v -> v == 2 })
		assertEquals(1, book.take("p"))
		assertNull(book.take("p"))
	}
}
