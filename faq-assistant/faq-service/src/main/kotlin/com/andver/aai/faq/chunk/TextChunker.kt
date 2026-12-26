package com.andver.aai.faq.chunk

/**
 * Simple character-based chunker: prefers paragraph breaks, then soft-wraps to [chunkSize]
 * with [overlap] characters carried to the next chunk.
 */
class TextChunker(
  private val chunkSize: Int = 500,
  private val overlap: Int = 80,
) {
  init {
    require(chunkSize > 0) { "chunkSize must be > 0" }
    require(overlap >= 0) { "overlap must be >= 0" }
    require(overlap < chunkSize) { "overlap must be < chunkSize" }
  }

  fun chunk(text: String): List<String> {
    val normalized = text.replace("\r\n", "\n").trim()
    if (normalized.isEmpty()) return emptyList()

    val paragraphs = normalized.split(Regex("\n{2,}"))
      .map { it.trim() }
      .filter { it.isNotEmpty() }

    val raw = mutableListOf<String>()
    val buffer = StringBuilder()

    fun flush() {
      if (buffer.isNotEmpty()) {
        raw += buffer.toString().trim()
        buffer.clear()
      }
    }

    for (paragraph in paragraphs) {
      if (paragraph.length > chunkSize) {
        flush()
        raw += splitLong(paragraph)
        continue
      }
      if (buffer.isNotEmpty() && buffer.length + 2 + paragraph.length > chunkSize) {
        flush()
      }
      if (buffer.isNotEmpty()) buffer.append("\n\n")
      buffer.append(paragraph)
    }
    flush()

    return applyOverlap(raw)
  }

  private fun splitLong(text: String): List<String> {
    val parts = mutableListOf<String>()
    var start = 0
    while (start < text.length) {
      val end = minOf(start + chunkSize, text.length)
      parts += text.substring(start, end).trim()
      if (end == text.length) break
      start = (end - overlap).coerceAtLeast(start + 1)
    }
    return parts.filter { it.isNotEmpty() }
  }

  private fun applyOverlap(chunks: List<String>): List<String> {
    if (chunks.size <= 1 || overlap == 0) return chunks
    val result = mutableListOf(chunks.first())
    for (i in 1 until chunks.size) {
      val prev = chunks[i - 1]
      val prefix = if (prev.length <= overlap) prev else prev.takeLast(overlap)
      val merged = (prefix + "\n" + chunks[i]).trim()
      result += if (merged.length <= chunkSize + overlap) merged else chunks[i]
    }
    return result
  }
}
