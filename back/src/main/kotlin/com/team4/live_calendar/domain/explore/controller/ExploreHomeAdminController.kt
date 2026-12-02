package com.team4.live_calendar.domain.explore.controller

import com.team4.live_calendar.domain.explore.dto.ExploreHomeResponse
import com.team4.live_calendar.domain.explore.dto.ExploreHomeUpdateRequest
import com.team4.live_calendar.domain.explore.service.ExploreHomeAdminService
import com.team4.live_calendar.global.security.CurrentUserId
import jakarta.validation.Valid
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/api/v1/admin/explore-home")
class ExploreHomeAdminController(
    private val exploreHomeAdminService: ExploreHomeAdminService,
) {
    @GetMapping
    fun get(@CurrentUserId userId: Long): ExploreHomeResponse = exploreHomeAdminService.get(userId)

    @PutMapping
    fun update(
        @CurrentUserId userId: Long,
        @Valid @RequestBody request: ExploreHomeUpdateRequest,
    ): ExploreHomeResponse = exploreHomeAdminService.update(userId, request)
}
