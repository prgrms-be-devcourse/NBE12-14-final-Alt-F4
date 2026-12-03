package com.team4.live_calendar.domain.explore.repository

import com.team4.live_calendar.domain.explore.entity.ExploreHomeCategory
import org.springframework.data.jpa.repository.JpaRepository

interface ExploreHomeCategoryRepository : JpaRepository<ExploreHomeCategory, Long> {
    fun findAllByOrderByDisplayOrderAscIdAsc(): List<ExploreHomeCategory>
}
