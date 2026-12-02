package com.team4.live_calendar.global.security

import com.team4.live_calendar.domain.user.repository.UserRepository
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.Mockito.mock
import java.time.Duration
import kotlin.test.assertNotNull

class JwtConfigTest {

    private fun config(secret: String): JwtConfig {
        val properties = JwtProperties(
            secret = secret,
            issuer = "live-calendar",
            accessTokenExpiry = Duration.ofMinutes(30),
            refreshTokenExpiry = Duration.ofDays(14),
        )
        // 이 테스트는 비밀키 길이만 본다. 탈퇴 회원 목록은 DB를 쓰지 않는 빈 목록으로 둔다
        return JwtConfig(properties, WithdrawnUserTokens(mock(UserRepository::class.java), properties))
    }

    @Test
    fun `비밀키가 32바이트 미만이면 Encoder와 Decoder를 만들 수 없다`() {
        // given
        val config = config("short-secret")

        // when & then
        assertThrows<IllegalArgumentException> { config.jwtEncoder() }
        assertThrows<IllegalArgumentException> { config.jwtDecoder() }
    }

    @Test
    fun `비밀키가 32바이트 이상이면 Encoder와 Decoder를 만든다`() {
        // given
        val config = config("x".repeat(32))

        // when & then
        assertNotNull(config.jwtEncoder())
        assertNotNull(config.jwtDecoder())
    }
}
