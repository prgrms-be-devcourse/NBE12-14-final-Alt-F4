package com.team4.live_calendar.global.security

import org.springframework.security.oauth2.core.OAuth2Error
import org.springframework.security.oauth2.core.OAuth2ErrorCodes
import org.springframework.security.oauth2.core.OAuth2TokenValidator
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult
import org.springframework.security.oauth2.jwt.Jwt

// 서명·만료·발급자가 맞아도 탈퇴한 회원의 토큰이면 거절한다. HTTP API·SSE·STOMP 연결이 모두 같은 JwtDecoder를 지난다
class WithdrawnUserTokenValidator(
    private val withdrawnUserTokens: WithdrawnUserTokens,
) : OAuth2TokenValidator<Jwt> {

    override fun validate(token: Jwt): OAuth2TokenValidatorResult {
        val userId = token.subject?.toLongOrNull() ?: return OAuth2TokenValidatorResult.success()
        if (!withdrawnUserTokens.isWithdrawn(userId)) return OAuth2TokenValidatorResult.success()
        // 설명은 WWW-Authenticate 헤더에 들어가므로 ASCII로 쓰고, 탈퇴 여부는 드러내지 않는다 (만료된 토큰과 같은 401)
        return OAuth2TokenValidatorResult.failure(OAuth2Error(OAuth2ErrorCodes.INVALID_TOKEN, "The token is no longer valid", null))
    }
}
