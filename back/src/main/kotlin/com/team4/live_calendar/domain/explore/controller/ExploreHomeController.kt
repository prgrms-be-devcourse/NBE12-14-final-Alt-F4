package com.team4.live_calendar.domain.explore.controller

import com.team4.live_calendar.domain.explore.dto.ExploreHomeResponse
import com.team4.live_calendar.domain.explore.dto.ExploreHomeUpdateRequest
import com.team4.live_calendar.domain.explore.service.ExploreHomeService
import com.team4.live_calendar.global.security.CurrentUserId
import io.swagger.v3.oas.annotations.security.SecurityRequirements
import jakarta.validation.Valid
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController

@RestController
class ExploreHomeController(
    private val exploreHomeService: ExploreHomeService,
) {
    @SecurityRequirements
    @GetMapping("/api/v1/explore-home", "/api/v1/admin/explore-home")
    fun get(): ExploreHomeResponse = exploreHomeService.get()

    @PutMapping("/api/v1/admin/explore-home")
    fun update(
        @CurrentUserId userId: Long,
        @Valid @RequestBody request: ExploreHomeUpdateRequest,
    ): ExploreHomeResponse = exploreHomeService.update(userId, request)
}
