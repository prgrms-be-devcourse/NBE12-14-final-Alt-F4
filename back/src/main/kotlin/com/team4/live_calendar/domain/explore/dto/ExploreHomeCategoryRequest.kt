package com.team4.live_calendar.domain.explore.dto

import jakarta.validation.Valid
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size

data class ExploreHomeUpdateRequest(
    @field:Valid
    val categories: List<ExploreHomeCategoryRequest>,
)

data class ExploreHomeCategoryRequest(
    val id: Long?,
    val displayOrder: Int,
    @field:NotBlank
    @field:Size(max = 50)
    val categoryName: String,
    val shareIds: List<String>,
)
