package com.team4.live_calendar.domain.user.controller

import com.team4.live_calendar.domain.user.dto.UserResponse
import com.team4.live_calendar.domain.user.dto.UserTagResponse
import com.team4.live_calendar.domain.user.dto.UserUpdateRequest
import com.team4.live_calendar.domain.user.dto.UserWithdrawRequest
import com.team4.live_calendar.domain.user.service.UserService
import com.team4.live_calendar.domain.user.service.UserWithdrawalService
import com.team4.live_calendar.global.publicid.PublicId
import com.team4.live_calendar.global.publicid.PublicIdKind
import com.team4.live_calendar.global.security.CurrentUserId
import com.team4.live_calendar.global.security.RefreshTokenCookieFactory
import jakarta.validation.Valid
import org.springframework.http.HttpHeaders
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/api/v1/users")
class UserController(
    private val userService: UserService,
    private val userWithdrawalService: UserWithdrawalService,
    private val cookieFactory: RefreshTokenCookieFactory,
) {

    @GetMapping("/me")
    fun getMe(@CurrentUserId userId: Long): UserResponse = userService.getMe(userId)

    // 지금은 닉네임만. 바뀐 내 정보를 돌려준다
    @PatchMapping("/me")
    fun updateMe(
        @CurrentUserId userId: Long,
        @Valid @RequestBody request: UserUpdateRequest,
    ): UserResponse = userService.updateMe(userId, request)

    // 회원 탈퇴. 비밀번호를 다시 확인하고, 이 기기의 Refresh Token 쿠키도 지운다
    @DeleteMapping("/me")
    fun withdraw(
        @CurrentUserId userId: Long,
        @Valid @RequestBody request: UserWithdrawRequest,
    ): ResponseEntity<Void> {
        userWithdrawalService.withdraw(userId, request)
        return ResponseEntity.noContent()
            .header(HttpHeaders.SET_COOKIE, cookieFactory.expire().toString())
            .build()
    }

    // 조율방 회원 지정 초대에서 대상을 찾을 때 쓴다. 로그인한 회원만 (SecurityConfig 기본 규칙)
    @GetMapping("/tags/{tag}")
    fun findByTag(@PathVariable @PublicId(PublicIdKind.USER) tag: Long): UserTagResponse = userService.findByTag(tag)

}
