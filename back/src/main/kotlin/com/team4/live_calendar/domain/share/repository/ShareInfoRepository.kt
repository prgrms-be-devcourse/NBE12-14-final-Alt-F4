package com.team4.live_calendar.domain.share.repository

import com.team4.live_calendar.domain.share.entity.ShareInfo
import org.springframework.data.domain.Page
import org.springframework.data.domain.Pageable
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param

interface ShareInfoRepository : JpaRepository<ShareInfo, Long> {

    // 회원 탈퇴: 내가 만든 공유 페이지
    fun findAllByUserId(userId: Long): List<ShareInfo>

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from ShareInfo s where s.id = :shareId")
    fun findByIdForUpdate(shareId: Long): ShareInfo?

    // 같은 공유의 캘린더를 동시에 삭제해도 연결을 지우기 전에 공유 페이지에서 차례를 기다린다
    @Query(
        value = """
            select s.id
            from share_info s
            join share_calendar_connection c on c.share_id = s.id
            where c.calendar_id = :calendarId
            order by s.id
            for update of s
        """,
        nativeQuery = true,
    )
    fun lockShareIdsByCalendarId(calendarId: Long): List<Long>

    @Modifying
    @Query(
        value = """
            update share_info s
            left join share_calendar_connection c on c.share_id = s.id
            set s.is_public = false, s.updated_at = utc_timestamp(6)
            where s.id in (:shareIds)
              and s.is_public = true
              and c.id is null
        """,
        nativeQuery = true,
    )
    fun unpublishEmptyShares(shareIds: List<Long>): Int

    // 검색어는 제목·설명·태그 이름 중 하나에 들어 있으면 찾는다
    @Query(
        """
        select s
        from ShareInfo s
        where s.user.id = :userId
          and (
              :keyword is null
              or locate(lower(:keyword), lower(s.title)) > 0
              or locate(lower(:keyword), lower(coalesce(s.content, ''))) > 0
              or exists (
                  select 1
                  from ShareTagConnection kc
                  where kc.share = s
                    and locate(lower(:keyword), lower(kc.tag.name)) > 0
              )
          )
        order by s.createdAt desc, s.id desc
        """,
    )
    fun searchMyShares(
        @Param("userId") userId: Long,
        @Param("keyword") keyword: String?,
    ): List<ShareInfo>

    // 검색어는 제목·설명·태그 이름 중 하나에 들어 있으면 찾는다
    @Query(
        """
        select s
        from ShareInfo s
        where s.isPublic = true
          and exists (
              select 1
              from ShareCalendarConnection connection
              where connection.share = s
          )
          and (
              :keyword is null
              or locate(lower(:keyword), lower(s.title)) > 0
              or locate(lower(:keyword), lower(coalesce(s.content, ''))) > 0
              or exists (
                  select 1
                  from ShareTagConnection kc
                  where kc.share = s
                    and locate(lower(:keyword), lower(kc.tag.name)) > 0
              )
          )
          and (
              :tag is null
              or exists (
                  select 1
                  from ShareTagConnection c
                  where c.share = s
                    and lower(c.tag.name) = lower(:tag)
              )
          )
        order by s.createdAt desc, s.id desc
        """,
    )
    fun searchPublicShares(
        @Param("keyword") keyword: String?,
        @Param("tag") tag: String?,
        pageable: Pageable,
    ): Page<ShareInfo>
}
