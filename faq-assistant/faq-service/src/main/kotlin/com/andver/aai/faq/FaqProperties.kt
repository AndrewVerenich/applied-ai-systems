package com.andver.aai.faq

import org.springframework.boot.context.properties.ConfigurationProperties

@ConfigurationProperties(prefix = "faq")
data class FaqProperties(
  val chunkSize: Int = 500,
  val chunkOverlap: Int = 80,
  val topK: Int = 4,
  /** Cosine similarity threshold (0..1). Below → REFUSED. */
  val similarityThreshold: Double = 0.72,
)
