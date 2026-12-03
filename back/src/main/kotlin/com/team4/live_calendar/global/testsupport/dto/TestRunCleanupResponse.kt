package com.team4.live_calendar.global.testsupport.dto

data class TestRunCleanupResponse(
    val testRunId: String,
    val deleted: Map<String, Int>,
)