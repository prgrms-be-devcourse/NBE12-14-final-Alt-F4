
package com.team4.live_calendar.global.testsupport.service

import com.team4.live_calendar.domain.user.entity.User
import com.team4.live_calendar.global.testsupport.dto.TestResourceType
import jakarta.persistence.EntityManager
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.annotation.Transactional
import java.util.UUID
import kotlin.test.assertEquals

@SpringBootTest
@Transactional
class TestSupportServiceTest(
    @Autowired private val testSupportService: TestSupportService,
    @Autowired private val entityManager: EntityManager,
    @Autowired private val jdbcTemplate: JdbcTemplate,
) {

    @Test
    fun `테스트 실행 ID에 등록된 사용자만 삭제한다`() {
        // given
        val firstRunId = UUID.randomUUID().toString()
        val secondRunId = UUID.randomUUID().toString()

        val firstUser = User.signUp(
            "k6-first-${UUID.randomUUID()}@test.com",
            "{bcrypt}hash",
            "첫 번째 테스트 사용자",
        )

        val secondUser = User.signUp(
            "k6-second-${UUID.randomUUID()}@test.com",
            "{bcrypt}hash",
            "두 번째 테스트 사용자",
        )

        entityManager.persist(firstUser)
        entityManager.persist(secondUser)
        entityManager.flush()

        val firstUserId = checkNotNull(firstUser.id)
        val secondUserId = checkNotNull(secondUser.id)

        testSupportService.registerResource(
            firstRunId,
            TestResourceType.USER,
            firstUserId.toString(),
        )

        testSupportService.registerResource(
            secondRunId,
            TestResourceType.USER,
            secondUserId.toString(),
        )

        // when
        val result = testSupportService.cleanupRun(firstRunId)

        // then
        assertEquals(firstRunId, result.testRunId)

        assertEquals(
            0L,
            countUser(firstUserId),
        )

        assertEquals(
            1L,
            countUser(secondUserId),
        )

        assertEquals(
            0L,
            countRegisteredResource(firstRunId),
        )

        assertEquals(
            1L,
            countRegisteredResource(secondRunId),
        )
    }

    @Test
    fun `이미 정리한 테스트 실행 ID를 다시 정리해도 오류가 발생하지 않는다`() {
        // given
        val testRunId = UUID.randomUUID().toString()

        val user = User.signUp(
            "k6-cleanup-${UUID.randomUUID()}@test.com",
            "{bcrypt}hash",
            "정리 테스트 사용자",
        )

        entityManager.persist(user)
        entityManager.flush()

        val userId = checkNotNull(user.id)

        testSupportService.registerResource(
            testRunId,
            TestResourceType.USER,
            userId.toString(),
        )

        // when
        testSupportService.cleanupRun(testRunId)
        val result = testSupportService.cleanupRun(testRunId)

        // then
        assertEquals(testRunId, result.testRunId)
        assertEquals(emptyMap(), result.deleted)
        assertEquals(0L, countUser(userId))
        assertEquals(0L, countRegisteredResource(testRunId))
    }

    private fun countUser(userId: Long): Long =
        jdbcTemplate.queryForObject(
            "SELECT COUNT(*) FROM users WHERE id = ?",
            Long::class.java,
            userId,
        ) ?: 0L

    private fun countRegisteredResource(testRunId: String): Long =
        jdbcTemplate.queryForObject(
            "SELECT COUNT(*) FROM k6_test_run_resources WHERE test_run_id = ?",
            Long::class.java,
            testRunId,
        ) ?: 0L
}
