package com.team4.live_calendar.domain.user.controller

import com.team4.live_calendar.domain.user.entity.User
import com.team4.live_calendar.global.publicid.PublicIdKind
import com.team4.live_calendar.global.publicid.PublicIds
import jakarta.persistence.EntityManager
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.patch
import org.springframework.transaction.annotation.Transactional

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class UserUpdateControllerTest(
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val publicIds: PublicIds,
    @Autowired private val em: EntityManager,
) {

    private lateinit var user: User

    @BeforeEach
    fun setUp() {
        user = User.signUp("member@mail.com", "{bcrypt}hash", "회원").also { em.persist(it) }
    }

    private fun loginAs(user: User) =
        authentication(UsernamePasswordAuthenticationToken(user.id.toString(), null, emptyList()))

    private fun changeNickname(nickname: String, login: Boolean = true) =
        mockMvc.patch("/api/v1/users/me") {
            if (login) with(loginAs(user))
            contentType = MediaType.APPLICATION_JSON
            content = """{"nickname":"$nickname"}"""
        }

    @Test
    fun `닉네임을 바꾸면 200과 바뀐 내 정보를 주고 태그는 그대로다`() {
        // given
        val tag = publicIds.encode(PublicIdKind.USER, requireNotNull(user.id))

        // when
        val result = changeNickname("새닉네임1")

        // then
        result.andExpect {
            status { isOk() }
            jsonPath("$.nickname") { value("새닉네임1") }
            jsonPath("$.tag") { value(tag) }
            jsonPath("$.email") { value("member@mail.com") }
        }
        mockMvc.get("/api/v1/users/me") { with(loginAs(user)) }
            .andExpect { jsonPath("$.nickname") { value("새닉네임1") } }
    }

    @Test
    fun `다른 회원이 쓰는 닉네임으로도 바꿀 수 있다`() {
        // given
        em.persist(User.signUp("other@mail.com", "{bcrypt}hash", "같은이름"))

        // when
        val result = changeNickname("같은이름")

        // then
        result.andExpect { status { isOk() } }
    }

    @Test
    fun `가입과 같은 닉네임 규칙을 어기면 400 INVALID_INPUT이고 닉네임은 그대로다`() {
        // given
        val nicknames = listOf("가", "가".repeat(21), "모임#방장", "모임 방장", "방장!", "")

        nicknames.forEach { nickname ->
            // when
            val result = changeNickname(nickname)

            // then
            result.andExpect {
                status { isBadRequest() }
                jsonPath("$.code") { value("INVALID_INPUT") }
                jsonPath("$.errors[0].field") { value("nickname") }
            }
        }
        mockMvc.get("/api/v1/users/me") { with(loginAs(user)) }
            .andExpect { jsonPath("$.nickname") { value("회원") } }
    }

    @Test
    fun `로그인하지 않으면 401`() {
        // when
        val result = changeNickname("새닉네임", login = false)

        // then
        result.andExpect { status { isUnauthorized() } }
    }

}
