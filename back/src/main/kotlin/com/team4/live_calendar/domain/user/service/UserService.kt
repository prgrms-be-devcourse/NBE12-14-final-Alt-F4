package com.team4.live_calendar.domain.user.service

import com.team4.live_calendar.domain.user.dto.UserResponse
import com.team4.live_calendar.domain.user.dto.UserTagResponse
import com.team4.live_calendar.domain.user.dto.UserUpdateRequest
import com.team4.live_calendar.domain.user.repository.UserRepository
import com.team4.live_calendar.global.exception.BusinessException
import com.team4.live_calendar.global.exception.ErrorCode
import com.team4.live_calendar.global.config.AdminProperties
import com.team4.live_calendar.global.publicid.PublicIds
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
@Transactional(readOnly = true)
class UserService(
    private val userRepository: UserRepository,
    private val publicIds: PublicIds,
    private val adminProperties: AdminProperties,
) {
    fun getMe(userId: Long): UserResponse {
        val user = userRepository.findByIdAndDeletedAtIsNull(userId)
            ?: throw BusinessException(ErrorCode.USER_NOT_FOUND)
        return UserResponse.from(user, publicIds, isAdmin(user.email))
    }

    // 닉네임을 바꿔도 태그(회원 번호)는 그대로다. 다른 화면은 닉네임을 매번 회원에서 읽어 새 닉네임이 보인다
    @Transactional
    fun updateMe(userId: Long, request: UserUpdateRequest): UserResponse {
        val user = userRepository.findByIdAndDeletedAtIsNull(userId)
            ?: throw BusinessException(ErrorCode.USER_NOT_FOUND)
        user.changeNickname(request.nickname)
        return UserResponse.from(user, publicIds, isAdmin(user.email))
    }

    // 태그 하나로 회원 한 명을 찾는다. 못 읽는 태그, 탈퇴한 회원도 없는 회원과 같은 404
    fun findByTag(tag: String): UserTagResponse {
        val id = publicIds.user.decode(tag) ?: throw BusinessException(ErrorCode.USER_NOT_FOUND)
        val user = userRepository.findByIdAndDeletedAtIsNull(id) ?: throw BusinessException(ErrorCode.USER_NOT_FOUND)
        return UserTagResponse.from(user, publicIds)
    }

    private fun isAdmin(email: String?): Boolean {
        val normalizedEmail = email?.trim()?.lowercase() ?: return false
        val configuredEmail = adminProperties.email.trim().lowercase()
        return configuredEmail.isNotEmpty() && normalizedEmail == configuredEmail
    }

}
