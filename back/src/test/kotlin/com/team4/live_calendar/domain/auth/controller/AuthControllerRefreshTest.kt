package com.team4.live_calendar.domain.auth.controller

import com.team4.live_calendar.domain.auth.entity.RefreshToken
import com.team4.live_calendar.domain.auth.repository.RefreshTokenRepository
import com.team4.live_calendar.domain.user.repository.UserRepository
import com.team4.live_calendar.global.security.RefreshTokenCookieFactory
import jakarta.persistence.EntityManager
import jakarta.servlet.http.Cookie
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.post
import org.springframework.transaction.annotation.Transactional
import java.security.MessageDigest
import java.time.Instant
import java.util.HexFormat
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class AuthControllerRefreshTest(
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val userRepository: UserRepository,
    @Autowired private val refreshTokenRepository: RefreshTokenRepository,
    @Autowired private val entityManager: EntityManager,
) {
    private val cookieName = RefreshTokenCookieFactory.COOKIE_NAME

    @BeforeEach
    fun setUp() {
        mockMvc.post("/api/v1/auth/signup") {
            contentType = MediaType.APPLICATION_JSON
            content = """{"email":"test@mail.com","password":"password1!","nickname":"test"}"""
        }
    }

    private fun loginAndGetRefreshCookie(): Cookie {
        val response = mockMvc.post("/api/v1/auth/login") {
            contentType = MediaType.APPLICATION_JSON
            content = """{"email":"test@mail.com","password":"password1!"}"""
        }.andReturn().response
        return assertNotNull(response.getCookie(cookieName))
    }

    private fun refresh(cookie: Cookie) =
        mockMvc.post("/api/v1/auth/refresh") { cookie(cookie) }

    @Test
    fun `로그인하면 HttpOnly Refresh Token 쿠키가 발급된다`() {
        // when
        val cookie = loginAndGetRefreshCookie()

        // then
        assertTrue(cookie.isHttpOnly)
        assertEquals("/api/v1/auth", cookie.path)
    }

    @Test
    fun `Refresh Token으로 새 Access Token과 새 Refresh Token을 받는다`() {
        // given
        val old = loginAndGetRefreshCookie()

        // when
        val result = refresh(old)

        // then
        val response = result.andExpect {
            status { isOk() }
            jsonPath("$.accessToken") { exists() }
        }.andReturn().response
        assertNotEquals(old.value, assertNotNull(response.getCookie(cookieName)).value)
    }

    @Test
    fun `재발급에 쓴 토큰을 30초 안에 다시 보내면 응답 유실로 보고 새 토큰을 준다`() {
        // given
        val old = loginAndGetRefreshCookie()
        refresh(old).andExpect { status { isOk() } }

        // when
        val result = refresh(old)

        // then
        result.andExpect {
            status { isOk() }
            jsonPath("$.accessToken") { exists() }
        }
    }

    @Test
    fun `재발급에 쓴 토큰이 30초 뒤에 다시 오면 401이고 그 로그인의 토큰을 모두 폐기한다`() {
        // given: 다른 기기의 로그인 하나와, 재발급으로 새 토큰을 받은 로그인 하나
        val otherDevice = loginAndGetRefreshCookie()
        val old = loginAndGetRefreshCookie()
        val renewed = assertNotNull(refresh(old).andReturn().response.getCookie(cookieName))
        usedSecondsAgo(old, 31)

        // when: 탈취된 옛 토큰이 다시 쓰였다
        val result = refresh(old)

        // then: 재사용을 감지해 이 로그인에서 이어진 새 토큰까지 막고, 다른 기기의 로그인은 그대로
        result.andExpect {
            status { isUnauthorized() }
            jsonPath("$.code") { value("INVALID_REFRESH_TOKEN") }
        }
        refresh(renewed).andExpect { status { isUnauthorized() } }
        refresh(otherDevice).andExpect { status { isOk() } }
    }

    @Test
    fun `로그아웃하면 같은 로그인에서 이어진 토큰이 모두 폐기된다`() {
        // given
        val old = loginAndGetRefreshCookie()
        val renewed = assertNotNull(refresh(old).andReturn().response.getCookie(cookieName))

        // when
        mockMvc.post("/api/v1/auth/logout") { cookie(renewed) }.andExpect { status { isNoContent() } }

        // then: 30초 안이라도 옛 토큰으로 다시 받을 수 없다
        refresh(old).andExpect { status { isUnauthorized() } }
    }

    // 재발급에 쓴 시각을 과거로 옮긴다. 컨텍스트에 남은 토큰 엔티티가 옛 값을 돌려주지 않게 비운다
    private fun usedSecondsAgo(cookie: Cookie, seconds: Long) {
        entityManager.createNativeQuery("update refresh_tokens set used_at = :usedAt where token_hash = :hash")
            .setParameter("usedAt", Instant.now().minusSeconds(seconds))
            .setParameter("hash", sha256Hex(cookie.value))
            .executeUpdate()
        entityManager.flush()
        entityManager.clear()
    }

    @Test
    fun `쿠키 없이 재발급하면 401`() {
        // when
        val result = mockMvc.post("/api/v1/auth/refresh")

        // then
        result.andExpect { status { isUnauthorized() } }
    }

    @Test
    fun `로그아웃하면 쿠키가 만료되고 그 Refresh Token은 더 이상 쓸 수 없다`() {
        // given
        val cookie = loginAndGetRefreshCookie()

        // when
        val logoutResponse = mockMvc.post("/api/v1/auth/logout") { cookie(cookie) }
            .andExpect { status { isNoContent() } }
            .andReturn().response

        // then
        assertEquals(0, assertNotNull(logoutResponse.getCookie(cookieName)).maxAge)
        refresh(cookie).andExpect { status { isUnauthorized() } }
    }

    @Test
    fun `로그아웃 응답이 유실돼 같은 쿠키로 다시 요청해도 성공하고 쿠키를 만료시킨다`() {
        val cookie = loginAndGetRefreshCookie()
        mockMvc.post("/api/v1/auth/logout") { cookie(cookie) }
            .andExpect { status { isNoContent() } }

        val retried = mockMvc.post("/api/v1/auth/logout") { cookie(cookie) }
            .andExpect { status { isNoContent() } }
            .andReturn().response

        val expired = assertNotNull(retried.getCookie(cookieName))
        assertEquals(0, expired.maxAge)
        assertEquals("/api/v1/auth", expired.path)
        refresh(cookie).andExpect { status { isUnauthorized() } }
    }

    @Test
    fun `Refresh 쿠키가 이미 없어도 로그아웃은 성공하고 만료 쿠키를 보낸다`() {
        val response = mockMvc.post("/api/v1/auth/logout")
            .andExpect { status { isNoContent() } }
            .andReturn().response

        assertEquals(0, assertNotNull(response.getCookie(cookieName)).maxAge)
    }

    @Test
    fun `존재하지 않는 Refresh Token이면 401 INVALID_REFRESH_TOKEN`() {
        // when
        val result = refresh(Cookie(cookieName, "unknown-token"))

        // then
        result.andExpect {
            status { isUnauthorized() }
            jsonPath("$.code") { value("INVALID_REFRESH_TOKEN") }
        }
    }

    @Test
    fun `만료된 Refresh Token이면 401 INVALID_REFRESH_TOKEN`() {
        // given
        val user = assertNotNull(userRepository.findByEmail("test@mail.com"))
        val rawToken = "expired-token-for-test"
        refreshTokenRepository.saveAndFlush(
            RefreshToken.create(
                user = user,
                tokenHash = sha256Hex(rawToken),
                expiresAt = Instant.now().minusSeconds(60),
                familyId = "expired-family",
            ),
        )

        // when
        val result = refresh(Cookie(cookieName, rawToken))

        // then
        result.andExpect {
            status { isUnauthorized() }
            jsonPath("$.code") { value("INVALID_REFRESH_TOKEN") }
        }
    }

    @Test
    fun `잘못된 Authorization 헤더가 있으면 permitAll 경로에서도 401이고 Refresh Token은 소모되지 않는다`() {
        // given
        val cookie = loginAndGetRefreshCookie()

        // when
        val result = mockMvc.post("/api/v1/auth/refresh") {
            cookie(cookie)
            header(HttpHeaders.AUTHORIZATION, "Bearer invalid.token.value")
        }

        // then
        result.andExpect { status { isUnauthorized() } }
        refresh(cookie).andExpect { status { isOk() } }
    }

    // RefreshTokenService.hash()와 같은 방식 (테스트에서 DB에 직접 넣을 해시를 만든다)
    private fun sha256Hex(value: String): String =
        HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.toByteArray()))
}
