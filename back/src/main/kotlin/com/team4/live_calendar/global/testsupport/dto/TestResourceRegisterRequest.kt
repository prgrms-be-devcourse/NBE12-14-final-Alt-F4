package com.team4.live_calendar.global.testsupport.dto

import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.NotNull
import jakarta.validation.constraints.Size

data class TestResourceRegisterRequest(
    @field:NotNull
    val resourceType: TestResourceType,

    @field:NotBlank
    @field:Size(max = 100)
    val resourceId: String,
)