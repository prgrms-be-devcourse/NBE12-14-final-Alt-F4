
package com.team4.live_calendar.global.testsupport.service

import com.team4.live_calendar.global.publicid.PublicIds
import com.team4.live_calendar.global.testsupport.dto.TestResourceType
import com.team4.live_calendar.global.testsupport.dto.TestRunCleanupResponse
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class TestSupportService(
    private val jdbcTemplate: JdbcTemplate,
    private val publicIds: PublicIds,
) {

    @Transactional
    fun registerResource(testRunId: String, resourceType: TestResourceType, resourceId: String) {
        jdbcTemplate.update(
            """
            INSERT IGNORE INTO k6_test_run_resources (test_run_id, resource_type, resource_id)
            VALUES (?, ?, ?)
            """.trimIndent(),
            testRunId,
            resourceType.name,
            resourceId,
        )
    }

    @Transactional
    fun cleanupRun(testRunId: String): TestRunCleanupResponse {
        val resources = jdbcTemplate.query(
            """
            SELECT resource_type, resource_id
            FROM k6_test_run_resources
            WHERE test_run_id = ?
            ORDER BY id
            """.trimIndent(),
            { rs, _ ->
                Resource(
                    type = TestResourceType.valueOf(rs.getString("resource_type")),
                    id = rs.getString("resource_id"),
                )
            },
            testRunId,
        )

        val deleted = mutableMapOf<String, Int>()

        resources.filter { it.type == TestResourceType.ROOM }.forEach {
            publicIds.room.decode(it.id)?.let { roomId ->
                deleteRoom(roomId, deleted)
            }
        }

        resources.filter { it.type == TestResourceType.EVENT }.forEach {
            it.id.toLongOrNull()?.let { eventId ->
                deleteEvent(eventId, deleted)
            }
        }

        resources.filter { it.type == TestResourceType.CALENDAR }.forEach {
            it.id.toLongOrNull()?.let { calendarId ->
                deleteCalendar(calendarId, deleted)
            }
        }

        resources.filter { it.type == TestResourceType.USER }.forEach {
            it.id.toLongOrNull()?.let { userId ->
                deleteUser(userId, deleted)
            }
        }

        jdbcTemplate.update(
            "DELETE FROM k6_test_run_resources WHERE test_run_id = ?",
            testRunId,
        )

        return TestRunCleanupResponse(
            testRunId = testRunId,
            deleted = deleted,
        )
    }

    private fun deleteRoom(
        roomId: Long,
        deleted: MutableMap<String, Int>,
        deleteLinkedCalendar: Boolean = true,
    ) {
        val calendarId = jdbcTemplate.query(
            "SELECT calendar_id FROM scheduling_rooms WHERE id = ?",
            { rs, _ -> rs.getLong("calendar_id").let { if (rs.wasNull()) null else it } },
            roomId,
        ).firstOrNull()

        val memberIds = queryIds(
            "SELECT id FROM room_members WHERE room_id = ?",
            roomId,
        )

        deleteIn("room_messages", "member_id", memberIds, deleted)
        deleteIn("room_shared_events", "member_id", memberIds, deleted)

        deleteById("room_invitations", "room_id", roomId, deleted)
        deleteById("room_invite_links", "room_id", roomId, deleted)
        deleteById("room_members", "room_id", roomId, deleted)

        addDeleted(
            deleted,
            "scheduling_rooms",
            jdbcTemplate.update(
                "DELETE FROM scheduling_rooms WHERE id = ?",
                roomId,
            ),
        )

        if (deleteLinkedCalendar) {
            calendarId?.let { deleteCalendar(it, deleted) }
        }
    }

    private fun deleteEvent(eventId: Long, deleted: MutableMap<String, Int>) {
        deleteById("room_shared_events", "event_id", eventId, deleted)
        deleteById("event_options", "event_id", eventId, deleted)
        deleteById("event_exceptions", "event_id", eventId, deleted)

        deleteHistories(
            "SELECT id FROM event_histories WHERE event_id = ?",
            eventId,
            deleted,
        )

        addDeleted(
            deleted,
            "events",
            jdbcTemplate.update(
                "DELETE FROM events WHERE id = ?",
                eventId,
            ),
        )
    }

    private fun deleteCalendar(calendarId: Long, deleted: MutableMap<String, Int>) {
        val roomIds = queryIds(
            "SELECT id FROM scheduling_rooms WHERE calendar_id = ?",
            calendarId,
        )

        roomIds.forEach {
            deleteRoom(it, deleted, false)
        }

        val eventIds = queryIds(
            "SELECT id FROM events WHERE calendar_id = ?",
            calendarId,
        )

        eventIds.forEach {
            deleteEvent(it, deleted)
        }

        deleteHistories(
            "SELECT id FROM event_histories WHERE calendar_id = ?",
            calendarId,
            deleted,
        )

        val categoryIds = queryIds(
            "SELECT id FROM event_categories WHERE calendar_id = ?",
            calendarId,
        )

        deleteIn("category_options", "category_id", categoryIds, deleted)

        deleteById("category_options", "calendar_id", calendarId, deleted)
        deleteById("event_options", "calendar_id", calendarId, deleted)
        deleteById("share_calendar_connection", "calendar_id", calendarId, deleted)
        deleteById("calendar_invitations", "calendar_id", calendarId, deleted)
        deleteById("calendar_member_invitations", "calendar_id", calendarId, deleted)
        deleteById("notifications", "calendar_id", calendarId, deleted)

        addDeleted(
            deleted,
            "event_categories",
            jdbcTemplate.update(
                "DELETE FROM event_categories WHERE calendar_id = ?",
                calendarId,
            ),
        )

        addDeleted(
            deleted,
            "subscribes",
            jdbcTemplate.update(
                "DELETE FROM subscribes WHERE calendar_id = ?",
                calendarId,
            ),
        )

        addDeleted(
            deleted,
            "calendars",
            jdbcTemplate.update(
                "DELETE FROM calendars WHERE id = ?",
                calendarId,
            ),
        )
    }

    private fun deleteUser(userId: Long, deleted: MutableMap<String, Int>) {
        val roomIds = queryIds(
            "SELECT id FROM scheduling_rooms WHERE owner_id = ?",
            userId,
        )

        roomIds.forEach {
            deleteRoom(it, deleted)
        }

        val calendarIds = queryIds(
            """
            SELECT calendar_id
            FROM subscribes
            WHERE user_id = ? AND role = 'OWNER'
            """.trimIndent(),
            userId,
        )

        calendarIds.forEach {
            deleteCalendar(it, deleted)
        }

        val memberIds = queryIds(
            "SELECT id FROM room_members WHERE user_id = ?",
            userId,
        )

        deleteIn("room_messages", "member_id", memberIds, deleted)
        deleteIn("room_shared_events", "member_id", memberIds, deleted)
        deleteIn("room_members", "id", memberIds, deleted)

        val subscribeIds = queryIds(
            "SELECT id FROM subscribes WHERE user_id = ?",
            userId,
        )

        deleteIn("event_options", "subscribe_id", subscribeIds, deleted)
        deleteIn("category_options", "subscribe_id", subscribeIds, deleted)

        deleteById("subscribes", "user_id", userId, deleted)

        deleteById("room_invitations", "inviter_id", userId, deleted)
        deleteById("room_invitations", "invitee_id", userId, deleted)
        deleteById("room_invite_links", "user_id", userId, deleted)

        deleteById("calendar_invitations", "user_id", userId, deleted)
        deleteById("calendar_member_invitations", "inviter_id", userId, deleted)
        deleteById("calendar_member_invitations", "invitee_id", userId, deleted)

        deleteById("notifications", "user_id", userId, deleted)
        deleteById("refresh_tokens", "user_id", userId, deleted)
        deleteById("idempotency_keys", "user_id", userId, deleted)

        val eventIds = queryIds(
            "SELECT id FROM events WHERE user_id = ?",
            userId,
        )

        eventIds.forEach {
            deleteEvent(it, deleted)
        }

        deleteHistories(
            "SELECT id FROM event_histories WHERE actor_id = ?",
            userId,
            deleted,
        )

        val shareIds = queryIds(
            "SELECT id FROM share_info WHERE user_id = ?",
            userId,
        )

        deleteIn("share_tag_connection", "share_id", shareIds, deleted)
        deleteIn("share_calendar_connection", "share_id", shareIds, deleted)
        deleteIn("share_info", "id", shareIds, deleted)

        deleteById("calendar_groups", "user_id", userId, deleted)

        addDeleted(
            deleted,
            "users",
            jdbcTemplate.update(
                "DELETE FROM users WHERE id = ?",
                userId,
            ),
        )
    }

    private fun deleteHistories(
        sql: String,
        id: Long,
        deleted: MutableMap<String, Int>,
    ) {
        val historyIds = queryIds(sql, id)

        deleteIn("notifications", "event_history_id", historyIds, deleted)
        deleteIn("notification_outbox", "history_id", historyIds, deleted)
        deleteIn("event_histories", "id", historyIds, deleted)
    }

    private fun queryIds(sql: String, vararg args: Any): List<Long> =
        jdbcTemplate.query(sql, { rs, _ -> rs.getLong(1) }, *args)

    private fun deleteById(
        table: String,
        column: String,
        id: Long,
        deleted: MutableMap<String, Int>,
    ) {
        addDeleted(
            deleted,
            table,
            jdbcTemplate.update(
                "DELETE FROM $table WHERE $column = ?",
                id,
            ),
        )
    }

    private fun deleteIn(
        table: String,
        column: String,
        ids: List<Long>,
        deleted: MutableMap<String, Int>,
    ) {
        if (ids.isEmpty()) return

        val placeholders = ids.joinToString(",") { "?" }

        addDeleted(
            deleted,
            table,
            jdbcTemplate.update(
                "DELETE FROM $table WHERE $column IN ($placeholders)",
                *ids.toTypedArray(),
            ),
        )
    }

    private fun addDeleted(
        deleted: MutableMap<String, Int>,
        table: String,
        count: Int,
    ) {
        if (count > 0) {
            deleted[table] = (deleted[table] ?: 0) + count
        }
    }

    private data class Resource(
        val type: TestResourceType,
        val id: String,
    )
}
