package com.team4.live_calendar.global.publicid

import org.junit.jupiter.api.Test
import org.springframework.format.support.DefaultFormattingConversionService
import org.springframework.http.MediaType
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.json.JsonMapper
import tools.jackson.module.kotlin.KotlinModule

// 스프링 컨텍스트 없이 변환기만 붙인 MockMvc로 경로·쿼리·본문·응답의 코드 변환을 본다
class PublicIdConversionTest {

    private val publicIds = PublicIds(
        PublicIdProperties(
            alphabets = mapOf(
                PublicIdKind.ROOM to "9T1CV48Z7FQGS0KY3HMBAJWNXD2PR6E5",
                PublicIdKind.USER to "D7KS2RHYQ3FEAX1BJGZVT5WMNC694P80",
                PublicIdKind.SHARE to "K0DT7M1EV8N2FW9P3GXAQ4HYBR5JZCS6",
                PublicIdKind.CALENDAR to "GQP670ZEXFKD4B853WS9THVNJ1MY2RAC",
                PublicIdKind.EVENT to "M5AEP40SW3N8VKRQ1ZHXF269JYBGDT7C",
                PublicIdKind.GROUP to "WZ7CJSRTB056N3YDE2FM1HQ4GVX9P8AK",
                PublicIdKind.CATEGORY to "QY2F3DEPVZHBNXJ568WMCRG1S4T9AK07",
                PublicIdKind.CALENDAR_INVITATION to "XN3A5J0RDZE1VMYGCSQWF976TKH8B24P",
                PublicIdKind.ROOM_INVITATION to "BVZXEJS8TQK2D9H6FWN4P37RM0C5Y1AG",
                PublicIdKind.NOTIFICATION to "TA0XNJ2S76HMG8KD5BC3Z4QEFPWRY1V9",
                PublicIdKind.SHARED_EVENT to "Q3ZTNXYM9W5BK0AFSGEJ1PV46RCD7H82",
                PublicIdKind.SUBSCRIPTION to "A1NP7VZD0XFWJQKHT8BS496GR3M5YEC2",
                PublicIdKind.ROOM_MESSAGE to "14SYCFVDMH6XBREGAPKW5Z8N7032J9QT",
                PublicIdKind.EXPLORE_CATEGORY to "25GQKP7DCFH0W34BRAY1M6XSNV9JZ8ET",
            ),
            minLength = 6,
        ),
    )

    private val jsonMapper = JsonMapper.builder()
        .addModule(KotlinModule.Builder().build())
        .addModule(PublicIdJacksonModule(publicIds))
        .build()

    private val mockMvc = MockMvcBuilders.standaloneSetup(TestController())
        .setConversionService(DefaultFormattingConversionService().apply { addFormatterForFieldAnnotation(PublicIdFormatterFactory(publicIds)) })
        .setMessageConverters(JacksonJsonHttpMessageConverter(jsonMapper))
        .build()

    private fun calendar(id: Long) = publicIds.encode(PublicIdKind.CALENDAR, id)

    private fun event(id: Long) = publicIds.encode(PublicIdKind.EVENT, id)

    data class Body(
        @PublicId(PublicIdKind.CALENDAR) val calendarId: Long,
        @PublicId(PublicIdKind.CATEGORY) val categoryId: Long?,
        @PublicId(PublicIdKind.EVENT) val eventIds: List<Long>,
        val count: Long,
    )

    @RestController
    class TestController {
        @GetMapping("/calendars/{calendarId}")
        fun path(
            @PathVariable @PublicId(PublicIdKind.CALENDAR) calendarId: Long,
            @RequestParam(required = false) @PublicId(PublicIdKind.EVENT) before: Long?,
            @RequestParam(required = false) @PublicId(PublicIdKind.EVENT) eventIds: List<Long>?,
        ): Map<String, Any?> = mapOf("calendarId" to calendarId, "before" to before, "eventIds" to eventIds)

