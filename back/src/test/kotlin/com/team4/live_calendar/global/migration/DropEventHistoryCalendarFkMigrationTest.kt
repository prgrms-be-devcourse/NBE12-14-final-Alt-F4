package com.team4.live_calendar.global.migration

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.core.io.ClassPathResource
import org.springframework.jdbc.core.ConnectionCallback
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.init.ScriptUtils
import java.sql.Connection
import kotlin.test.assertEquals

// V19: event_histories.calendar_id → calendars FK를 있을 때만 지운다 (V6는 만들지 않지만 운영 DB에는 있는 것으로 보인다)
// 테스트 DB는 Flyway가 V19까지 적용한 상태라 FK가 없다. FK를 직접 만들어 운영 상태를 흉내 낸다
// DDL은 MySQL에서 바로 커밋되므로 @Transactional을 쓰지 않고, 끝나면 스크립트를 다시 돌려 FK를 남기지 않는다
@SpringBootTest
class DropEventHistoryCalendarFkMigrationTest(
    @Autowired private val jdbcTemplate: JdbcTemplate,
) {

    @AfterEach
    fun tearDown() {
        onOneConnection { runMigration(it) }
    }

    @Test
    fun `이력에서 캘린더로 가는 FK가 있으면 지운다`() {
        onOneConnection { connection ->
            // given: 운영처럼 FK가 있다
            addHistoryCalendarFks(connection, "fk_test_history_calendar")
            assertEquals(1, historyCalendarFkCount())

            // when
            runMigration(connection)

            // then
            assertEquals(0, historyCalendarFkCount())
        }
    }

    @Test
    fun `같은 FK가 여러 개여도 모두 지운다`() {
        onOneConnection { connection ->
            // given: 하나라도 남으면 캘린더 삭제가 계속 막힌다
            addHistoryCalendarFks(connection, "fk_test_history_calendar_a", "fk_test_history_calendar_b")
            assertEquals(2, historyCalendarFkCount())

            // when
            runMigration(connection)

            // then
            assertEquals(0, historyCalendarFkCount())
        }
    }

    @Test
    fun `FK가 없으면 아무것도 하지 않고 끝난다`() {
        onOneConnection { connection ->
            // given: Flyway가 만든 그대로라 FK가 없다
            assertEquals(0, historyCalendarFkCount())

            // when: 실패 없이 끝나야 한다
            runMigration(connection)

            // then
            assertEquals(0, historyCalendarFkCount())
        }
    }

    // SET FOREIGN_KEY_CHECKS와 사용자 변수(@drop_list)는 연결마다 따로라서 한 연결에서 돌린다
    private fun onOneConnection(block: (Connection) -> Unit) {
        jdbcTemplate.execute(ConnectionCallback { block(it) })
    }

    // 다른 테스트가 남긴 이력이 있어도 FK를 만들 수 있게 검사를 잠깐 끈다
    // 실패해도 검사가 꺼진 연결이 풀로 돌아가 다른 테스트에 쓰이지 않게 finally에서 되돌린다
    private fun addHistoryCalendarFks(connection: Connection, vararg names: String) {
        connection.createStatement().use {
            it.execute("SET FOREIGN_KEY_CHECKS = 0")
            try {
                names.forEach { name ->
                    it.execute("ALTER TABLE event_histories ADD CONSTRAINT $name FOREIGN KEY (calendar_id) REFERENCES calendars (id)")
                }
            } finally {
                it.execute("SET FOREIGN_KEY_CHECKS = 1")
            }
        }
    }

    private fun runMigration(connection: Connection) {
        ScriptUtils.executeSqlScript(connection, ClassPathResource("db/migration/V19__drop_event_history_calendar_fk.sql"))
    }

    private fun historyCalendarFkCount(): Int =
        jdbcTemplate.queryForObject(
            """
            SELECT COUNT(*) FROM information_schema.key_column_usage
            WHERE table_schema = DATABASE() AND table_name = 'event_histories'
              AND column_name = 'calendar_id' AND referenced_table_name = 'calendars'
            """.trimIndent(),
            Int::class.java,
        )!!
}
