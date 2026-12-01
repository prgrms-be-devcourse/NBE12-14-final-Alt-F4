package com.team4.live_calendar.domain.auth.service

import com.team4.live_calendar.domain.auth.dto.LoginRequest
import com.team4.live_calendar.domain.auth.dto.SignupRequest
import com.team4.live_calendar.domain.auth.dto.SignupResponse
import com.team4.live_calendar.domain.user.entity.User
import com.team4.live_calendar.domain.user.repository.UserRepository
import com.team4.live_calendar.global.exception.BusinessException
import com.team4.live_calendar.global.exception.ErrorCode
import com.team4.live_calendar.global.security.JwtTokenProvider
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
@Transactional(readOnly = true)
class AuthService(
    private val userRepository: UserRepository,
    private val passwordEncoder: PasswordEncoder,
    private val jwtTokenProvider: JwtTokenProvider,
    private val refreshTokenService: RefreshTokenService,
) {

    @Transactional
    fun signup(request: SignupRequest): SignupResponse {
        val email = User.normalizeEmail(request.email)
        if (userRepository.existsByEmail(email)) {
            throw BusinessException(ErrorCode.DUPLICATE_EMAIL)
        }

        val user = User.signUp(
            email = email,
            passwordHash = requireNotNull(passwordEncoder.encode(request.password)),
            nickname = request.nickname,
        )

        val saved = try {
            userRepository.saveAndFlush(user)
        } catch (e: DataIntegrityViolationException) {
            throw BusinessException(ErrorCode.DUPLICATE_EMAIL)
        }
        return SignupResponse(requireNotNull(saved.id))
    }

    @Transactional
    fun login(request: LoginRequest): AuthTokens {
        val user = userRepository.findByEmail(User.normalizeEmail(request.email))
        val passwordHash = user?.passwordHash
        if (user == null || passwordHash == null || !passwordEncoder.matches(request.password, passwordHash)) {
            throw BusinessException(ErrorCode.INVALID_CREDENTIALS)
        }
        return issueTokens(user)
    }

    // 재사용 감지로 토큰 가족을 폐기한 뒤 401을 던지므로, 그 폐기가 커밋되도록 BusinessException으로는 롤백하지 않는다
    @Transactional(noRollbackFor = [BusinessException::class])
    fun refresh(rawRefreshToken: String): AuthTokens {
        val consumed = refreshTokenService.consume(rawRefreshToken)
        return issueTokens(consumed.user, consumed.familyId)
    }

    @Transactional
    fun logout(rawRefreshToken: String) {
        refreshTokenService.revoke(rawRefreshToken)
    }

    // 로그인·재발급 공통: 새 Access Token과 새 Refresh Token을 함께 발급한다
    // familyId가 없으면(로그인) 새 토큰 가족을 시작한다
    private fun issueTokens(user: User, familyId: String? = null) = AuthTokens(
        accessToken = jwtTokenProvider.createAccessToken(requireNotNull(user.id)),
        accessTokenExpiresIn = jwtTokenProvider.accessTokenExpirySeconds,
        refreshToken = if (familyId == null) refreshTokenService.issue(user) else refreshTokenService.issue(user, familyId),
    )

}