        @PostMapping("/bodies")
        fun body(@RequestBody body: Body): Body = body
    }

    @Test
    fun `경로와 쿼리의 코드는 숫자 PK로 바뀐다`() {
        // when & then
        mockMvc.get("/calendars/{id}", calendar(12)) {
            param("before", event(7))
            param("eventIds", "${event(1)},${event(2)}")
        }.andExpect {
            status { isOk() }
            jsonPath("$.calendarId") { value(12) }
            jsonPath("$.before") { value(7) }
            jsonPath("$.eventIds[1]") { value(2) }
        }
    }

    @Test
    fun `쿼리 목록을 여러 번 나눠 보내도 원소마다 바뀐다`() {
        // when & then
        mockMvc.get("/calendars/{id}", calendar(12)) {
            param("eventIds", event(1), event(2))
        }.andExpect {
            status { isOk() }
            jsonPath("$.eventIds[0]") { value(1) }
            jsonPath("$.eventIds[1]") { value(2) }
        }
    }

    @Test
    fun `경로의 코드를 못 읽으면 어느 행과도 맞지 않는 UNKNOWN이 된다`() {
        // when & then
        mockMvc.get("/calendars/{id}", "!!").andExpect {
            status { isOk() }
            jsonPath("$.calendarId") { value(PublicIds.UNKNOWN) }
        }
    }

    @Test
    fun `다른 종류의 코드는 읽히지 않는다`() {
        // when & then
        mockMvc.get("/calendars/{id}", event(12)).andExpect {
            status { isOk() }
            jsonPath("$.calendarId") { value(PublicIds.UNKNOWN) }
        }
    }

    @Test
    fun `숫자 PK를 경로와 쿼리에 그대로 넣어도 읽히지 않는다`() {
        // when & then
        mockMvc.get("/calendars/12") {
            param("before", "7")
        }.andExpect {
            status { isOk() }
            jsonPath("$.calendarId") { value(PublicIds.UNKNOWN) }
            jsonPath("$.before") { value(PublicIds.UNKNOWN) }
        }
    }

    @Test
    fun `본문의 코드는 숫자 PK로 읽고 응답은 다시 코드로 쓴다`() {
        // given
        val body = """{"calendarId":"${calendar(3)}","categoryId":null,"eventIds":["${event(4)}","${event(5)}"],"count":9}"""

        // when & then
        mockMvc.post("/bodies") {
            contentType = MediaType.APPLICATION_JSON
            content = body
        }.andExpect {
            status { isOk() }
            jsonPath("$.calendarId") { value(calendar(3)) }
            jsonPath("$.categoryId") { doesNotExist() }
            jsonPath("$.eventIds[1]") { value(event(5)) }
            jsonPath("$.count") { value(9) }
        }
    }

    @Test
    fun `본문의 코드를 못 읽으면 UNKNOWN이 된다`() {
        // given
        val body = """{"calendarId":"!!","categoryId":"${event(1)}","eventIds":["!!"],"count":9}"""

        // when & then
        mockMvc.post("/bodies") {
            contentType = MediaType.APPLICATION_JSON
            content = body
        }.andExpect {
            status { isOk() }
            jsonPath("$.calendarId") { value(calendar(PublicIds.UNKNOWN)) }
            jsonPath("$.categoryId") { value(publicIds.encode(PublicIdKind.CATEGORY, PublicIds.UNKNOWN)) }
            jsonPath("$.eventIds[0]") { value(event(PublicIds.UNKNOWN)) }
        }
    }

    @Test
    fun `본문에 숫자 PK를 넣으면 400이다`() {
        // given
        val body = """{"calendarId":3,"categoryId":null,"eventIds":[],"count":9}"""

        // when & then
        mockMvc.post("/bodies") {
            contentType = MediaType.APPLICATION_JSON
            content = body
        }.andExpect {
            status { isBadRequest() }
        }
    }
}
