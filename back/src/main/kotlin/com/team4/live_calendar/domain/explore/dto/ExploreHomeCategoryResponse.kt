package com.team4.live_calendar.domain.explore.dto

data class ExploreHomeResponse(val categories: List<ExploreHomeCategoryResponse>)

data class ExploreHomeCategoryResponse(
    val id: Long,
    val displayOrder: Int,
    val categoryName: String,
    val shareIds: List<String>,
)
