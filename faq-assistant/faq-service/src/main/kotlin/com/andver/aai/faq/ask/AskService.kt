package com.andver.aai.faq.ask

import com.andver.aai.faq.FaqProperties
import com.andver.aai.faq.api.AskRequest
import com.andver.aai.faq.api.AskResponse
import com.andver.aai.faq.api.AskStatus
import com.andver.aai.faq.api.CitationDto
import com.andver.aai.faq.api.RefuseReason
import com.andver.aai.faq.metrics.FaqMetrics
import org.slf4j.LoggerFactory
import org.springframework.ai.chat.messages.SystemMessage
import org.springframework.ai.chat.messages.UserMessage
import org.springframework.ai.chat.model.ChatModel
import org.springframework.ai.chat.prompt.Prompt
import org.springframework.ai.document.Document
import org.springframework.ai.vectorstore.SearchRequest
import org.springframework.ai.vectorstore.VectorStore
import org.springframework.stereotype.Service

@Service
class AskService(
  private val vectorStore: VectorStore,
  private val chatModel: ChatModel,
  private val properties: FaqProperties,
  private val metrics: FaqMetrics,
) {
  private val log = LoggerFactory.getLogger(javaClass)

  fun ask(request: AskRequest): AskResponse {
    val started = System.nanoTime()
    val productId = request.productId.trim()
    val question = request.question.trim()

    fun finish(response: AskResponse): AskResponse {
      val durationMs = (System.nanoTime() - started) / 1_000_000
      metrics.recordAsk(
        status = response.status,
        reason = response.reason,
        durationMs = durationMs,
        citationCount = response.citations.size,
      )
      return response
    }

    fun refused(reason: RefuseReason, answer: String): AskResponse =
      finish(
        AskResponse(
          status = AskStatus.REFUSED,
          reason = reason,
          answer = answer,
          citations = emptyList(),
        ),
      )

    val rawHits = try {
      // Threshold applied in-process so EMPTY_RETRIEVAL vs BELOW_THRESHOLD stay distinct.
      vectorStore.similaritySearch(
        SearchRequest.builder()
          .query(question)
          .topK(properties.topK)
          .similarityThreshold(0.0)
          .filterExpression("productId == '$productId'")
          .build(),
      )
    } catch (ex: Exception) {
      log.warn("Retrieval failed (fail-open → REFUSED): {}", ex.message)
      return refused(RefuseReason.UPSTREAM_UNAVAILABLE, RefuseMessages.UPSTREAM)
    }

    if (rawHits.isEmpty()) {
      return refused(RefuseReason.EMPTY_RETRIEVAL, RefuseMessages.NO_ANSWER)
    }

    val threshold = properties.similarityThreshold
    val hits = rawHits.filter { scoreOf(it) >= threshold }
    if (hits.isEmpty()) {
      return refused(RefuseReason.BELOW_THRESHOLD, RefuseMessages.NO_ANSWER)
    }

    val citations = hits.map { it.toCitation() }
    val contextBlock = hits.mapIndexed { index, doc ->
      val chunkId = doc.metadata["chunkId"]?.toString() ?: doc.id
      val title = doc.metadata["title"]?.toString() ?: ""
      "[$index] chunkId=$chunkId title=$title\n${doc.text}"
    }.joinToString("\n\n")

    val answer = try {
      generate(question, contextBlock)
    } catch (ex: Exception) {
      log.warn("Generation failed (fail-open → REFUSED): {}", ex.message)
      return refused(RefuseReason.UPSTREAM_UNAVAILABLE, RefuseMessages.UPSTREAM)
    }

    if (looksLikeInsufficientContext(answer)) {
      return refused(RefuseReason.INSUFFICIENT_CONTEXT, RefuseMessages.NO_ANSWER)
    }

    return finish(
      AskResponse(
        status = AskStatus.ANSWERED,
        reason = null,
        answer = answer,
        citations = citations,
      ),
    )
  }

  private fun scoreOf(doc: Document): Double =
    doc.score ?: (doc.metadata["distance"] as? Number)?.toDouble()?.let { 1.0 - it } ?: 0.0

  private fun looksLikeInsufficientContext(answer: String): Boolean {
    val normalized = answer.lowercase()
    val markers = listOf(
      "в инструкциях отсутствует",
      "в инструкциях нет",
      "в инструкциях этого нет",
      "в инструкциях не найдено",
      "недостаточно фрагментов",
      "нет информации",
      "не указано в инструкциях",
      "не содержится в переданных",
      "в предоставленных фрагментах нет",
      "в предоставленных фрагментах отсутствует",
      "в предоставленных фрагментах не",
      "сведения отсутствуют",
      "данных нет",
      "этого нет.",
    )
    return markers.any { it in normalized }
  }

  private fun generate(question: String, contextBlock: String): String {
    val system = """
      Ты помощник оператора поддержки по FAQ кредитного продукта.
      Отвечай только на основе переданных фрагментов инструкций.
      Если во фрагментах есть нужные факты (суммы, сроки, правила) — сформулируй ответ по ним.
      Не выдумывай суммы, сроки, проценты и правила, которых нет во фрагментах.
      Если фрагментов недостаточно для ответа — ответь одной фразой: «В инструкциях этого нет.»
      Не отсылай к CRM/договору, если факт уже есть во фрагментах.
      Отвечай кратко и по делу на русском языке.
    """.trimIndent()

    val user = """
      Вопрос оператора:
      $question

      Фрагменты инструкций:
      $contextBlock
    """.trimIndent()

    val response = chatModel.call(
      Prompt(
        listOf(
          SystemMessage(system),
          UserMessage(user),
        ),
      ),
    )
    return response.result?.output?.text?.trim().orEmpty()
      .ifBlank { "Не удалось сформировать ответ по найденным фрагментам." }
  }

  private fun Document.toCitation(): CitationDto {
    val text = this.text.orEmpty()
    val excerpt = if (text.length <= 240) text else text.take(237) + "..."
    return CitationDto(
      chunkId = metadata["chunkId"]?.toString() ?: id,
      docId = metadata["docId"]?.toString() ?: "",
      title = metadata["title"]?.toString() ?: "",
      excerpt = excerpt,
    )
  }
}
