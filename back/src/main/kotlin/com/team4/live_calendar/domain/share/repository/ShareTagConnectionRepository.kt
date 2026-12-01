package com.team4.live_calendar.domain.share.repository

import com.team4.live_calendar.domain.share.entity.ShareTagConnection
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param

interface ShareTagConnectionRepository : JpaRepository<ShareTagConnection, Long> {
    @Query(
        """
        select c
        from ShareTagConnection c
        join fetch c.tag
        where c.share.id = :shareId
        order by c.id asc
        """,
    )
    fun findAllWithTagByShareId(@Param("shareId") shareId: Long): List<ShareTagConnection>

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from ShareTagConnection c where c.share.id = :shareId")
    fun deleteAllByShareId(@Param("shareId") shareId: Long): Int

    @Modifying(flushAutomatically = true)
    @Query("delete from ShareTagConnection c where c.share.id = :shareId")
    fun replaceAllByShareId(@Param("shareId") shareId: Long): Int
}
