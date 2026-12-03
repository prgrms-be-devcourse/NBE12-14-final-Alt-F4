
package com.team4.live_calendar.global.testsupport.dto

import jakarta.validation.constraints.Size

data class TestResourceRegisterRequest(
    val resourceType: TestResourceType,

    @field:Size(max = 100)
    val resourceId: String? = null,
)
