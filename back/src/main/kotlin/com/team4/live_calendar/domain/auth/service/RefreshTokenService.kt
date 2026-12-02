package com.team4.live_calendar.domain.auth.service

import com.team4.live_calendar.domain.auth.entity.RefreshToken
import com.team4.live_calendar.domain.auth.repository.RefreshTokenRepository
import com.team4.live_calendar.domain.user.entity.User
import com.team4.live_calendar.global.exception.BusinessException
import com.team4.live_calendar.global.exception.ErrorCode
import com.team4.live_calendar.global.security.JwtProperties
import com.team4.live_calendar.global.security.OpaqueToken
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Duration
import java.time.Instant
import java.util.UUID

// Refresh Token 발급·사용(Rotation)·폐기. 원문은 돌려주기만 하고 DB에는 해시만 저장한다
@Service
class RefreshTokenService(
    private val refreshTokenRepository: RefreshTokenRepository,
    private val jwtProperties: JwtProperties,
) {
    // familyId: 로그인이면 새 가족, 재발급이면 쓴 토큰의 가족을 잇는다
    @Transactional
    fun issue(user: User, familyId: String = UUID.randomUUID().toString()): String {
        val rawToken = OpaqueToken.generate()
        refreshTokenRepository.save(
            RefreshToken.create(
                user = user,
                tokenHash = OpaqueToken.hash(rawToken),
                expiresAt = Instant.now().plus(jwtProperties.refreshTokenExpiry),
                familyId = familyId,
            ),
        )
        return rawToken
    }

    // Rotation + 재사용 감지 (OAuth 보안 모범 사례 RFC 9700)
    // - 처음 쓰는 토큰: 사용 시각을 남기고 같은 가족으로 새 토큰을 준다 (쓴 토큰은 지우지 않는다)
    // - 이미 쓴 토큰이 유예 시간(30초) 안에 다시 옴: 새 토큰 응답이 유실된 재시도로 보고 같은 가족으로 하나 더 준다
    // - 유예 시간 뒤에 다시 옴: 탈취된 토큰의 재사용으로 보고 가족 전체를 폐기한 뒤 401 → 공격자와 사용자 모두 다시 로그인
    // 폐기를 커밋해야 하므로 BusinessException으로는 롤백하지 않는다 (부르는 AuthService.refresh도 같은 설정)
    // 다른 실패(없음·만료)는 아무것도 바꾸지 않아 롤백할 것이 없다
    // 돌려주는 User는 LAZY 프록시라 id만 쓸 수 있다 (email 등을 읽으면 LazyInitializationException)
    @Transactional(noRollbackFor = [BusinessException::class])
    fun consume(rawToken: String): ConsumedRefreshToken {
        val token = refreshTokenRepository.findByTokenHashForUpdate(OpaqueToken.hash(rawToken))
            ?: throw BusinessException(ErrorCode.INVALID_REFRESH_TOKEN)
        val now = Instant.now()
        if (token.isExpired(now)) {
            throw BusinessException(ErrorCode.INVALID_REFRESH_TOKEN)
        }
        val usedAt = token.usedAt
        when {
            usedAt == null -> token.markUsed(now)
            now.isAfter(usedAt.plus(REUSE_GRACE)) -> {
                refreshTokenRepository.deleteAllByFamilyId(token.familyId)
                logger.warn(
                    "Refresh token reuse outside grace period; revoking token family (secondsSinceFirstUse={})",
                    Duration.between(usedAt, now).seconds,
                )
                throw BusinessException(ErrorCode.INVALID_REFRESH_TOKEN)
            }
            // 유예 시간 안: 앞서 준 새 토큰은 폐기하지 않는다. 여러 탭이 동시에 재발급한 경우 다른 탭의 토큰을 죽이지 않게
        }
        return ConsumedRefreshToken(token.user, token.familyId)
    }

    // 로그아웃: 이 로그인에서 이어진 토큰 전체를 폐기한다
    @Transactional
    fun revoke(rawToken: String) {
        val token = refreshTokenRepository.findByTokenHash(OpaqueToken.hash(rawToken)) ?: return
        refreshTokenRepository.deleteAllByFamilyId(token.familyId)
    }

    companion object {
        private val logger = LoggerFactory.getLogger(RefreshTokenService::class.java)
        // 새 토큰 응답이 유실된 재시도는 덮고, 탈취된 토큰이 통할 수 있는 창은 짧게
        val REUSE_GRACE: Duration = Duration.ofSeconds(30)
    }

}
