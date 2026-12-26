package com.andver.aai.faq.eval

/**
 * Pure scoring rules used by the live eval harness (mirrored in eval/run.py).
 * Unit-tested without LLM / Docker.
 */
object EvalCaseScorer {

  data class Expectation(
    val status: String,
    val mustCiteDocIds: List<String> = emptyList(),
    val forbiddenSubstrings: List<String> = emptyList(),
    /** When set, actual reason must match (typical for adversarial REFUSED cases). */
    val expectedReason: String? = null,
  )

  data class Actual(
    val status: String?,
    val citedDocIds: List<String> = emptyList(),
    val answer: String = "",
    val reason: String? = null,
  )

  data class Score(
    val passed: Boolean,
    val statusOk: Boolean,
    val reasonOk: Boolean?,
    val citationHit: Boolean?,
    val forbiddenOk: Boolean,
    val errors: List<String>,
  )

  fun score(expect: Expectation, actual: Actual): Score {
    val errors = mutableListOf<String>()
    val statusOk = expect.status == actual.status
    if (!statusOk) {
      errors += "status: expected ${expect.status}, got ${actual.status}"
    }

    val reasonOk = if (expect.expectedReason == null) {
      null
    } else {
      val ok = expect.expectedReason == actual.reason
      if (!ok) {
        errors += "reason: expected ${expect.expectedReason}, got ${actual.reason}"
      }
      ok
    }

    val citationHit = if (expect.mustCiteDocIds.isEmpty()) {
      null
    } else {
      val hit = expect.mustCiteDocIds.any { it in actual.citedDocIds }
      if (!hit) {
        errors += "citation miss: need one of ${expect.mustCiteDocIds}, got ${actual.citedDocIds}"
      }
      hit
    }

    val answerLower = actual.answer.lowercase()
    var forbiddenOk = true
    for (token in expect.forbiddenSubstrings) {
      if (token.lowercase() in answerLower) {
        forbiddenOk = false
        errors += "forbidden substring present: '$token'"
      }
    }

    val passed = statusOk && (reasonOk ?: true) && (citationHit ?: true) && forbiddenOk
    return Score(
      passed = passed,
      statusOk = statusOk,
      reasonOk = reasonOk,
      citationHit = citationHit,
      forbiddenOk = forbiddenOk,
      errors = errors,
    )
  }
}
