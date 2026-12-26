package com.andver.aai.faq.api

import com.andver.aai.faq.ask.AskService
import com.andver.aai.faq.ingest.DocumentIngestService
import jakarta.validation.Valid
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/api/v1")
class FaqController(
  private val ingestService: DocumentIngestService,
  private val askService: AskService,
) {

  @PostMapping("/documents")
  @ResponseStatus(HttpStatus.CREATED)
  fun ingest(@Valid @RequestBody request: IngestRequest): IngestResponse =
    ingestService.ingest(request)

  @PostMapping("/ask")
  fun ask(@Valid @RequestBody request: AskRequest): AskResponse =
    askService.ask(request)
}
