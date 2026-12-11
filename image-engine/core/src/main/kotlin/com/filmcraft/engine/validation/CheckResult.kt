package com.filmcraft.engine.validation

/** Outcome of one validation check. INFO carries a measurement with no pass/fail threshold. */
enum class CheckStatus { PASS, WARN, FAIL, INFO, SKIPPED }

data class CheckResult(
    val id: String,
    val title: String,
    val status: CheckStatus,
    val detail: String,
    val metrics: Map<String, Double> = emptyMap(),
)
