package com.team4.live_calendar.domain.share.repository

import com.team4.live_calendar.domain.share.entity.ShareTagConnection
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param

interface ShareTagConnectionRepository : JpaRepository<ShareTagConnection, Long> {
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from ShareTagConnection c where c.share.id = :shareId")
    fun deleteAllByShareId(@Param("shareId") shareId: Long): Int
}
