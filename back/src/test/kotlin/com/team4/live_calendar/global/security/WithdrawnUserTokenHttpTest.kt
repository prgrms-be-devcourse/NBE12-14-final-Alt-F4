package com.team4.live_calendar.global.security

import com.team4.live_calendar.domain.user.entity.User
import jakarta.persistence.EntityManager
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.HttpHeaders
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.transaction.annotation.Transactional
import java.time.Instant
import java.time.temporal.ChronoUnit
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

// 탈퇴 회원 목록에 오른 회원의 Access Token은 서명·만료가 맞아도 모든 API에서 401이다
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class WithdrawnUserTokenHttpTest(
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val jwtTokenProvider: JwtTokenProvider,
    @Autowired private val withdrawnUserTokens: WithdrawnUserTokens,
    @Autowired private val em: EntityManager,
) {

    private fun newUser(): User = User.signUp("token@mail.com", "{bcrypt}hash", "회원").also { em.persist(it) }

    private fun getGroups(token: String) =
        mockMvc.get("/api/v1/groups") { header(HttpHeaders.AUTHORIZATION, "Bearer $token") }

    @Test
    fun `탈퇴한 회원의 남은 Access Token은 조회 API에서도 401이다`() {
        // given
        val user = newUser()
        val token = jwtTokenProvider.createAccessToken(requireNotNull(user.id))
        getGroups(token).andExpect { status { isOk() } }
        withdrawnUserTokens.onWithdrawn(UserWithdrawnEvent(requireNotNull(user.id), Instant.now()))

        // when
        val response = getGroups(token).andExpect {
            status { isUnauthorized() }
            jsonPath("$.code") { value("UNAUTHORIZED") }
        }.andReturn().response

        // then
        // 만료된 토큰과 같은 invalid_token이고, 헤더에 탈퇴 여부를 드러내지 않는다
        val header = assertNotNull(response.getHeader(HttpHeaders.WWW_AUTHENTICATE))
        assertTrue(header.contains("invalid_token"))
        assertFalse(header.contains("withdraw", ignoreCase = true))
    }

    @Test
    fun `탈퇴한 지 Access Token 수명이 지난 회원은 목록에서 빠진다`() {
        // given
        val user = newUser()

        // when
        withdrawnUserTokens.onWithdrawn(UserWithdrawnEvent(requireNotNull(user.id), Instant.now().minus(31, ChronoUnit.MINUTES)))

        // then
        assertFalse(withdrawnUserTokens.isWithdrawn(requireNotNull(user.id)))
    }

    @Test
    fun `서버가 다시 켜지면 Access Token 수명 안에 탈퇴한 회원만 다시 읽는다`() {
        // given
        val recent = newUser().also { it.withdraw(Instant.now().minus(10, ChronoUnit.MINUTES)) }
        val old = User.signUp("old@mail.com", "{bcrypt}hash", "회원")
            .also { em.persist(it) }
            .also { it.withdraw(Instant.now().minus(40, ChronoUnit.MINUTES)) }
        em.flush()

        // when
        withdrawnUserTokens.afterSingletonsInstantiated()

        // then
        assertTrue(withdrawnUserTokens.isWithdrawn(requireNotNull(recent.id)))
        assertFalse(withdrawnUserTokens.isWithdrawn(requireNotNull(old.id)))
    }
}
