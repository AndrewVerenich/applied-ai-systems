package com.andver.aai.faq.ingest

import com.andver.aai.faq.FaqProperties
import com.andver.aai.faq.api.IngestRequest
import com.andver.aai.faq.api.IngestResponse
import com.andver.aai.faq.chunk.TextChunker
import com.andver.aai.faq.metrics.FaqMetrics
import org.slf4j.LoggerFactory
import org.springframework.ai.document.Document
import org.springframework.ai.vectorstore.VectorStore
import org.springframework.ai.vectorstore.filter.FilterExpressionBuilder
import org.springframework.stereotype.Service
import java.util.UUID

@Service
class DocumentIngestService(
  private val vectorStore: VectorStore,
  private val properties: FaqProperties,
  private val metrics: FaqMetrics,
) {
  private val log = LoggerFactory.getLogger(javaClass)
  private val chunker by lazy {
    TextChunker(chunkSize = properties.chunkSize, overlap = properties.chunkOverlap)
  }

  fun ingest(request: IngestRequest): IngestResponse {
    val productId = request.productId.trim()
    val docId = request.docId.trim()
    val title = request.title.trim()

    deleteExisting(productId, docId)

    val texts = chunker.chunk(request.content)
    if (texts.isEmpty()) {
      return IngestResponse(productId = productId, docId = docId, chunkCount = 0)
    }

    val documents = texts.mapIndexed { index, text ->
      val chunkId = "$productId:$docId:$index"
      Document(
        UUID.nameUUIDFromBytes(chunkId.toByteArray()).toString(),
        text,
        mapOf(
          "productId" to productId,
          "docId" to docId,
          "chunkId" to chunkId,
          "title" to title,
          "ordinal" to index,
        ),
      )
    }

    vectorStore.add(documents)
    metrics.recordIngest(documents.size)
    log.info("Ingested docId={} productId={} chunks={}", docId, productId, documents.size)
    return IngestResponse(productId = productId, docId = docId, chunkCount = documents.size)
  }

  private fun deleteExisting(productId: String, docId: String) {
    val b = FilterExpressionBuilder()
    val expression = b.and(
      b.eq("productId", productId),
      b.eq("docId", docId),
    ).build()
    try {
      vectorStore.delete(expression)
    } catch (ex: Exception) {
      log.debug("Delete before ingest skipped: {}", ex.message)
    }
  }
}
