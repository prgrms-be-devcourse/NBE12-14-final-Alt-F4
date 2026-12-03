
package com.team4.live_calendar.global.testsupport.controller

import com.team4.live_calendar.global.security.CurrentUserId
import com.team4.live_calendar.global.testsupport.config.TestSupportProperties
import com.team4.live_calendar.global.testsupport.dto.TestResourceRegisterRequest
import com.team4.live_calendar.global.testsupport.dto.TestResourceType
import com.team4.live_calendar.global.testsupport.dto.TestRunCleanupResponse
import com.team4.live_calendar.global.testsupport.service.TestSupportService
import jakarta.validation.Valid
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.server.ResponseStatusException
import java.security.MessageDigest
import java.util.UUID

@RestController
@RequestMapping("/api/v1/test-support")
class TestSupportController(
    private val testSupportService: TestSupportService,
    private val testSupportProperties: TestSupportProperties,
) {

    @PostMapping("/runs/{testRunId}/resources")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun registerResource(
        @CurrentUserId userId: Long,
        @PathVariable testRunId: String,
        @RequestHeader(name = TEST_SUPPORT_SECRET_HEADER, required = false) secret: String?,
        @Valid @RequestBody request: TestResourceRegisterRequest,
    ) {
        validateAccess(secret)

        val runId = validateTestRunId(testRunId)
        val resourceId = when (request.resourceType) {
            TestResourceType.USER -> {
                if (request.resourceId != null) {
                    throw ResponseStatusException(HttpStatus.BAD_REQUEST, "USER 리소스는 resourceId를 전달할 수 없습니다.")
                }
                userId.toString()
            }
            else -> request.resourceId
                ?.takeIf { it.isNotBlank() }
                ?: throw ResponseStatusException(HttpStatus.BAD_REQUEST, "resourceId가 필요합니다.")
        }

        testSupportService.registerResource(runId, request.resourceType, resourceId)
    }

    @DeleteMapping("/runs/{testRunId}")
    fun cleanupRun(
        @PathVariable testRunId: String,
        @RequestHeader(name = TEST_SUPPORT_SECRET_HEADER, required = false) secret: String?,
    ): TestRunCleanupResponse {
        validateAccess(secret)

        val runId = validateTestRunId(testRunId)
        return testSupportService.cleanupRun(runId)
    }

    private fun validateAccess(secret: String?) {
        if (!testSupportProperties.enabled || testSupportProperties.secret.isBlank()) {
            throw ResponseStatusException(HttpStatus.NOT_FOUND)
        }

        if (secret.isNullOrBlank() || !MessageDigest.isEqual(
                testSupportProperties.secret.toByteArray(Charsets.UTF_8),
                secret.toByteArray(Charsets.UTF_8),
            )
        ) {
            throw ResponseStatusException(HttpStatus.FORBIDDEN)
        }
    }

    private fun validateTestRunId(testRunId: String): String {
        val uuid = runCatching { UUID.fromString(testRunId) }.getOrNull()
            ?: throw ResponseStatusException(HttpStatus.BAD_REQUEST, "testRunId는 UUID 형식이어야 합니다.")

        if (uuid.toString() != testRunId) {
            throw ResponseStatusException(HttpStatus.BAD_REQUEST, "testRunId는 표준 UUID 형식이어야 합니다.")
        }

        return testRunId
    }

    companion object {
        private const val TEST_SUPPORT_SECRET_HEADER = "X-Test-Support-Secret"
    }
}
