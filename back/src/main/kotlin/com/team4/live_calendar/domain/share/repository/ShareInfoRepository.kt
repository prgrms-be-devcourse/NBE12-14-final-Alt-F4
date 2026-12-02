package com.team4.live_calendar.domain.share.repository

import com.team4.live_calendar.domain.share.entity.ShareInfo
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param

interface ShareInfoRepository : JpaRepository<ShareInfo, Long> {

    // 회원 탈퇴: 내가 만든 공유 페이지
    fun findAllByUserId(userId: Long): List<ShareInfo>

    @Query(
        """
        select s
        from ShareInfo s
        where s.user.id = :userId
          and (
              :keyword is null
              or locate(lower(:keyword), lower(s.title)) > 0
              or locate(lower(:keyword), lower(coalesce(s.content, ''))) > 0
          )
        order by s.createdAt desc, s.id desc
        """,
    )
    fun searchMyShares(
        @Param("userId") userId: Long,
        @Param("keyword") keyword: String?,
    ): List<ShareInfo>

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
    ): List<ShareInfo>
}
