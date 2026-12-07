package com.team4.live_calendar.domain.explore.dto

import com.team4.live_calendar.global.publicid.PublicId
import com.team4.live_calendar.global.publicid.PublicIdKind

data class ExploreHomeResponse(val categories: List<ExploreHomeCategoryResponse>)

data class ExploreHomeCategoryResponse(
    @PublicId(PublicIdKind.EXPLORE_CATEGORY) val id: Long,
    val displayOrder: Int,
    val categoryName: String,
    @PublicId(PublicIdKind.SHARE) val shareIds: List<Long>,
)
