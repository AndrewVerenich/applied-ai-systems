package com.andver.aai.faq.chunk

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TextChunkerTest {

  @Test
  fun `empty text yields no chunks`() {
    assertTrue(TextChunker().chunk("   ").isEmpty())
  }

  @Test
  fun `short text stays as single chunk`() {
    val chunks = TextChunker(chunkSize = 500, overlap = 50).chunk("Короткий FAQ пункт.")
    assertEquals(1, chunks.size)
    assertTrue(chunks[0].contains("Короткий FAQ"))
  }

  @Test
  fun `long text is split below chunk size plus overlap`() {
    val paragraph = "слово ".repeat(200).trim()
    val chunks = TextChunker(chunkSize = 120, overlap = 20).chunk(paragraph)
    assertTrue(chunks.size > 1)
    assertTrue(chunks.all { it.length <= 120 + 20 + 5 })
  }
}
