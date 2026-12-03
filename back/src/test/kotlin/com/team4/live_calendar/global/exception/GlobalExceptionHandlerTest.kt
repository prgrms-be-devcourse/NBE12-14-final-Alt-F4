package com.team4.live_calendar.global.exception

import org.junit.jupiter.api.Test
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.http.ProblemDetail
import org.springframework.http.ResponseEntity
import org.springframework.orm.ObjectOptimisticLockingFailureException
import java.sql.BatchUpdateException
import java.sql.SQLIntegrityConstraintViolationException
import kotlin.test.assertEquals

// 무결성 오류 중 FK 오류(1451, 1452)만 409로 바꾸고, 나머지는 지금처럼 500인지 본다 (스프링 없이)
// 지워진 줄을 UPDATE한 낙관적 잠금 실패도 409인지 본다
class GlobalExceptionHandlerTest {

    private val handler = GlobalExceptionHandler()

    private fun violation(errorCode: Int) = DataIntegrityViolationException(
        "could not execute statement",
        SQLIntegrityConstraintViolationException("constraint fails", "23000", errorCode),
    )

    private fun ResponseEntity<ProblemDetail>.code() = body?.properties?.get("code")

    @Test
    fun `자식 줄을 넣는데 부모가 없는 FK 오류(1452)는 409 CONCURRENT_UPDATE_CONFLICT다`() {
        // when
        val response = handler.handleDataIntegrityViolation(violation(1452))

        // then
        assertEquals(409, response.statusCode.value())
        assertEquals("CONCURRENT_UPDATE_CONFLICT", response.code())
    }

    @Test
    fun `부모를 지우는데 자식이 있는 FK 오류(1451)는 409 CONCURRENT_UPDATE_CONFLICT다`() {
        // when
        val response = handler.handleDataIntegrityViolation(violation(1451))

        // then
        assertEquals(409, response.statusCode.value())
        assertEquals("CONCURRENT_UPDATE_CONFLICT", response.code())
    }

    @Test
    fun `겉의 SQLException이 FK 오류가 아니어도 안쪽에 FK 오류가 있으면 409다`() {
        // given: 배치를 켜면 BatchUpdateException 안에 실제 오류가 들어 있을 수 있다
        val batch = BatchUpdateException("batch failed", "23000", 0, IntArray(0), SQLIntegrityConstraintViolationException("constraint fails", "23000", 1452))

        // when
        val response = handler.handleDataIntegrityViolation(DataIntegrityViolationException("could not execute batch", batch))

        // then
        assertEquals(409, response.statusCode.value())
    }

    @Test
    fun `유니크 위반(1062)은 지금처럼 500이다`() {
        // when
        val response = handler.handleDataIntegrityViolation(violation(1062))

        // then
        assertEquals(500, response.statusCode.value())
        assertEquals("INTERNAL_SERVER_ERROR", response.code())
    }

    @Test
    fun `SQLException이 없는 무결성 오류는 지금처럼 500이다`() {
        // when
        val response = handler.handleDataIntegrityViolation(DataIntegrityViolationException("no sql cause"))

        // then
        assertEquals(500, response.statusCode.value())
        assertEquals("INTERNAL_SERVER_ERROR", response.code())
    }

    @Test
    fun `지워진 줄을 UPDATE한 낙관적 잠금 실패는 409 CONCURRENT_UPDATE_CONFLICT다`() {
        // given: Hibernate가 UPDATE 결과 0줄을 알리면 스프링이 이 예외로 바꾼다
        val stale = ObjectOptimisticLockingFailureException("EventCategory", 1L)

        // when
        val response = handler.handleOptimisticLockingFailure(stale)

        // then
        assertEquals(409, response.statusCode.value())
        assertEquals("CONCURRENT_UPDATE_CONFLICT", response.code())
    }
}
