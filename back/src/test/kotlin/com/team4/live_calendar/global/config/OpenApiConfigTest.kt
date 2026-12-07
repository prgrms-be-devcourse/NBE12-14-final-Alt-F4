package com.team4.live_calendar.global.config

import org.hamcrest.Matchers.contains
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get

@SpringBootTest
@AutoConfigureMockMvc
class OpenApiConfigTest(
    @Autowired private val mockMvc: MockMvc,
) {

    @Test
    fun `API 문서에 Bearer 인증이 정의되고 기본으로 모든 API에 적용된다`() {
        // when
        val result = mockMvc.get("/v3/api-docs")

        // then
        result.andExpect {
            status { isOk() }
            jsonPath("$.components.securitySchemes.bearerAuth.type") { value("http") }
            jsonPath("$.components.securitySchemes.bearerAuth.scheme") { value("bearer") }
            jsonPath("$.security[0].bearerAuth") { exists() }
        }
    }

    @Test
    fun `인증 API는 문서에서 인증 없이 호출하도록 표시된다`() {
        // when
        val result = mockMvc.get("/v3/api-docs")

        // then
        result.andExpect {
            jsonPath("$.paths['/v1/auth/login'].post.security") { isEmpty() }
            jsonPath("$.paths['/v1/auth/refresh'].post.security") { isEmpty() }
        }
    }
    @Test
    fun `공개 ID가 붙은 경로 쿼리와 JSON 필드는 문자열로 문서화된다`() {
        mockMvc.get("/v3/api-docs").andExpect {
            status { isOk() }
            jsonPath("$.paths['/v1/events/{id}'].get.parameters[?(@.name == 'id')].schema.type") { value(contains("string")) }
            jsonPath("$.paths['/v1/events'].get.parameters[?(@.name == 'calendarIds')].schema.items.type") { value(contains("string")) }
            jsonPath("$.components.schemas.EventCreateRequest.properties.calendarId.type") { value("string") }
            jsonPath("$.components.schemas.EventResponse.properties.id.type") { value("string") }
            jsonPath("$.components.schemas.SubscribeBatchRequest.properties.calendarIds.items.type") { value("string") }
            jsonPath("$.components.schemas.SubscribeBatchResponse.properties.subscriptionIds.items.type") { value("string") }
            jsonPath("$.components.schemas.EventResponse.properties.version.type") { value("integer") }
        }
    }
}
