package com.team4.live_calendar.domain.user.service

import com.team4.live_calendar.domain.auth.repository.RefreshTokenRepository
import com.team4.live_calendar.domain.calendar.entity.CalendarRole
import com.team4.live_calendar.domain.calendar.entity.InvitationStatus
import com.team4.live_calendar.domain.calendar.entity.Subscribe
import com.team4.live_calendar.domain.calendar.repository.CalendarGroupRepository
import com.team4.live_calendar.domain.calendar.repository.CalendarInvitationRepository
import com.team4.live_calendar.domain.calendar.repository.SubscribeRepository
import com.team4.live_calendar.domain.calendar.service.CalendarService
import com.team4.live_calendar.domain.category.repository.CategoryOptionRepository
import com.team4.live_calendar.domain.event.repository.EventOptionRepository
import com.team4.live_calendar.domain.notification.repository.NotificationRepository
import com.team4.live_calendar.domain.room.service.RoomService
import com.team4.live_calendar.domain.share.repository.ShareInfoRepository
import com.team4.live_calendar.domain.share.service.ShareService
import com.team4.live_calendar.domain.user.dto.UserWithdrawRequest
import com.team4.live_calendar.domain.user.repository.UserRepository
import com.team4.live_calendar.global.exception.BusinessException
import com.team4.live_calendar.global.exception.ErrorCode
import com.team4.live_calendar.global.security.UserWithdrawnEvent
import org.springframework.context.ApplicationEventPublisher
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

// 회원 탈퇴. 회원 줄은 남기고(다른 사람의 일정·채팅·초대가 가리킨다) 내 관계·그룹·나만 쓰던 데이터를 지운다
// 여러 도메인을 건드리므로 각 도메인의 삭제·나가기 처리를 순서대로 부른다
@Service
class UserWithdrawalService(
    private val userRepository: UserRepository,
    private val passwordEncoder: PasswordEncoder,
    private val roomService: RoomService,
    private val calendarService: CalendarService,
    private val subscribeRepository: SubscribeRepository,
    private val eventOptionRepository: EventOptionRepository,
    private val categoryOptionRepository: CategoryOptionRepository,
    private val calendarGroupRepository: CalendarGroupRepository,
    private val calendarInvitationRepository: CalendarInvitationRepository,
    private val shareInfoRepository: ShareInfoRepository,
    private val shareService: ShareService,
    private val notificationRepository: NotificationRepository,
    private val refreshTokenRepository: RefreshTokenRepository,
    private val eventPublisher: ApplicationEventPublisher,
) {

    @Transactional
    fun withdraw(userId: Long, request: UserWithdrawRequest) {
        // 같은 회원이 동시에 두 번 탈퇴하면 뒤의 요청은 앞의 탈퇴가 끝난 뒤 못 찾아 404로 끝난다
        val user = userRepository.findActiveForUpdate(userId)
            ?: throw BusinessException(ErrorCode.USER_NOT_FOUND)
        // 비밀번호가 없는 회원(나중의 소셜 회원)은 이 방법으로 탈퇴하지 않는다
        val passwordHash = user.passwordHash
        if (passwordHash == null || !passwordEncoder.matches(request.password, passwordHash)) {
            throw BusinessException(ErrorCode.INVALID_PASSWORD)
        }

        // 1. 조율방을 먼저: 공통 캘린더의 VIEWER 관계를 방 규칙(나가기·삭제 신호)대로 지워야 아래에 일반 관계만 남는다
        roomService.cleanUpForWithdrawal(userId)
        // 2. 캘린더: 내 관계를 모두 지우고, 그 결과 아무도 안 쓰게 된 캘린더(혼자 쓰던 내 캘린더 등)는 지운다
        cleanUpCalendars(userId)
        // 3. 내 관계가 모두 지워졌으니 내 그룹을 모두 지운다 (관계가 그룹을 참조해서 관계 뒤에)
        calendarGroupRepository.deleteAll(calendarGroupRepository.findAllByUserIdOrdered(userId))
        // 4. 내 공유 페이지 (연결·태그와 S3 이미지까지)
        shareInfoRepository.findAllByUserId(userId).forEach { shareService.delete(userId, requireNotNull(it.id)) }
        // 5. 내가 받은 알림과 모든 기기의 로그인
        notificationRepository.deleteAllByUserId(userId)
        refreshTokenRepository.deleteAllByUserId(userId)
        // 6. 개인정보를 지운다 (줄과 id는 남는다)
        val now = Instant.now()
        user.withdraw(now)
        // 7. Refresh Token은 위에서 지웠지만 이미 나간 Access Token은 만료까지 유효하다. 커밋 뒤 남은 토큰을 거절하고 열린 화면에 로그아웃 신호를 보낸다
        eventPublisher.publishEvent(UserWithdrawnEvent(userId, now))
    }

    // 관계마다: 캘린더 줄 잠금 → (OWNER면 링크 폐기) → 내 관계 삭제 → 남은 사람이 없으면 캘린더 삭제
    // 혼자 쓰던 내 캘린더는 마지막 단계에서 지워지고, 남이 쓰는 캘린더는 내 관계만 빠진 채 남는다
    // 캘린더 id 순서로 잠가서, 같은 캘린더들을 함께 쓰는 두 회원이 동시에 탈퇴해도 서로 반대 순서로 기다리지 않게 한다
    private fun cleanUpCalendars(userId: Long) {
        subscribeRepository.findAllByUserId(userId)
            .sortedBy { requireNotNull(it.calendar.id) }
            .forEach { subscribe ->
                val calendarId = requireNotNull(subscribe.calendar.id)
                calendarService.lockForLeave(calendarId)
                if (subscribe.role == CalendarRole.OWNER) revokeInviteLinks(calendarId)
                removeSubscribe(subscribe)
                calendarService.deleteIfUnused(calendarId)
            }
    }

    // 다른 사람이 쓰는 캘린더는 내 OWNER 관계만 빠져 주인 없는 캘린더가 된다(조율방 공통 캘린더와 같은 상태)
    // 편집·보기는 원래 역할대로 되고 이름 수정·삭제·초대는 아무도 못 한다. 내가 발급한 링크로 새로 들어오지 못하게 폐기한다
    private fun revokeInviteLinks(calendarId: Long) {
        calendarInvitationRepository.findAllByCalendarIdAndStatus(calendarId, InvitationStatus.ACTIVE)
            .forEach { it.revoke() }
    }

    // 구독 취소·방 나가기와 같은 순서: 개인 표시 설정 → 이용 관계
    private fun removeSubscribe(subscribe: Subscribe) {
        val subscribeId = requireNotNull(subscribe.id)
        eventOptionRepository.deleteAllBySubscribeId(subscribeId)
        categoryOptionRepository.deleteAllBySubscribeId(subscribeId)
        subscribeRepository.delete(subscribe)
    }

}
