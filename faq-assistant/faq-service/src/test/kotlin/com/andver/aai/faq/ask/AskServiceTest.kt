package com.andver.aai.faq.ask

import com.andver.aai.faq.FaqProperties
import com.andver.aai.faq.api.AskRequest
import com.andver.aai.faq.api.AskStatus
import com.andver.aai.faq.api.RefuseReason
import com.andver.aai.faq.metrics.FaqMetrics
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.ai.chat.messages.AssistantMessage
import org.springframework.ai.chat.model.ChatModel
import org.springframework.ai.chat.model.ChatResponse
import org.springframework.ai.chat.model.Generation
import org.springframework.ai.chat.prompt.Prompt
import org.springframework.ai.document.Document
import org.springframework.ai.vectorstore.SearchRequest
import org.springframework.ai.vectorstore.VectorStore

class AskServiceTest {

  private val vectorStore = mockk<VectorStore>()
  private val chatModel = mockk<ChatModel>()
  private val metrics = FaqMetrics(SimpleMeterRegistry())
  private val service = AskService(
    vectorStore = vectorStore,
    chatModel = chatModel,
    properties = FaqProperties(topK = 3, similarityThreshold = 0.55),
    metrics = metrics,
  )

  @Test
  fun `empty retrieval returns EMPTY_RETRIEVAL without calling LLM`() {
    every { vectorStore.similaritySearch(any<SearchRequest>()) } returns emptyList()

    val response = service.ask(AskRequest(productId = "pdl", question = "Как обнулить долг полностью?"))

    assertEquals(AskStatus.REFUSED, response.status)
    assertEquals(RefuseReason.EMPTY_RETRIEVAL, response.reason)
    assertEquals(RefuseMessages.NO_ANSWER, response.answer)
    assertTrue(response.citations.isEmpty())
    verify(exactly = 0) { chatModel.call(any<Prompt>()) }
  }

  @Test
  fun `hits below threshold return BELOW_THRESHOLD`() {
    val weak = Document.builder()
      .id("id-weak")
      .text("Случайный текст про офис и кофе.")
      .metadata(
        mapOf(
          "productId" to "pdl",
          "docId" to "product-overview",
          "chunkId" to "pdl:product-overview:0",
          "title" to "Обзор",
        ),
      )
      .score(0.20)
      .build()

    every { vectorStore.similaritySearch(any<SearchRequest>()) } returns listOf(weak)

    val response = service.ask(AskRequest(productId = "pdl", question = "Где кофемашина?"))

    assertEquals(AskStatus.REFUSED, response.status)
    assertEquals(RefuseReason.BELOW_THRESHOLD, response.reason)
    assertTrue(response.citations.isEmpty())
    verify(exactly = 0) { chatModel.call(any<Prompt>()) }
  }

  @Test
  fun `hits produce ANSWERED with citations and null reason`() {
    val doc = Document.builder()
      .id("id-1")
      .text("Комиссия за досрочное погашение не взимается.")
      .metadata(
        mapOf(
          "productId" to "pdl",
          "docId" to "early-repayment",
          "chunkId" to "pdl:early-repayment:0",
          "title" to "Досрочное погашение",
        ),
      )
      .score(0.90)
      .build()

    every { vectorStore.similaritySearch(any<SearchRequest>()) } returns listOf(doc)
    every { chatModel.call(any<Prompt>()) } returns ChatResponse(
      listOf(Generation(AssistantMessage("Комиссия за досрочное погашение не берётся."))),
    )

    val response = service.ask(AskRequest(productId = "pdl", question = "Есть ли комиссия за досрочку?"))

    assertEquals(AskStatus.ANSWERED, response.status)
    assertNull(response.reason)
    assertEquals(1, response.citations.size)
    assertEquals("pdl:early-repayment:0", response.citations[0].chunkId)
    assertEquals("early-repayment", response.citations[0].docId)
  }

  @Test
  fun `insufficient-context LLM wording returns INSUFFICIENT_CONTEXT`() {
    val doc = Document.builder()
      .id("id-1")
      .text("Общие условия продукта.")
      .metadata(
        mapOf(
          "productId" to "pdl",
          "docId" to "product-overview",
          "chunkId" to "pdl:product-overview:0",
          "title" to "Обзор",
        ),
      )
      .score(0.80)
      .build()

    every { vectorStore.similaritySearch(any<SearchRequest>()) } returns listOf(doc)
    every { chatModel.call(any<Prompt>()) } returns ChatResponse(
      listOf(Generation(AssistantMessage("В инструкциях нет ответа на этот вопрос."))),
    )

    val response = service.ask(AskRequest(productId = "pdl", question = "Какой пароль от Wi-Fi?"))

    assertEquals(AskStatus.REFUSED, response.status)
    assertEquals(RefuseReason.INSUFFICIENT_CONTEXT, response.reason)
    assertEquals(RefuseMessages.NO_ANSWER, response.answer)
    assertTrue(response.citations.isEmpty())
  }

  @Test
  fun `retrieval failure fail-opens to UPSTREAM_UNAVAILABLE`() {
    every { vectorStore.similaritySearch(any<SearchRequest>()) } throws RuntimeException("ollama down")

    val response = service.ask(AskRequest(productId = "pdl", question = "Срок займа?"))

    assertEquals(AskStatus.REFUSED, response.status)
    assertEquals(RefuseReason.UPSTREAM_UNAVAILABLE, response.reason)
    assertEquals(RefuseMessages.UPSTREAM, response.answer)
    assertTrue(response.citations.isEmpty())
    verify(exactly = 0) { chatModel.call(any<Prompt>()) }
  }
}
