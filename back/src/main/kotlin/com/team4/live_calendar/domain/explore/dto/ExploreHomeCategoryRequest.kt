package com.team4.live_calendar.domain.explore.dto

import com.team4.live_calendar.global.publicid.PublicId
import com.team4.live_calendar.global.publicid.PublicIdKind
import jakarta.validation.Valid
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size

data class ExploreHomeUpdateRequest(
    @field:Valid
    val categories: List<ExploreHomeCategoryRequest>,
)

data class ExploreHomeCategoryRequest(
    @PublicId(PublicIdKind.EXPLORE_CATEGORY) val id: Long?,
    val displayOrder: Int,
    @field:NotBlank
    @field:Size(max = 50)
    val categoryName: String,
    @PublicId(PublicIdKind.SHARE) val shareIds: List<Long>,
)
