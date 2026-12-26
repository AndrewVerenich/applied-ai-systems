package com.andver.aai.faq.api

import jakarta.validation.constraints.NotBlank

data class IngestRequest(
  @field:NotBlank val productId: String,
  @field:NotBlank val docId: String,
  @field:NotBlank val title: String,
  @field:NotBlank val content: String,
)

data class IngestResponse(
  val productId: String,
  val docId: String,
  val chunkCount: Int,
)

data class AskRequest(
  @field:NotBlank val productId: String,
  @field:NotBlank val question: String,
)

enum class AskStatus {
  ANSWERED,
  REFUSED,
}

/**
 * Why ask was refused. Always null when [AskStatus.ANSWERED].
 */
enum class RefuseReason {
  EMPTY_RETRIEVAL,
  BELOW_THRESHOLD,
  INSUFFICIENT_CONTEXT,
  UPSTREAM_UNAVAILABLE,
}

data class CitationDto(
  val chunkId: String,
  val docId: String,
  val title: String,
  val excerpt: String,
)

data class AskResponse(
  val status: AskStatus,
  val answer: String,
  /** Null when [status] is [AskStatus.ANSWERED]. */
  val reason: RefuseReason? = null,
  val citations: List<CitationDto> = emptyList(),
)
