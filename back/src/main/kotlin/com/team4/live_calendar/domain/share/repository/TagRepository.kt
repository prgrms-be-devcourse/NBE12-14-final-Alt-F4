package com.team4.live_calendar.domain.share.repository

import com.team4.live_calendar.domain.share.entity.Tag
import jakarta.persistence.LockModeType
import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param

interface TagRepository : JpaRepository<Tag, Long> {

    @Query(
        """
        select t.name
        from Tag t
        where locate(lower(:keyword), lower(t.name)) > 0
          and exists (
              select 1
              from ShareTagConnection c
              where c.tag = t
                and (
                    c.share.user.id = :userId
                    or (
                        c.share.isPublic = true
                        and exists (
                            select 1
                            from ShareCalendarConnection connection
                            where connection.share = c.share
                        )
                    )
                )
          )
        order by t.name, t.id
        """,
    )
    fun findVisibleTagNames(
        @Param("userId") userId: Long,
        @Param("keyword") keyword: String,
        pageable: Pageable,
    ): List<String>

    // tag.name의 비교 규칙으로 정렬해 동시 요청도 같은 순서로 잠근다
    @Query(
        value = """
            select requested.tag_name
            from json_table(:namesJson, '$[*]' columns (
                tag_order for ordinality,
                tag_name varchar(100) path '$'
            )) as requested
            order by convert(requested.tag_name using utf8mb4) collate utf8mb4_unicode_ci, requested.tag_order
        """,
        nativeQuery = true,
    )
    fun sortNamesForInsert(namesJson: String): List<String>

    // 동시에 같은 이름을 등록해도 기존 태그와 생성 시각을 그대로 쓴다
    @Modifying
    @Query(
        value = """
            insert into tag (name, created_at, updated_at)
            values (:name, utc_timestamp(6), utc_timestamp(6))
            on duplicate key update id = id
        """,
        nativeQuery = true,
    )
    fun insertIfAbsent(name: String): Int

    // 일반 조회의 스냅샷에 없어도 앞선 트랜잭션에서 생성한 태그를 읽는다
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from Tag t where t.name = :name")
    fun findByNameForUpdate(name: String): Tag?
}
