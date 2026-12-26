package com.andver.aai.faq.metrics

import com.andver.aai.faq.api.AskStatus
import com.andver.aai.faq.api.RefuseReason
import io.micrometer.core.instrument.MeterRegistry
import io.micrometer.core.instrument.Timer
import org.springframework.stereotype.Component
import java.util.concurrent.TimeUnit

@Component
class FaqMetrics(
  private val registry: MeterRegistry,
) {
  private val askTimer: Timer = Timer.builder("faq.ask.duration")
    .description("End-to-end latency of POST /api/v1/ask")
    .publishPercentiles(0.5, 0.95)
    .register(registry)

  fun recordAsk(
    status: AskStatus,
    reason: RefuseReason?,
    durationMs: Long,
    citationCount: Int,
  ) {
    val reasonTag = reason?.name ?: "none"
    registry.counter(
      "faq.ask.requests",
      "status", status.name,
      "reason", reasonTag,
    ).increment()
    askTimer.record(durationMs, TimeUnit.MILLISECONDS)
    registry.summary("faq.ask.citations").record(citationCount.toDouble())

    if (reason == RefuseReason.EMPTY_RETRIEVAL) {
      registry.counter("faq.ask.retrieval.empty").increment()
    }
    if (reason == RefuseReason.UPSTREAM_UNAVAILABLE) {
      registry.counter(
        "faq.ask.fail_open",
        "reason", RefuseReason.UPSTREAM_UNAVAILABLE.name,
      ).increment()
    }
  }

  fun recordIngest(chunkCount: Int) {
    registry.counter("faq.ingest.documents").increment()
    registry.counter("faq.ingest.chunks").increment(chunkCount.toDouble())
  }
}
