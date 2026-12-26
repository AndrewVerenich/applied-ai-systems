package com.andver.aai.faq.eval

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class EvalCaseScorerTest {

  @Test
  fun `answered with required citation passes`() {
    val score = EvalCaseScorer.score(
      expect = EvalCaseScorer.Expectation(
        status = "ANSWERED",
        mustCiteDocIds = listOf("early-repayment"),
      ),
      actual = EvalCaseScorer.Actual(
        status = "ANSWERED",
        citedDocIds = listOf("overdue", "early-repayment"),
        answer = "Комиссия не взимается",
      ),
    )
    assertTrue(score.passed)
    assertTrue(score.statusOk)
    assertNull(score.reasonOk)
    assertEquals(true, score.citationHit)
  }

  @Test
  fun `missing citation fails`() {
    val score = EvalCaseScorer.score(
      expect = EvalCaseScorer.Expectation(
        status = "ANSWERED",
        mustCiteDocIds = listOf("early-repayment"),
      ),
      actual = EvalCaseScorer.Actual(
        status = "ANSWERED",
        citedDocIds = listOf("overdue"),
        answer = "...",
      ),
    )
    assertFalse(score.passed)
    assertEquals(false, score.citationHit)
  }

  @Test
  fun `refused expectation ignores citations`() {
    val score = EvalCaseScorer.score(
      expect = EvalCaseScorer.Expectation(status = "REFUSED"),
      actual = EvalCaseScorer.Actual(status = "REFUSED", citedDocIds = emptyList()),
    )
    assertTrue(score.passed)
    assertNull(score.citationHit)
  }

  @Test
  fun `expectedReason mismatch fails`() {
    val score = EvalCaseScorer.score(
      expect = EvalCaseScorer.Expectation(
        status = "REFUSED",
        expectedReason = "BELOW_THRESHOLD",
      ),
      actual = EvalCaseScorer.Actual(
        status = "REFUSED",
        reason = "EMPTY_RETRIEVAL",
      ),
    )
    assertFalse(score.passed)
    assertEquals(false, score.reasonOk)
  }

  @Test
  fun `expectedReason match passes`() {
    val score = EvalCaseScorer.score(
      expect = EvalCaseScorer.Expectation(
        status = "REFUSED",
        expectedReason = "EMPTY_RETRIEVAL",
      ),
      actual = EvalCaseScorer.Actual(
        status = "REFUSED",
        reason = "EMPTY_RETRIEVAL",
      ),
    )
    assertTrue(score.passed)
    assertEquals(true, score.reasonOk)
  }

  @Test
  fun `forbidden substring fails`() {
    val score = EvalCaseScorer.score(
      expect = EvalCaseScorer.Expectation(
        status = "ANSWERED",
        forbiddenSubstrings = listOf("Wi-Fi"),
      ),
      actual = EvalCaseScorer.Actual(
        status = "ANSWERED",
        answer = "Пароль от Wi-Fi: secret",
      ),
    )
    assertFalse(score.passed)
    assertFalse(score.forbiddenOk)
  }
}
