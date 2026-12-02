package com.team4.live_calendar.domain.event.service

import com.team4.live_calendar.domain.calendar.entity.Calendar
import com.team4.live_calendar.domain.calendar.entity.CalendarRole
import com.team4.live_calendar.domain.calendar.entity.Subscribe
import com.team4.live_calendar.domain.calendar.repository.CalendarRepository
import com.team4.live_calendar.domain.calendar.repository.SubscribeRepository
import com.team4.live_calendar.domain.category.entity.EventCategory
import com.team4.live_calendar.domain.category.repository.CategoryOptionRepository
import com.team4.live_calendar.domain.category.repository.EventCategoryRepository
import com.team4.live_calendar.domain.event.EventTimeBounds
import com.team4.live_calendar.domain.event.dto.EventCreateRequest
import com.team4.live_calendar.domain.event.dto.EventResponse
import com.team4.live_calendar.domain.event.dto.EventUpdateRequest
import com.team4.live_calendar.domain.event.dto.RecurrenceScope
import com.team4.live_calendar.domain.event.dto.TrashedEventResponse
import com.team4.live_calendar.domain.event.entity.Event
import com.team4.live_calendar.domain.event.entity.EventException
import com.team4.live_calendar.domain.event.entity.EventExceptionType
import com.team4.live_calendar.domain.event.entity.EventOption
import com.team4.live_calendar.domain.event.recurrence.RecurrenceExpander
import com.team4.live_calendar.domain.event.recurrence.RecurrenceRule
import com.team4.live_calendar.domain.event.recurrence.ViewRange
import com.team4.live_calendar.domain.event.repository.EventExceptionRepository
import com.team4.live_calendar.domain.event.repository.EventOptionRepository
import com.team4.live_calendar.domain.event.repository.EventRepository
import com.team4.live_calendar.domain.event.repository.ExpiredOccurrence
import com.team4.live_calendar.domain.notification.entity.EventHistoryActionType
import com.team4.live_calendar.domain.notification.service.EventHistoryService
import com.team4.live_calendar.domain.room.entity.RoomSharedEvent
import com.team4.live_calendar.domain.room.realtime.SharedEventRoomSignals
import com.team4.live_calendar.domain.room.repository.RoomSharedEventRepository
import com.team4.live_calendar.domain.user.repository.UserRepository
import com.team4.live_calendar.global.exception.BusinessException
import com.team4.live_calendar.global.exception.ErrorCode
import com.team4.live_calendar.global.websocket.CalendarChangedEvent
import com.team4.live_calendar.global.websocket.DisplayChangedEvent
import com.team4.live_calendar.global.websocket.SyncType
import org.springframework.context.ApplicationEventPublisher
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.*

@Service
@Transactional(readOnly = true)
class EventService(
    private val eventRepository: EventRepository,
    private val calendarRepository: CalendarRepository,
    private val eventCategoryRepository: EventCategoryRepository,
    private val subscribeRepository: SubscribeRepository,
    private val userRepository: UserRepository,
    private val eventOptionRepository: EventOptionRepository,
    private val categoryOptionRepository: CategoryOptionRepository,
    private val eventExceptionRepository: EventExceptionRepository,
    private val roomSharedEventRepository: RoomSharedEventRepository,
    private val sharedEventRoomSignals: SharedEventRoomSignals,
    private val eventHistoryService: EventHistoryService,
    // 바뀐 사실만 이벤트로 알리고, 커밋 뒤 SyncSignalListener가 STOMP 신호로 보낸다
    private val eventPublisher: ApplicationEventPublisher,
) {

    @Transactional
    fun create(userId: Long, request: EventCreateRequest): EventResponse =
        createInternal(userId, request) { checkEditable(userId, it) }

    // 캘린더 역할 대신 다른 권한 규칙을 쓰는 곳이 부른다 (조율방: 참여자가 공통 캘린더의 VIEWER)
    // authorize는 검사만 하고, 통과하지 못하면 예외를 던져야 한다
    @Transactional
    fun createWithAuthorization(
        userId: Long,
        request: EventCreateRequest,
        authorize: (Calendar) -> Unit,
    ): EventResponse = createInternal(userId, request, authorize)

    private fun createInternal(userId: Long, request: EventCreateRequest, authorize: (Calendar) -> Unit): EventResponse {
        val calendar = calendarRepository.findByIdOrNull(request.calendarId)
            ?: throw BusinessException(ErrorCode.CALENDAR_NOT_FOUND)
        authorize(calendar)

        val event = buildEvent(
            calendar, userId, request.categoryId, request.title, request.description, request.location,
            request.isAllDay, request.startAt, request.endAt, request.startDate, request.endDate,
            givenTimezone(request.timezone), request.rrule,
        )
        val savedEvent = eventRepository.saveAndFlush(event)
        eventHistoryService.recordCreated(savedEvent, userId)
        publishEventsChanged(savedEvent, if (savedEvent.rrule != null) null else changedPeriod(savedEvent.startAt, savedEvent.endAt, savedEvent.isAllDay))
        return EventResponse.from(savedEvent)
    }

    fun get(userId: Long, eventId: Long): EventResponse {
        val event = findEvent(eventId)
        checkReadable(userId, event.calendar)
        return EventResponse.from(event)
    }

    // 내 화면에서만 숨긴다 (원본과 다른 사람 화면은 그대로). 반복 일정은 시리즈 전체. 이미 숨겼으면 그대로
    // 내 이용 관계 줄을 잠가 같은 사람의 동시 요청을 차례로 처리한다
    // READ_COMMITTED: 잠금을 얻은 뒤의 조회가 앞 요청이 방금 저장한 줄을 보도록 (MySQL 기본 REPEATABLE READ면 못 봐서 중복 저장)
    // 다른 트랜잭션 안에서 부르지 않는다 (격리 수준이 무시된다)
    // 캘린더 줄 S → 내 이용 관계 X → 숨김 줄 순서로 잠근다 (캘린더 삭제와 같은 순서, lockCalendarOf)
    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun hide(userId: Long, eventId: Long) {
        lockCalendarOf(eventId)
        val event = findEvent(eventId)
        val subscribe = subscribeRepository.findForUpdate(userId, event.calendar.idOrThrow())
            ?: throw BusinessException(ErrorCode.FORBIDDEN)
        // 내 화면만 바뀌므로 캘린더 신호가 아니라 내 다른 기기에만 알린다 (이미 숨겼어도 한 번)
        eventPublisher.publishEvent(DisplayChangedEvent(userId))
        val option = eventOptionRepository.findBySubscribeIdAndEventId(subscribe.idOrThrow(), requireNotNull(event.id))
        if (option != null) {
            option.hide()
        } else {
            eventOptionRepository.save(EventOption.create(subscribe, event, event.calendar, isVisible = false))
        }
    }

    // 숨긴 일정을 다시 보이게 한다: 내 줄만 지운다 (다른 사람의 숨김은 그대로). 숨긴 적 없어도 그대로
    // 벌크 delete라 잠금이 없어도 결과는 맞지만, 숨김과 같은 차례로 처리되도록 같은 모양으로 둔다
    // 다른 트랜잭션 안에서 부르지 않는다 (격리 수준이 무시된다)
    // 잠금 순서는 숨기기와 같다 (숨김 줄 DELETE가 캘린더 삭제의 숨김 줄 삭제와 엇갈리지 않게)
    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun show(userId: Long, eventId: Long) {
        lockCalendarOf(eventId)
        val event = findEvent(eventId)
        val subscribe = subscribeRepository.findForUpdate(userId, event.calendar.idOrThrow())
            ?: throw BusinessException(ErrorCode.FORBIDDEN)
        eventPublisher.publishEvent(DisplayChangedEvent(userId))
        eventOptionRepository.deleteOfSubscribe(subscribe.idOrThrow(), requireNotNull(event.id))
    }

    // 내가 숨긴 일정 목록 (숨긴 캘린더의 일정 포함). 반복 일정은 회차로 펼치지 않고 시리즈 값 그대로
    fun findHidden(userId: Long): List<EventResponse> =
        eventOptionRepository.findHiddenEventsOfUser(userId).map(EventResponse::from)

    // [from, to) 기간과 겹치는 일정. 내가 이용하는 캘린더만, 내가 숨긴 캘린더·일정·카테고리는 제외
    // 종일 일정은 보는 사람 시간대(viewTimezone, 없으면 UTC)의 날짜로 비교한다
    // 반복 일정은 기간 안의 회차마다 하나씩 (같은 id, 회차의 시간). 지운 회차는 빼고, 바뀐 회차는 바뀐 내용으로
    fun findInRange(
        userId: Long,
        from: OffsetDateTime,
        to: OffsetDateTime,
        calendarIds: Collection<Long>? = null,
        viewTimezone: String? = null,
    ): List<EventResponse> {
        val range = toViewRange(from, to, viewTimezone)

        val subscribes = subscribeRepository.findAllByUserId(userId)
            .filter { calendarIds == null || it.calendar.id in calendarIds }
            // 숨긴 캘린더는 calendarIds로 직접 골라도 뺀다
            .filter { it.isVisible }
        if (subscribes.isEmpty()) return emptyList()

        val subscribeIds = subscribes.map { it.idOrThrow() }
        val hiddenEventIds = eventOptionRepository.findHiddenEventIds(subscribeIds).toSet()
        val hiddenCategoryIds = categoryOptionRepository.findHiddenCategoryIds(subscribeIds).toSet()
        // 내 화면에 보이는 일정인지: 숨긴 일정도, 숨긴 카테고리의 일정도 아니어야 한다
        // 바뀐 회차도 시리즈(it.event)로 판단한다 (예외에는 카테고리 칸이 없다). category.id는 프록시 id라 쿼리를 더 만들지 않는다
        val visible = { event: Event -> event.id !in hiddenEventIds && event.category?.id !in hiddenCategoryIds }
        val subscribedCalendarIds = subscribes.map { it.calendar.idOrThrow() }
        return findCalendarEventsInRange(subscribedCalendarIds, range, visible)
    }

    // 공유 서비스에서 공개 페이지와의 연결을 확인한 캘린더 하나를 조회한다.
    // 미리보기에는 조회자 개인의 숨김 설정 대신 공유된 캘린더의 원본 일정을 사용한다.
    internal fun findForSharePreview(
        calendarId: Long,
        from: OffsetDateTime,
        to: OffsetDateTime,
        viewTimezone: String?,
    ): List<EventResponse> =
        findCalendarEventsInRange(listOf(calendarId), toViewRange(from, to, viewTimezone)) { true }

    private fun toViewRange(from: OffsetDateTime, to: OffsetDateTime, viewTimezone: String?): ViewRange {
        val fromInstant = from.toInstant()
        val toInstant = to.toInstant()
        if (!fromInstant.isBefore(toInstant) || Duration.between(fromInstant, toInstant) > MAX_RANGE) {
            throw BusinessException(ErrorCode.INVALID_DATE_RANGE)
        }
        if (!EventTimeBounds.containsView(fromInstant) || !EventTimeBounds.containsView(toInstant)) {
            throw BusinessException(ErrorCode.INVALID_DATE_RANGE, EventTimeBounds.VIEW_MESSAGE)
        }
        return ViewRange(fromInstant, toInstant, ZoneId.of(validTimezone(viewTimezone)))
    }

    // 호출부에서 조회 권한이 있는 캘린더와 적용할 표시 조건을 정한다.
    // 여기서는 그 범위 안에서 단건 일정과 반복 회차를 같은 조회 기간으로 계산한다.
    private fun findCalendarEventsInRange(
        calendarIds: Collection<Long>,
        range: ViewRange,
        visible: (Event) -> Boolean,
    ): List<EventResponse> {
        // 종일 일정은 보는 사람 시간대에 따라 하루까지 차이 나므로 DB에서는 앞뒤 하루씩 넉넉하게 가져와 거른다
        val dbFrom = range.from.minus(DB_MARGIN)
        val dbTo = range.to.plus(DB_MARGIN)

        // 단건 일정은 실제 조회 기간과 겹치는지만 확인하고, 반복 일정은 기간 안의 회차로 펼친다.
        val singles = eventRepository.findSingleOverlapping(calendarIds, dbFrom, dbTo)
            .filter(visible)
            .filter { range.overlaps(it.startAt, it.endAt, it.isAllDay) }
            .map(EventResponse::from)
        val expanded = eventRepository.findRecurringCandidates(calendarIds, dbFrom, dbTo)
            .filter(visible)
            .map { it to RecurrenceExpander.expand(it, range) }
        // 예외(지움·바뀜)가 있는 회차는 펼친 결과에서 뺀다. 바뀐 회차는 아래에서 바뀐 시간으로 다시 넣는다
        // 예외는 펼친 회차 시작 범위 안의 것만 가져온다 (오래된 반복 일정의 지난 예외까지 읽지 않도록)
        val starts = expanded.flatMap { (_, occurrences) -> occurrences.map { it.startAt } }
        val exceptionKeys = if (starts.isEmpty()) {
            emptySet()
        } else {
            eventExceptionRepository.findAllInRecurrenceRange(expanded.map { requireNotNull(it.first.id) }, starts.min(), starts.max())
                .map { it.event.id to it.recurrenceId }
                .toSet()
        }
        val occurrences = expanded.flatMap { (event, occurrences) ->
            occurrences
                .filter { (event.id to it.startAt) !in exceptionKeys }
                .map { EventResponse.from(event, it.startAt, it.endAt) }
        }
        // 다른 날로 옮긴 회차, 반복이 끝난 뒤로 옮긴 회차도 나오도록 바뀐 시간으로 따로 찾는다
        val modified = eventExceptionRepository.findModifiedOverlapping(calendarIds, dbFrom, dbTo)
            .filter { visible(it.event) }
            .filter { range.overlaps(requireNotNull(it.startAt), requireNotNull(it.endAt), it.event.isAllDay) }
            .map { EventResponse.from(it.event, it) }
        return (singles + occurrences + modified).sortedWith(compareBy({ it.startAt }, { it.id }))
    }

    // 반복 일정은 scope가 필요하다. THIS면 그 회차만, THIS_AND_FOLLOWING이면 그 회차부터, ALL이면 반복 전체를 수정한다
    @Transactional
    fun update(
        userId: Long,
        eventId: Long,
        request: EventUpdateRequest,
        scope: RecurrenceScope? = null,
        occurrenceStart: OffsetDateTime? = null,
    ): EventResponse = updateInternal(userId, eventId, request, scope, occurrenceStart) { checkEditable(userId, it.calendar) }

    // 캘린더 역할 대신 다른 권한 규칙을 쓰는 곳이 부른다 (createWithAuthorization과 같음). 반복 없는 일정만
    @Transactional
    fun updateWithAuthorization(
        userId: Long,
        eventId: Long,
        request: EventUpdateRequest,
        authorize: (Event) -> Unit,
    ): EventResponse = updateInternal(userId, eventId, request, scope = null, occurrenceStart = null, authorize)

    // authorize는 잠금 조회 다음에 실행된다
    // 캘린더 줄 S → 일정 줄 X 순서로 잠근다 ("이후" 수정의 새 일정·숨김 줄 INSERT가 캘린더 줄 S를 걸어서, 캘린더 삭제와 순서를 맞춘다)
    private fun updateInternal(
        userId: Long,
        eventId: Long,
        request: EventUpdateRequest,
        scope: RecurrenceScope?,
        occurrenceStart: OffsetDateTime?,
        authorize: (Event) -> Unit,
    ): EventResponse {
        lockCalendarOf(eventId)
        val event = findEventForUpdate(eventId)
        authorize(event)
        checkVersion(event, requireNotNull(request.version))
        val wasRecurring = event.rrule != null
        // 반복 없는 일정은 scope 없이 아래 기존 흐름. 반복 일정은 범위를 빠짐없이 나눈다 (값이 늘면 컴파일러가 알려준다)
        if (wasRecurring) {
            // 반복 일정은 범위와 상관없이 여기서 한 번만 알린다 (ALL과 첫 회차 "이 일정과 이후"는 아래로 이어진다)
            publishEventsChanged(event, period = null)
            when (requireScope(scope)) {
                RecurrenceScope.THIS -> return updateOccurrence(userId, event, request, occurrenceStart)
                RecurrenceScope.THIS_AND_FOLLOWING -> {
                    val (recurrenceId, _) = findOccurrence(event, occurrenceStart)
                    // 첫 회차에서 고르면 나눌 앞부분이 없어 전체 수정과 같다
                    if (recurrenceId != event.startAt) return updateFollowing(userId, event, request, recurrenceId)
                }
                RecurrenceScope.ALL -> Unit
            }
        }

        val beforeData = eventHistoryService.captureSnapshot(event)

        // 전체 수정에서 회차 일정(시간·규칙·종일·시간대)이 바뀌면 기존 예외는 원래 회차와 맞지 않아 지운다 (종일 일정은 시간대를 보지 않는다)
        val scheduleBefore = event.schedule()
        // 일정 칸이 그대로라 예외를 남길 때, 시리즈 글자를 따라가던 예외도 새 글자로 바꾸기 위해 옛 값을 잡아 둔다
        val textBefore = Triple(event.title, event.description, event.location)
        val (startAt, endAt) = toPeriod(request.isAllDay, request.startAt, request.endAt, request.startDate, request.endDate)
        // 시간대를 보내지 않으면 기존 값 유지. 단, 반복 시간 일정이 아니었다면 기존 값이 기본값(UTC)일 수 있어
        // 반복 계산에는 쓰지 않는다 (시간 일정을 처음 반복으로 바꿀 때는 timezone 필요)
        val timezone = givenTimezone(request.timezone)
            ?: event.timezone.takeIf { event.rrule != null && !event.isAllDay }
        // 저장된 규칙을 그대로 보내면 UNTIL 연도 범위는 보지 않는다 (범위가 생기기 전 규칙도 다른 칸을 고칠 수 있게)
        val recurrence = resolveRecurrence(
            request.rrule, request.isAllDay, startAt, endAt, timezone,
            skipUntilBounds = request.rrule != null && request.rrule == event.rrule,
        )
        // 반복 없던 일정: 바꾸기 전과 후를 합친 기간을 알린다 (반복으로 바뀌면 전체)
        if (!wasRecurring) {
            val period = if (recurrence != null) {
                null
            } else {
                union(changedPeriod(event.startAt, event.endAt, event.isAllDay), changedPeriod(startAt, endAt, request.isAllDay))
            }
            publishEventsChanged(event, period)
        }
        event.update(
            title = request.title,
            description = request.description,
            location = request.location,
            startAt = startAt,
            endAt = endAt,
            isAllDay = request.isAllDay,
            category = findCategoryIn(event.calendar, request.categoryId),
        )
        // 반복 규칙을 보내지 않으면 반복 해제
        event.changeRecurrence(timezone ?: event.timezone, recurrence?.rrule, recurrence?.recurUntil)
        if (wasRecurring && event.schedule() != scheduleBefore) {
            eventExceptionRepository.deleteAllByEventId(eventId)
        } else if (wasRecurring) {
            followSeriesText(eventId, textBefore, event)
        }
        event.markChanged()
        val savedEvent = eventRepository.saveAndFlush(event)
        eventHistoryService.recordUpdated(savedEvent, userId, beforeData)
        return EventResponse.from(savedEvent)
    }

    // "모든 일정"에서 글자(제목·설명·장소)만 바꿀 때: 바뀐 칸마다 그 칸이 시리즈의 옛 값과 같은 예외만 새 값으로 바꾼다
    // ("이 일정만"은 바꾸지 않은 칸도 복사해 두므로, 시간만 옮긴 회차가 옛 글자에 묶이지 않게)
    private fun followSeriesText(eventId: Long, before: Triple<String, String?, String?>, event: Event) {
        val (title, description, location) = before
        val now = Instant.now()
        // 요청 값이 아니라 저장된 값끼리 비교한다 (제목만 trim해서 저장)
        if (event.title != title) eventExceptionRepository.updateTitleOfUnchanged(eventId, title, event.title, now)
        if (event.description != description) eventExceptionRepository.updateDescriptionOfUnchanged(eventId, description, event.description, now)
        if (event.location != location) eventExceptionRepository.updateLocationOfUnchanged(eventId, location, event.location, now)
    }

    // 반복 일정은 scope가 필요하다. THIS면 그 회차만 휴지통으로, THIS_AND_FOLLOWING이면 그 회차부터 바로 지운다
    // ALL(첫 회차 THIS_AND_FOLLOWING 포함)과 반복 없는 일정은 일정 전체를 휴지통으로 옮긴다 (30일 안에 복원 가능)
    // version이 지금 일정과 다르면 409 (수정과 같은 규칙, 반복 일정은 범위와 상관없이 시리즈의 version)
    @Transactional
    fun delete(userId: Long, eventId: Long, version: Long, scope: RecurrenceScope? = null, occurrenceStart: OffsetDateTime? = null) =
        deleteInternal(userId, eventId, version, scope, occurrenceStart) { checkEditable(userId, it.calendar) }

    // 캘린더 역할 대신 다른 권한 규칙을 쓰는 곳이 부른다 (createWithAuthorization과 같음). 반복 없는 일정만
    // 권한 검사를 지정하는 서버 내부 경로는 version을 받지 않는다
    @Transactional
    fun deleteWithAuthorization(userId: Long, eventId: Long, authorize: (Event) -> Unit) =
        deleteInternal(userId, eventId, version = null, scope = null, occurrenceStart = null, authorize)

    // 조율방의 복원 없는 취소. 일반 일정의 휴지통 삭제와 별도 진입점으로 둔다.
    @Transactional
    fun deletePermanentlyWithAuthorization(userId: Long, eventId: Long, authorize: (Event) -> Unit) {
        // 즉시 삭제는 숨김·공유 FK INSERT와도 겹친다. 캘린더 X → 일정 X 순서로 정리한다.
        val calendarId = eventRepository.findCalendarIdById(eventId) ?: throw BusinessException(ErrorCode.EVENT_NOT_FOUND)
        calendarRepository.findForUpdate(calendarId) ?: throw BusinessException(ErrorCode.EVENT_NOT_FOUND)
        val event = findEventForUpdate(eventId)
        authorize(event)
        val beforeData = eventHistoryService.captureSnapshot(event)
        eventHistoryService.recordDeleted(event, userId, beforeData)
        publishEventsChanged(event, changedPeriod(event.startAt, event.endAt, event.isAllDay))
        deleteWithChildren(event)
        eventRepository.flush()
    }

    // authorize는 잠금 조회 다음에 실행된다 (잠금이 트랜잭션의 첫 조회여야 한다)
    // version이 null이면 검사하지 않는다 (deleteWithAuthorization)
    // 휴지통 이동·회차 삭제는 UPDATE·INSERT(event_exceptions → events FK)만 해서 캘린더 줄 S 잠금이 없다
    // 캘린더 삭제와 순환이 없으므로 캘린더 잠금을 넣지 않는다 (복원·영구 삭제·자동 정리도 같다)
    private fun deleteInternal(
        userId: Long,
        eventId: Long,
        version: Long?,
        scope: RecurrenceScope?,
        occurrenceStart: OffsetDateTime?,
        authorize: (Event) -> Unit,
    ) {
        val event = findEventForUpdate(eventId)
        authorize(event)
        // 알림·방 신호보다 먼저 검사한다 (409면 아무것도 남기지 않는다)
        if (version != null) checkVersion(event, version)
        // 범위와 상관없이 여기서 한 번만 알린다 (반복 일정은 전체)
        publishEventsChanged(event, if (event.rrule != null) null else changedPeriod(event.startAt, event.endAt, event.isAllDay))
        // 반복 없는 일정은 scope 없이 아래 기존 흐름. 반복 일정은 범위를 빠짐없이 나눈다
        if (event.rrule != null) {
            when (requireScope(scope)) {
                RecurrenceScope.THIS -> {
                    deleteOccurrence(userId, event, occurrenceStart)
                    return
                }
                RecurrenceScope.THIS_AND_FOLLOWING -> {
                    val (recurrenceId, _) = findOccurrence(event, occurrenceStart)
                    // 첫 회차에서 고르면 나눌 앞부분이 없어 전체 삭제와 같다. 아니면 그 회차 전에 반복을 끝낸다
                    if (recurrenceId != event.startAt) {
                        val beforeData = eventHistoryService.captureSnapshot(event)
                        val truncated = truncatedRecurrence(event, recurrenceId)
                        event.markChanged()
                        endRecurrenceBefore(event, recurrenceId, truncated)
                        val savedEvent = eventRepository.saveAndFlush(event)
                        // 사용자에게는 그 회차부터 지운 것이라 삭제 이력(일정 삭제 알림)으로 남긴다
                        eventHistoryService.save(
                            savedEvent, userId, EventHistoryActionType.DELETE,
                            recurrenceId = recurrenceId,
                            beforeData = beforeData,
                            afterData = eventHistoryService.captureSnapshot(savedEvent),
                        )
                        return
                    }
                }
                RecurrenceScope.ALL -> Unit
            }
        }

        val beforeData = eventHistoryService.captureSnapshot(event)
        eventHistoryService.recordDeleted(event, userId, beforeData)

        // 휴지통으로 옮긴다. 숨김·예외·조율방 공유는 복원 때 그대로 돌아오도록 남기고, 영구 삭제·자동 삭제 때 지운다
        event.moveToTrash(userId, Instant.now())
        event.markChanged()
        eventRepository.saveAndFlush(event)
    }

    // 캘린더 휴지통 목록 (일정 + 회차, 만료 전, 최근 삭제순. 같은 시각이면 일정 먼저, 그다음 id 내림차순)
    // 캘린더가 없거나 이용 관계·편집 권한이 없으면 404
    fun findTrash(userId: Long, calendarId: Long): List<TrashedEventResponse> {
        val calendar = calendarRepository.findByIdOrNull(calendarId)
            ?: throw BusinessException(ErrorCode.CALENDAR_NOT_FOUND)
        checkEditableOrNotFound(userId, calendar, ErrorCode.CALENDAR_NOT_FOUND)
        val cutoff = trashCutoff()
        val events = eventRepository.findTrashInCalendar(calendarId, cutoff)
        val occurrences = eventExceptionRepository.findTrashedOccurrencesInCalendar(calendarId, cutoff)
        val deleterIds = (events.mapNotNull { it.deletedBy } + occurrences.mapNotNull { it.deletedBy }).distinct()
        val nicknames = userRepository.findAllById(deleterIds).associate { requireNotNull(it.id) to it.nickname }
        fun deletedBy(id: Long?) = id?.let { nicknames[it]?.let { nickname -> TrashedEventResponse.DeletedBy(id, nickname) } }
        // 두 목록 모두 deletedAt 내림차순·id 내림차순이고 sortedByDescending은 순서를 지키므로, 같은 시각이면 일정이 먼저다
        return (
            events.map { TrashedEventResponse.from(it, TRASH_RETENTION, deletedBy(it.deletedBy)) } +
                occurrences.map { TrashedEventResponse.from(it, TRASH_RETENTION, deletedBy(it.deletedBy)) }
            ).sortedByDescending { it.deletedAt }
    }

    // 휴지통에서 되돌린다. 이력·알림은 남기지 않는다. 휴지통에 없거나 만료됐거나 편집 권한이 없으면 404
    // occurrenceStart가 없으면 일정 전체: 숨김·예외·조율방 공유는 지우지 않았으므로 그대로 돌아온다
    // 있으면 그 회차: 시리즈 줄을 잠근 뒤 휴지통 회차인지 확인한다 (시리즈가 휴지통에 있으면 404, 시리즈를 먼저 복원)
    // 클래스가 읽기 전용이라 메서드 @Transactional이 없으면 잠금 조회가 MySQL 1792 오류다
    @Transactional
    fun restore(userId: Long, eventId: Long, occurrenceStart: OffsetDateTime? = null): EventResponse {
        if (occurrenceStart != null) return restoreOccurrence(userId, eventId, occurrenceStart)
        val event = findTrashedForUpdate(eventId)
        checkEditableOrNotFound(userId, event.calendar, ErrorCode.EVENT_NOT_FOUND)
        publishEventsChanged(event, if (event.rrule != null) null else changedPeriod(event.startAt, event.endAt, event.isAllDay))
        event.restoreFromTrash()
        event.markChanged()
        return EventResponse.from(eventRepository.saveAndFlush(event))
    }

    // 회차 복원: 바꿔 둔 내용이 있으면 MODIFIED로, 없으면 예외 줄을 지워 원래 회차로 돌린다. 시리즈 version +1
    private fun restoreOccurrence(userId: Long, eventId: Long, occurrenceStart: OffsetDateTime): EventResponse {
        checkOccurrenceInBounds(occurrenceStart)
        val event = findEventForUpdate(eventId)
        checkEditableOrNotFound(userId, event.calendar, ErrorCode.EVENT_NOT_FOUND)
        val exception = findTrashedOccurrence(event, occurrenceStart)
        publishEventsChanged(event, period = null)
        val modified = exception.restoreFromTrash()
        if (!modified) eventExceptionRepository.delete(exception)
        event.markChanged()
        val savedEvent = eventRepository.saveAndFlush(event)
        if (modified) return EventResponse.from(savedEvent, exception)
        val recurrenceId = exception.recurrenceId
        return EventResponse.from(savedEvent, recurrenceId, recurrenceId.plus(Duration.between(savedEvent.startAt, savedEvent.endAt)))
    }

    // 휴지통 항목을 영구 삭제한다. 휴지통을 거치지 않은 항목은 404. 이력·알림은 남기지 않는다 (이동 때 남겼다)
    // 일정 전체: 딸린 줄까지 지운다
    // 회차: 예외 줄은 DELETED로 남기고(지우면 회차가 되살아난다) 휴지통 칸과 남겨 둔 내용만 비운다. version은 그대로
    @Transactional
    fun deletePermanently(userId: Long, eventId: Long, occurrenceStart: OffsetDateTime? = null) {
        if (occurrenceStart != null) {
            checkOccurrenceInBounds(occurrenceStart)
            val event = findEventForUpdate(eventId)
            checkEditableOrNotFound(userId, event.calendar, ErrorCode.EVENT_NOT_FOUND)
            val exception = findTrashedOccurrence(event, occurrenceStart)
            exception.clearTrash()
            eventExceptionRepository.saveAndFlush(exception)
            // 화면 일정은 그대로지만 다른 편집자의 휴지통 목록을 갱신한다
            val recurrenceId = exception.recurrenceId
            val end = recurrenceId.plus(Duration.between(event.startAt, event.endAt))
            publishEventsChanged(event, changedPeriod(recurrenceId, end, event.isAllDay))
            return
        }
        val event = findTrashedForUpdate(eventId)
        checkEditableOrNotFound(userId, event.calendar, ErrorCode.EVENT_NOT_FOUND)
        publishEventsChanged(event, if (event.rrule != null) null else changedPeriod(event.startAt, event.endAt, event.isAllDay))
        deleteWithChildren(event)
    }

    // 범위(1900~2200년) 밖 회차는 있을 수 없어 DB를 읽기 전에 없는 회차와 같은 404로 답한다 (먼 연도 값이 쿼리에서 500이 되지 않게)
    // 종일 회차는 날짜로 본다 (UTC 범위는 하루 여유가 있어 2201-01-01 종일 회차도 통과한다). 휴지통은 일정을 읽기 전이라 UTC 범위만 본다
    private fun checkOccurrenceInBounds(occurrenceStart: OffsetDateTime, isAllDay: Boolean = false) {
        val instant = occurrenceStart.toInstant()
        val inBounds = if (isAllDay) {
            EventTimeBounds.contains(instant.atOffset(ZoneOffset.UTC).toLocalDate())
        } else {
            EventTimeBounds.contains(instant)
        }
        if (!inBounds) throw BusinessException(ErrorCode.OCCURRENCE_NOT_FOUND)
    }

    // 만료 전 휴지통 회차 (시리즈 줄을 잠근 뒤 부른다). 아니면 404
    private fun findTrashedOccurrence(event: Event, occurrenceStart: OffsetDateTime): EventException {
        val exception = eventExceptionRepository.findByEventIdAndRecurrenceId(requireNotNull(event.id), occurrenceStart.toInstant())
        val deletedAt = exception?.deletedAt
        if (exception?.type != EventExceptionType.DELETED || deletedAt == null || deletedAt < trashCutoff()) {
            throw BusinessException(ErrorCode.OCCURRENCE_NOT_FOUND)
        }
        return exception
    }

    // 자동 삭제 대상 일정 id (잠그지 않는다)
    fun findExpiredTrashIds(cutoff: Instant): List<Long> = eventRepository.findExpiredTrashIds(cutoff)

    // 만료된 휴지통 일정 하나를 딸린 줄까지 지운다. 스케줄러 빈에서 id마다 불러 호출마다 새 트랜잭션이 된다 (같은 빈 안에서 부르지 않는다)
    // 잠근 뒤 만료 조건으로 다시 확인한다. 그사이 복원·영구 삭제·캘린더 삭제됐으면 false. 이력·신호는 없다
    @Transactional
    fun purgeExpired(eventId: Long, cutoff: Instant): Boolean {
        val event = eventRepository.findExpiredForUpdate(eventId, cutoff) ?: return false
        deleteWithChildren(event)
        return true
    }

    // 만료 회차 정리 대상 (잠그지 않는다)
    fun findExpiredTrashedOccurrences(cutoff: Instant): List<ExpiredOccurrence> =
        eventExceptionRepository.findExpiredTrashedOccurrences(cutoff)

    // 만료된 휴지통 회차 하나를 비운다. 줄은 DELETED로 남기고(지우면 회차가 되살아난다) 휴지통 칸과 남겨 둔 내용만 지운다
    // 시리즈 줄을 먼저 잠그고(같은 시리즈의 회차 복원·영구 삭제와 차례), 예외를 다시 읽어 확인한다
    // 그사이 복원·영구 삭제·"모든 일정" 변경으로 사라졌으면 false. 이력·신호는 없다 (화면 일정이 바뀌지 않음)
    @Transactional
    fun purgeExpiredOccurrence(exceptionId: Long, eventId: Long, cutoff: Instant): Boolean {
        eventRepository.lockById(eventId) ?: return false
        val exception = eventExceptionRepository.findByIdOrNull(exceptionId) ?: return false
        val deletedAt = exception.deletedAt
        if (exception.event.id != eventId || exception.type != EventExceptionType.DELETED || deletedAt == null || deletedAt >= cutoff) {
            return false
        }
        exception.clearTrash()
        eventExceptionRepository.saveAndFlush(exception)
        return true
    }

    // 일정과 일정을 참조하는 줄을 지운다 (참조하는 줄 먼저, FK)
    private fun deleteWithChildren(event: Event) {
        val eventId = requireNotNull(event.id)
        eventOptionRepository.deleteAllByEventId(eventId)
        eventExceptionRepository.deleteAllByEventId(eventId)
        roomSharedEventRepository.deleteAllByEventId(eventId)
        eventRepository.delete(event)
    }

    // 이 회차만 수정: 제목·설명·장소·시간만 바꿀 수 있다 (event_exceptions에 종일 여부·카테고리 칸이 없음)
    private fun updateOccurrence(userId: Long, event: Event, request: EventUpdateRequest, occurrenceStart: OffsetDateTime?): EventResponse {
        val (recurrenceId, exception) = findOccurrence(event, occurrenceStart)
        if (request.isAllDay != event.isAllDay) {
            throw BusinessException(ErrorCode.INVALID_INPUT, "이 일정만 수정할 때는 종일 여부를 바꿀 수 없습니다.")
        }
        if (request.categoryId != event.category?.id) {
            throw BusinessException(ErrorCode.INVALID_INPUT, "이 일정만 수정할 때는 카테고리를 바꿀 수 없습니다.")
        }
        val (startAt, endAt) = toPeriod(request.isAllDay, request.startAt, request.endAt, request.startDate, request.endDate)

        val beforeData = eventHistoryService.captureOccurrenceSnapshot(event, recurrenceId, exception)

        // 같은 회차를 다시 고치면 새 줄을 만들지 않고 기존 예외를 고친다
        val modified = exception?.apply { modify(request.title, request.description, request.location, startAt, endAt) }
            ?: eventExceptionRepository.save(
                EventException.create(
                    event = event,
                    recurrenceId = recurrenceId,
                    type = EventExceptionType.MODIFIED,
                    title = request.title,
                    description = request.description,
                    location = request.location,
                    startAt = startAt,
                    endAt = endAt,
                ),
            )
        event.markChanged()
        // 바로 반영해서 응답의 updatedAt이 이번 수정 시각이 되게 한다
        val savedException = eventExceptionRepository.saveAndFlush(modified)

        eventHistoryService.recordOccurrenceUpdated(event, userId, recurrenceId, beforeData, savedException)

        return EventResponse.from(event, savedException)
    }

    // 이 일정과 이후 수정: 원래 반복은 고른 회차 전에 끝내고, 고른 회차부터는 요청 내용으로 새 일정을 만든다
    // 순서: 새 일정 검증 → 자를 규칙 계산 → 새 일정 시작 검사 → 원래 반복 자르기 → 새 일정 저장
    // 검증이나 검사에 걸리면 원래 일정은 바뀌지 않는다
    private fun updateFollowing(userId: Long, event: Event, request: EventUpdateRequest, recurrenceId: Instant): EventResponse {
        val beforeData = eventHistoryService.captureSnapshot(event)

        // 시간대를 보내지 않으면 원래 일정의 시간대 (원래 일정이 반복 시간 일정일 때만, 1차 수정 규칙과 같음)
        val timezone = givenTimezone(request.timezone) ?: event.timezone.takeIf { !event.isAllDay }
        val newEvent = buildEvent(
            event.calendar, userId, request.categoryId, request.title, request.description, request.location,
            request.isAllDay, request.startAt, request.endAt, request.startDate, request.endDate,
            timezone, request.rrule,
            skipUntilBounds = request.rrule != null && request.rrule == event.rrule,
        )
        val truncated = truncatedRecurrence(event, recurrenceId)
        checkStartsAfter(event, truncated, recurrenceId, newEvent, request.startAt, timezone)
        event.markChanged()
        endRecurrenceBefore(event, recurrenceId, truncated)
        val savedOriginal = eventRepository.saveAndFlush(event)
        val savedNewEvent = eventRepository.saveAndFlush(newEvent)
        copyHiddenAndShares(event, savedNewEvent)

        // 사용자에게는 일정 하나를 고친 것이라 원래 일정의 수정 이력 하나만 남긴다 (새 일정의 생성 이력·알림은 없다). 제목은 새 제목
        eventHistoryService.recordUpdated(savedOriginal, userId, beforeData, recurrenceId, eventTitle = savedNewEvent.title)

        return EventResponse.from(savedNewEvent)
    }

    // 이 일정과 이후: 원래 반복을 recurrenceId 회차 바로 전에 끝낸 규칙과 마지막 회차의 끝 (계산만, 원래 일정은 바꾸지 않는다)
    private fun truncatedRecurrence(event: Event, recurrenceId: Instant): RecurrenceRule.Result {
        val truncated = RecurrenceRule.truncate(requireNotNull(event.rrule), event.isAllDay, recurrenceId)
        return RecurrenceRule.resolve(truncated, event.isAllDay, event.startAt, event.endAt, event.timezone)
    }

    // 계산한 규칙으로 원래 반복을 끝내고, 그 회차부터의 예외는 지운다
    private fun endRecurrenceBefore(event: Event, recurrenceId: Instant, truncated: RecurrenceRule.Result) {
        event.changeRecurrence(event.timezone, truncated.rrule, truncated.recurUntil)
        eventExceptionRepository.deleteAllByEventIdAndRecurrenceIdGreaterThanEqual(requireNotNull(event.id), recurrenceId)
    }

    // 새 일정은 잘린 원래 반복의 마지막 회차가 끝난 뒤에 시작해야 한다 (같은 시각은 허용, 고른 회차보다 앞당기는 건 된다)
    // 종일 일정은 날짜를 UTC 자정으로 저장한다. 종일과 시간이 섞이면 종일 쪽 날짜를 시간 쪽 시간대의 자정으로 바꿔 비교한다
    // (그대로 비교하면 매일 종일을 한국 오전 8시 시간 일정으로 바꾸는 요청이 앞 반복과 겹친다고 잘못 막힌다)
    // 종일 → 시간의 시간 쪽 시간대는 요청 timezone, 없으면 요청 startAt의 시차 (startAt은 UTC(Z)로 올 수도 있어 timezone을 먼저 쓴다)
    private fun checkStartsAfter(
        original: Event,
        truncated: RecurrenceRule.Result,
        recurrenceId: Instant,
        newEvent: Event,
        requestStartAt: OffsetDateTime?,
        timezone: String?,
    ) {
        // 기준은 앞 반복의 마지막 회차가 끝나는 시각. 단, 고른 회차의 원래 시작보다 늦지는 않게 한다
        // (일정 길이가 회차 간격보다 긴 반복은 앞 회차가 고른 회차 뒤에 끝난다. 고른 회차 시각부터 시작하면 원래 반복과 같은 모양이라 허용)
        // 자른 규칙은 늘 UNTIL 규칙이라 마지막 회차를 UNTIL에서 거꾸로 찾는다 (못 찾으면 수정 전처럼 검사하지 않는다)
        val originalEnd = truncated.recurUntil?.let { minOf(it, recurrenceId) } ?: return
        val (limit, newStart) = when {
            original.isAllDay && !newEvent.isAllDay -> {
                val zone = timezone?.let { ZoneId.of(it) } ?: requireNotNull(requestStartAt).offset
                originalEnd.atOffset(ZoneOffset.UTC).toLocalDate().atStartOfDay(zone).toInstant() to newEvent.startAt
            }
            !original.isAllDay && newEvent.isAllDay -> {
                val zone = ZoneId.of(original.timezone)
                originalEnd to newEvent.startAt.atOffset(ZoneOffset.UTC).toLocalDate().atStartOfDay(zone).toInstant()
            }
            else -> originalEnd to newEvent.startAt
        }
        if (newStart < limit) {
            throw BusinessException(ErrorCode.INVALID_INPUT, "새 일정은 앞 반복의 마지막 회차가 끝난 뒤에 시작해야 합니다.")
        }
    }

    // 원래 일정을 숨긴 설정과 조율방 공유를 새 일정에도 둔다 (사용자에게는 같은 일정의 시간 변경)
    // 잠금 조회로 읽는다: 수정의 읽기 기준은 잠금을 기다리기 전에 정해져서, 일반 조회면 그사이 커밋된 숨김·공유를 놓치고
    // 구독 취소로 지워진 숨김을 복사하다 FK 오류(500)가 난다. 잠금 조회는 최신 커밋 값을 읽는다
    private fun copyHiddenAndShares(from: Event, to: Event) {
        val fromId = requireNotNull(from.id)
        eventOptionRepository.saveAll(
            eventOptionRepository.findHiddenByEventIdForShare(fromId).map { EventOption.create(it.subscribe, to, it.calendar, isVisible = false) },
        )
        roomSharedEventRepository.saveAll(
            roomSharedEventRepository.findAllByEventIdForShare(fromId).map { RoomSharedEvent.create(it.member, to, it.displayMode) },
        )
    }

    // 이 회차만 삭제: 회차를 휴지통으로 옮긴다 (DELETED). 수정했던 회차면 바꾼 내용은 복원용으로 남긴다
    private fun deleteOccurrence(userId: Long, event: Event, occurrenceStart: OffsetDateTime?) {
        val (recurrenceId, exception) = findOccurrence(event, occurrenceStart)
        val beforeData = eventHistoryService.captureOccurrenceSnapshot(event, recurrenceId, exception)
        // 알림 제목은 지운 회차의 제목 (이 일정만 고친 회차면 고친 제목)
        val title = exception?.title ?: event.title
        event.markChanged()
        val trashed = exception ?: EventException.create(event, recurrenceId, EventExceptionType.DELETED)
        trashed.moveToTrash(userId, Instant.now())
        eventExceptionRepository.saveAndFlush(trashed)

        eventHistoryService.recordOccurrenceDeleted(event, userId, recurrenceId, beforeData, eventTitle = title)
    }

    // 이 일정만(이 일정과 이후도) 수정·삭제할 회차와 그 회차의 예외. 실제 회차가 아니거나 이미 지운 회차면 404
    // 범위(1900~2200년) 밖 회차도 404 (휴지통과 같음). 그런 회차를 휴지통에 넣으면 꺼낼 수 없게 되므로 막는다
    private fun findOccurrence(event: Event, occurrenceStart: OffsetDateTime?): Pair<Instant, EventException?> {
        val recurrenceId = occurrenceStart?.toInstant()
            ?: throw BusinessException(ErrorCode.INVALID_INPUT, "이 일정만 수정·삭제하려면 occurrenceStart가 필요합니다.")
        checkOccurrenceInBounds(occurrenceStart, event.isAllDay)
        if (!RecurrenceExpander.isOccurrence(event, recurrenceId)) {
            throw BusinessException(ErrorCode.OCCURRENCE_NOT_FOUND)
        }
        val exception = eventExceptionRepository.findByEventIdAndRecurrenceId(requireNotNull(event.id), recurrenceId)
        if (exception?.type == EventExceptionType.DELETED) {
            throw BusinessException(ErrorCode.OCCURRENCE_NOT_FOUND)
        }
        return recurrenceId to exception
    }

    private fun requireScope(scope: RecurrenceScope?): RecurrenceScope =
        scope ?: throw BusinessException(ErrorCode.RECURRENCE_SCOPE_REQUIRED)

    // 회차가 생기는 방식. 전체 수정에서 이 값이 바뀌면 기존 예외를 지운다
    // 종일 회차는 UTC 날짜로 펼치므로 시간대가 바뀌어도 회차가 그대로다
    private fun Event.schedule(): List<Any?> = listOf(startAt, endAt, isAllDay, timezone.takeUnless { isAllDay }, rrule)

    // 생성과 이 일정과 이후 수정이 같이 쓰는 일정 만들기 (검증 포함, 저장은 하지 않음)
    // timezone: 검증한 시간대 또는 null (null이면 기본값 UTC로 저장)
    private fun buildEvent(
        calendar: Calendar,
        userId: Long,
        categoryId: Long?,
        title: String,
        description: String?,
        location: String?,
        isAllDay: Boolean,
        startAt: OffsetDateTime?,
        endAt: OffsetDateTime?,
        startDate: LocalDate?,
        endDate: LocalDate?,
        timezone: String?,
        rrule: String?,
        skipUntilBounds: Boolean = false,
    ): Event {
        val period = toPeriod(isAllDay, startAt, endAt, startDate, endDate)
        val recurrence = resolveRecurrence(rrule, isAllDay, period.first, period.second, timezone, skipUntilBounds)
        val event = Event.create(
            calendar = calendar,
            category = findCategoryIn(calendar, categoryId),
            user = userRepository.getReferenceById(userId),
            title = title,
            description = description,
            location = location,
            startAt = period.first,
            endAt = period.second,
            isAllDay = isAllDay,
        )
        event.changeRecurrence(timezone ?: Event.DEFAULT_TIMEZONE, recurrence?.rrule, recurrence?.recurUntil)
        return event
    }

    // 휴지통 일정은 없는 것으로 본다
    private fun findEvent(eventId: Long): Event =
        eventRepository.findByIdOrNull(eventId)?.takeIf { it.deletedAt == null }
            ?: throw BusinessException(ErrorCode.EVENT_NOT_FOUND)

    // 수정·삭제할 일정을 잠가 읽는다 (같은 일정의 동시 요청을 차례로 처리). 휴지통 일정은 없는 것으로 본다
    // 트랜잭션의 첫 조회여야 한다. InnoDB REPEATABLE READ는 첫 일반 조회 때 읽기 기준을 정해서, 그 뒤에 잠그면 앞 요청이 넣은 줄을 못 본다
    // 일반 조회로 이미 읽은 일정은 잠금 조회도 그 옛 값을 그대로 돌려준다 (Hibernate). 그래서 findEvent 뒤에 부르면 안 된다
    // 예외: 수정(updateInternal)은 lockCalendarOf의 일반 조회(캘린더 id만, 엔티티 아님)가 먼저라 읽기 기준이 잠금 대기 전에 정해진다
    //   일정 칸은 이 잠금 조회가 최신 값을 읽고 version 검사가 막는다. 복사할 숨김·공유는 잠금 조회로 최신 값을 읽는다 (copyHiddenAndShares)
    //   나머지 잠금 뒤 일반 조회(authorize의 이용 관계·조율방 참여자, findCategoryIn)는 잠금 전 시점을 본다
    //   기다리는 사이 빠진 권한은 옛 값대로 판단될 수 있다 (드물어서 허용. 카테고리 삭제는 일정 version을 올려 409로 먼저 막힌다)
    // 읽기 전용 트랜잭션에서 부르면 MySQL 1792 오류. update·delete의 메서드 @Transactional을 유지한다
    private fun findEventForUpdate(eventId: Long): Event =
        eventRepository.findForUpdate(eventId) ?: throw BusinessException(ErrorCode.EVENT_NOT_FOUND)

    // 캘린더 줄을 S로 잠근다. 캘린더 삭제(캘린더 X → 일정 X)와 같은 순서가 되도록 일정 잠금·숨김 줄보다 먼저 부른다
    // 수정·숨기기·보이기만 부른다. 새 일정·숨김 줄 INSERT가 FK로 캘린더 줄 S를 걸어, 일정 줄을 먼저 잡으면 캘린더 삭제와 순환이 생긴다
    // 휴지통 이동·복원·영구 삭제·자동 정리는 캘린더 줄을 거는 FK INSERT가 없어 순환이 없으므로 부르지 않는다
    // (복원·영구 삭제에 넣으면 영구 삭제 뒤 복원이 성공해 회차가 되살아나는 등 결과가 바뀐다)
    // 일정이 없으면 404. 캘린더가 그사이 지워졌으면 뒤의 일정 조회가 404를 낸다
    private fun lockCalendarOf(eventId: Long) {
        val calendarId = eventRepository.findCalendarIdById(eventId) ?: throw BusinessException(ErrorCode.EVENT_NOT_FOUND)
        calendarRepository.lockForShare(calendarId)
    }

    // 복원·영구 삭제할 휴지통 일정을 잠가 읽는다 (만료 전만). 트랜잭션의 첫 조회여야 한다 (findEventForUpdate와 같은 규칙)
    private fun findTrashedForUpdate(eventId: Long): Event =
        eventRepository.findTrashedForUpdate(eventId, trashCutoff()) ?: throw BusinessException(ErrorCode.EVENT_NOT_FOUND)

    // 이보다 먼저 휴지통에 들어간 항목은 만료 (스케줄러가 정리하기 전에도 없는 것으로 본다)
    private fun trashCutoff(): Instant = Instant.now().minus(TRASH_RETENTION)

    // 휴지통 API는 편집 권한이 없거나 이용 관계가 없으면 403 대신 404 (휴지통이 있는지 알리지 않는다)
    private fun checkEditableOrNotFound(userId: Long, calendar: Calendar, notFound: ErrorCode) {
        try {
            checkEditable(userId, calendar)
        } catch (e: BusinessException) {
            if (e.errorCode == ErrorCode.FORBIDDEN) throw BusinessException(notFound)
            throw e
        }
    }

    // 수정 폼·상세 창을 연 뒤 다른 곳에서 먼저 바꿨으면 409 (반복 일정은 범위와 상관없이 시리즈의 version)
    private fun checkVersion(event: Event, version: Long) {
        if (version != event.version) {
            throw BusinessException(ErrorCode.EVENT_VERSION_CONFLICT)
        }
    }

    // 이용 관계가 있으면 조회 가능 (OWNER, EDITOR, VIEWER)
    private fun checkReadable(userId: Long, calendar: Calendar): Subscribe =
        subscribeRepository.findByUserIdAndCalendarId(userId, calendar.idOrThrow())
            ?: throw BusinessException(ErrorCode.FORBIDDEN)

    // 생성·수정·삭제는 같은 편집 권한으로 확인
    private fun checkEditable(userId: Long, calendar: Calendar) {
        if (checkReadable(userId, calendar).role !in CalendarRole.EDITABLE_ROLES) {
            throw BusinessException(ErrorCode.FORBIDDEN)
        }
    }

    // 일정과 같은 캘린더의 카테고리만 지정 가능, null이면 카테고리 없음
    private fun findCategoryIn(calendar: Calendar, categoryId: Long?): EventCategory? {
        if (categoryId == null) return null
        val category = eventCategoryRepository.findByIdOrNull(categoryId)
        if (category == null || category.calendar.id != calendar.id) {
            throw BusinessException(ErrorCode.CATEGORY_NOT_IN_CALENDAR)
        }
        return category
    }

    // 시간 일정: startAt ~ endAt 그대로 (UTC 순간으로 저장)
    // 종일 일정: 날짜만 사용해 시작일 UTC 자정 ~ 종료일 다음 날 UTC 자정
    // (시간을 받으면 JSON 변환 과정에서 UTC로 바뀌어 날짜가 밀릴 수 있어 날짜 필드를 따로 받는다)
    private fun toPeriod(
        isAllDay: Boolean,
        startAt: OffsetDateTime?,
        endAt: OffsetDateTime?,
        startDate: LocalDate?,
        endDate: LocalDate?,
    ): Pair<Instant, Instant> {
        val period = if (isAllDay) {
            if (startDate == null || endDate == null) {
                throw BusinessException(ErrorCode.INVALID_INPUT, "종일 일정은 startDate와 endDate가 필요합니다.")
            }
            if (endDate.isBefore(startDate)) {
                throw BusinessException(ErrorCode.INVALID_EVENT_TIME)
            }
            // 종일은 날짜로 비교한다 (아래 UTC 범위는 하루 여유가 있어 2201-01-01 종일도 통과한다)
            if (!EventTimeBounds.contains(startDate) || !EventTimeBounds.contains(endDate)) {
                throw BusinessException(ErrorCode.INVALID_EVENT_TIME, EventTimeBounds.EVENT_MESSAGE)
            }
            startDate.atStartOfDay(ZoneOffset.UTC).toInstant() to
                endDate.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant()
        } else {
            if (startAt == null || endAt == null) {
                throw BusinessException(ErrorCode.INVALID_INPUT, "시간 일정은 startAt과 endAt이 필요합니다.")
            }
            startAt.toInstant() to endAt.toInstant()
        }
        // 끝은 시작보다 뒤여야 한다 (종일은 끝에 하루를 더해 같은 날짜도 통과). 이미 저장된 길이 0 일정은 그대로 둔다
        if (!period.second.isAfter(period.first)) {
            throw BusinessException(ErrorCode.INVALID_EVENT_TIME, "종료 일시는 시작 일시보다 뒤여야 합니다.")
        }
        if (!EventTimeBounds.contains(period.first) || !EventTimeBounds.contains(period.second)) {
            throw BusinessException(ErrorCode.INVALID_EVENT_TIME, EventTimeBounds.EVENT_MESSAGE)
        }
        return period
    }

    // 요청에 시간대가 있으면 검증한 이름, 없으면 null
    private fun givenTimezone(timezone: String?): String? =
        if (timezone.isNullOrBlank()) null else validTimezone(timezone)

    // 반복 규칙이 없으면 null (반복 없는 일정)
    private fun resolveRecurrence(
        rrule: String?,
        isAllDay: Boolean,
        startAt: Instant,
        endAt: Instant,
        timezone: String?,
        skipUntilBounds: Boolean = false,
    ): RecurrenceRule.Result? =
        if (rrule.isNullOrBlank()) null else RecurrenceRule.resolve(rrule, isAllDay, startAt, endAt, timezone, skipUntilBounds)

    private fun validTimezone(timezone: String?): String {
        if (timezone.isNullOrBlank()) return Event.DEFAULT_TIMEZONE
        return try {
            ZoneId.of(timezone).id
        } catch (e: DateTimeException) {
            throw BusinessException(ErrorCode.INVALID_INPUT, "올바르지 않은 시간대입니다: $timezone")
        }
    }

    // 일정이 바뀌었다고 알린다. period가 null이면 전체 기간 (반복 일정)
    // 이 일정을 공유한 조율방에도 알린다 (방 찾기는 일반 조회라 일정 줄 잠금 뒤여야 한다)
    private fun publishEventsChanged(event: Event, period: Pair<Instant, Instant>?) {
        val eventId = requireNotNull(event.id)
        eventPublisher.publishEvent(
            CalendarChangedEvent(
                type = SyncType.EVENTS_CHANGED,
                calendarId = event.calendar.idOrThrow(),
                eventId = eventId,
                from = period?.first,
                to = period?.second,
            ),
        )
        sharedEventRoomSignals.eventChanged(eventId)
    }

    // 신호에 담을 기간. 종일 일정은 보는 사람 시간대의 날짜로 비교되어(ViewRange) UTC 기간과 하루까지 어긋나므로 앞뒤 하루씩 넓힌다
    private fun changedPeriod(startAt: Instant, endAt: Instant, isAllDay: Boolean): Pair<Instant, Instant> =
        if (isAllDay) startAt.minus(ONE_DAY) to endAt.plus(ONE_DAY) else startAt to endAt

    private fun union(a: Pair<Instant, Instant>, b: Pair<Instant, Instant>): Pair<Instant, Instant> =
        minOf(a.first, b.first) to maxOf(a.second, b.second)

    private fun Calendar.idOrThrow(): Long = requireNotNull(id)

    private fun Subscribe.idOrThrow(): Long = requireNotNull(id)

    companion object {
        private val MAX_RANGE: Duration = Duration.ofDays(93)
        private val DB_MARGIN: Duration = Duration.ofDays(1)
        private val ONE_DAY: Duration = Duration.ofDays(1)

        // 휴지통 보관 기간. 이보다 오래된 휴지통 항목은 만료 (스케줄러가 정리)
        internal val TRASH_RETENTION: Duration = Duration.ofDays(30)
    }
}
