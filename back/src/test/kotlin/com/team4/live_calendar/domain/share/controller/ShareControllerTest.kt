package com.team4.live_calendar.domain.share.controller

import com.team4.live_calendar.global.publicid.code
import com.team4.live_calendar.global.publicid.pk
import com.jayway.jsonpath.JsonPath
import com.team4.live_calendar.domain.calendar.entity.Calendar
import com.team4.live_calendar.domain.calendar.entity.CalendarGroup
import com.team4.live_calendar.domain.calendar.entity.CalendarRole
import com.team4.live_calendar.domain.calendar.entity.Subscribe
import com.team4.live_calendar.domain.calendar.repository.CalendarGroupRepository
import com.team4.live_calendar.domain.calendar.repository.SubscribeRepository
import com.team4.live_calendar.domain.share.entity.ShareCalendarConnection
import com.team4.live_calendar.domain.share.entity.ShareInfo
import com.team4.live_calendar.domain.share.entity.ShareTagConnection
import com.team4.live_calendar.domain.share.entity.Tag
import com.team4.live_calendar.domain.share.repository.ShareInfoRepository
import com.team4.live_calendar.domain.user.entity.User
import com.team4.live_calendar.global.publicid.PublicIdKind
import com.team4.live_calendar.global.publicid.PublicIds
import jakarta.persistence.EntityManager
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.mockito.Mockito
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.mock.web.MockMultipartFile
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.delete
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.multipart
import org.springframework.test.web.servlet.patch
import org.springframework.test.web.servlet.post
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionSynchronizationManager
import org.springframework.web.multipart.MultipartFile

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class ShareControllerTest(
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val em: EntityManager,
    @Autowired private val shareInfoRepository: ShareInfoRepository,
    @Autowired private val calendarGroupRepository: CalendarGroupRepository,
    @Autowired private val subscribeRepository: SubscribeRepository,
    @Autowired private val publicIds: PublicIds,
) {

    @MockitoBean
    private lateinit var shareImageStorage: com.team4.live_calendar.domain.share.service.ShareImageStorage

    @Test
    fun `내 캘린더 두 개를 공유하면 201을 반환하고 요청 순서대로 연결한다`() {
        val owner = persist(User.signUp("owner@mail.com", "{bcrypt}hash", "소유자"))
        val firstId = createOwnedCalendar(owner, "정기 모임")
        val secondId = createOwnedCalendar(owner, "행사 일정")
        val ownerId = checkNotNull(owner.id)

        val response = postShare(owner, listOf(secondId, firstId))
            .andExpect {
                status { isCreated() }
                jsonPath("$.shareId") { exists() }
            }
            .andReturn().response

        val shareId = readInternalShareId(response.contentAsString)
        em.flush()
        em.clear()

        val share = checkNotNull(em.find(ShareInfo::class.java, shareId))
        assertEquals(ownerId, share.user.id)
        assertEquals("동아리 공지", share.title)
        assertTrue(share.isPublic)

        val connections = findConnections(shareId)

        assertEquals(listOf(secondId, firstId), connections.map { it.calendar.id })
        assertEquals(listOf(1, 2), connections.map { it.displayOrder })
    }

    @Test
    fun `같은 캘린더를 중복 요청하면 201을 반환하고 한 번만 연결한다`() {
        val owner = persist(User.signUp("owner@mail.com", "{bcrypt}hash", "소유자"))
        val calendarId = createOwnedCalendar(owner, "정기 모임")

        val response = postShare(owner, listOf(calendarId, calendarId))
            .andExpect {
                status { isCreated() }
                jsonPath("$.shareId") { exists() }
            }
            .andReturn().response

        val shareId = readInternalShareId(response.contentAsString)
        em.flush()
        em.clear()

        assertEquals(listOf(calendarId), findConnections(shareId).map { it.calendar.id })
    }

    @Test
    fun `이미지가 없는 기존 JSON 생성 요청도 동작한다`() {
        val owner = persist(User.signUp("owner-json-share@mail.com", "{bcrypt}hash", "소유자"))
        val calendarId = createOwnedCalendar(owner, "정기 모임")

        mockMvc.post("/api/v1/shares") {
            with(authentication(
                UsernamePasswordAuthenticationToken(checkNotNull(owner.id).toString(), null, emptyList()),
            ))
            contentType = MediaType.APPLICATION_JSON
            content = """{"title":"JSON 공유","calendarIds": ["${code(PublicIdKind.CALENDAR, calendarId)}"],"isPublic":true}"""
        }.andExpect {
            status { isCreated() }
            jsonPath("$.shareId") { exists() }
        }
    }

    @Test
    fun `태그를 포함한 JSON 공유는 기존 태그를 재사용하고 태그 검색에 표시된다`() {
        val owner = persist(User.signUp("owner-tags@mail.com", "{bcrypt}hash", "소유자"))
        val reader = persist(User.signUp("reader-tags@mail.com", "{bcrypt}hash", "조회자"))
        val calendarId = createOwnedCalendar(owner, "정기 모임")
        val existingTag = persist(Tag.create("SpOrTs"))

        val response = mockMvc.post("/api/v1/shares") {
            with(authentication(
                UsernamePasswordAuthenticationToken(checkNotNull(owner.id).toString(), null, emptyList()),
            ))
            contentType = MediaType.APPLICATION_JSON
            content = """
                {
                    "title": "태그가 있는 공유",
                    "calendarIds": ["${code(PublicIdKind.CALENDAR, calendarId)}"],
                    "isPublic": true,
                    "tags": ["  Sports ", "sports", "야구"]
                }
            """.trimIndent()
        }.andExpect { status { isCreated() } }.andReturn().response

        val shareId = readInternalShareId(response.contentAsString)
        em.flush()
        em.clear()

        val tags = findTagConnections(shareId).map { it.tag }
        assertEquals(listOf(existingTag.name, "야구").sorted(), tags.map { it.name }.sorted())
        assertEquals(existingTag.id, tags.single { it.name.equals("sports", ignoreCase = true) }.id)

        getShareList(reader, tag = "  sPORTs  ").andExpect {
            status { isOk() }
            jsonPath("$.content.length()") { value(1) }
            jsonPath("$.content[0].shareId") { value(publicIds.encode(PublicIdKind.SHARE, shareId)) }
        }
    }

    @Test
    fun `DB에서 같은 이름으로 비교되는 태그는 정렬 순서대로 한 번만 연결한다`() {
        val owner = persist(User.signUp("owner-tag-order@mail.com", "{bcrypt}hash", "소유자"))
        val calendarId = createOwnedCalendar(owner, "정기 모임")
        val existingTag = persist(Tag.create("e"))

        val response = postShare(owner, listOf(calendarId), tagsJson = """["f", "é", "è"]""")
            .andExpect { status { isCreated() } }
            .andReturn().response

        val shareId = readInternalShareId(response.contentAsString)
        em.flush()
        em.clear()

        val tags = findTagConnections(shareId).map { it.tag }
        assertEquals(listOf("e", "f"), tags.map { it.name })
        assertEquals(existingTag.id, tags.first().id)
    }

    @Test
    fun `이미지와 태그를 포함하면 Object Key와 태그를 저장한다`() {
        val owner = persist(User.signUp("owner-image@mail.com", "{bcrypt}hash", "소유자"))
        val calendarId = createOwnedCalendar(owner, "정기 모임")
        val imageKey = "share-pages/1/${java.util.UUID.randomUUID()}.png"
        Mockito.doReturn(imageKey).`when`(shareImageStorage)
            .upload(Mockito.anyLong(), anyMultipartFile())

        val response = postShare(
            owner,
            listOf(calendarId),
            image = MockMultipartFile("image", "cover.png", "image/png", PNG_BYTES),
            tagsJson = """["  대표 일정  "]""",
        ).andExpect { status { isCreated() } }
            .andReturn().response

        val shareId = readInternalShareId(response.contentAsString)
        em.flush()
        em.clear()
        assertEquals(imageKey, checkNotNull(em.find(ShareInfo::class.java, shareId)).imageObjectKey)
        assertEquals(listOf("대표 일정"), findTagConnections(shareId).map { it.tag.name })
    }

    @Test
    fun `공백이나 null 또는 100자를 넘는 태그를 보내면 공유를 저장하거나 이미지를 업로드하지 않는다`() {
        val owner = persist(User.signUp("owner-invalid-tags@mail.com", "{bcrypt}hash", "소유자"))
        val calendarId = createOwnedCalendar(owner, "정기 모임")
        val image = MockMultipartFile("image", "cover.png", "image/png", PNG_BYTES)
        val shareCountBefore = shareInfoRepository.count()
        val newTag = "새로운 후보 태그"
        val invalidTags = listOf("\"   \"", "\" ${"가".repeat(101)} \"", "null")

        invalidTags.forEach { invalidTag ->
            postShare(owner, listOf(calendarId), image = image, tagsJson = """["$newTag", $invalidTag]""")
                .andExpect {
                    status { isBadRequest() }
                    jsonPath("$.code") { value("INVALID_INPUT") }
                }
        }

        assertEquals(shareCountBefore, shareInfoRepository.count())
        val savedNames = em.createQuery("select t.name from Tag t where t.name = :name", String::class.java)
            .setParameter("name", newTag)
            .resultList
        assertTrue(savedNames.isEmpty())
        Mockito.verifyNoInteractions(shareImageStorage)
    }

    @Test
    fun `S3 업로드에 실패하면 공유 페이지 생성도 롤백한다`() {
        val owner = persist(User.signUp("owner-image-fail@mail.com", "{bcrypt}hash", "소유자"))
        val calendarId = createOwnedCalendar(owner, "정기 모임")
        Mockito.doThrow(IllegalStateException("S3 unavailable")).`when`(shareImageStorage)
            .upload(Mockito.anyLong(), anyMultipartFile())

        postShare(
            owner,
            listOf(calendarId),
            image = MockMultipartFile("image", "cover.png", "image/png", PNG_BYTES),
        ).andExpect {
            status { isInternalServerError() }
        }

        em.flush()
        val shareWithoutImage = em.createQuery(
            "select s from ShareInfo s where s.user.id = :userId order by s.id desc",
            ShareInfo::class.java,
        ).setParameter("userId", checkNotNull(owner.id))
            .setMaxResults(1)
            .singleResult
        assertNull(shareWithoutImage.imageObjectKey)
    }

    @Test
    fun `공유 상세 조회에 Presigned 이미지 URL을 포함한다`() {
        val owner = persist(User.signUp("owner-image-detail@mail.com", "{bcrypt}hash", "소유자"))
        val share = persistShareWithCalendar(owner, "이미지 공유")
        val shareId = checkNotNull(share.id)
        val objectKey = "share-pages/$shareId/cover.webp"
        share.assignImageObjectKey(objectKey)
        Mockito.doReturn("https://s3.example.test/presigned")
            .`when`(shareImageStorage).presignedGetUrl(objectKey)
        em.flush()

        getShareDetail(owner, shareId).andExpect {
            status { isOk() }
            jsonPath("$.imageUrl") { value("https://s3.example.test/presigned") }
        }
    }

    @Test
    fun `Presigned URL 생성 실패는 내부 오류 응답으로 처리한다`() {
        val owner = persist(User.signUp("owner-presign-fail@mail.com", "{bcrypt}hash", "소유자"))
        val share = persistShareWithCalendar(owner, "이미지 공유")
        val shareId = checkNotNull(share.id)
        val objectKey = "share-pages/$shareId/cover.webp"
        share.assignImageObjectKey(objectKey)
        Mockito.doThrow(IllegalStateException("AWS signer error"))
            .`when`(shareImageStorage).presignedGetUrl(objectKey)

        getShareDetail(owner, shareId).andExpect {
            status { isInternalServerError() }
            jsonPath("$.detail") { value("서버 오류가 발생했습니다.") }
        }
    }

    @Test
    fun `공유 페이지 소유자는 제목 소개 공개 여부를 수정할 수 있다`() {
        val owner = persist(User.signUp("owner-update@mail.com", "{bcrypt}hash", "소유자"))
        val share = persistShareWithCalendar(owner, "이전 제목", isPublic = false)
        val shareId = checkNotNull(share.id)

        mockMvc.patch("/api/v1/shares/{shareId}", publicIds.encode(PublicIdKind.SHARE, shareId)) {
            with(authentication(
                UsernamePasswordAuthenticationToken(checkNotNull(owner.id).toString(), null, emptyList()),
            ))
            contentType = MediaType.APPLICATION_JSON
            content = """{"title":"수정 제목","content":"소개","isPublic":true}"""
        }.andExpect { status { isNoContent() } }

        em.flush()
        em.clear()
        val updated = checkNotNull(em.find(ShareInfo::class.java, shareId))
        assertEquals("수정 제목", updated.title)
        assertEquals("소개", updated.content)
        assertTrue(updated.isPublic)
    }

    @Test
    fun `공유 페이지 소유자는 이미지를 제거할 수 있다`() {
        val owner = persist(User.signUp("owner-image-delete@mail.com", "{bcrypt}hash", "소유자"))
        val share = persist(ShareInfo.create(owner, "이미지 공유", null, null, isPublic = true))
        val shareId = checkNotNull(share.id)
        val oldObjectKey = "share-pages/$shareId/old.png"
        share.assignImageObjectKey(oldObjectKey)
        val synchronizationCount = TransactionSynchronizationManager.getSynchronizations().size

        mockMvc.delete("/api/v1/shares/{shareId}/image", publicIds.encode(PublicIdKind.SHARE, shareId)) {
            with(authentication(
                UsernamePasswordAuthenticationToken(checkNotNull(owner.id).toString(), null, emptyList()),
            ))
        }.andExpect { status { isNoContent() } }

        runAfterCommitCallbacksSince(synchronizationCount)
        Mockito.verify(shareImageStorage).delete(oldObjectKey)
        assertNull(checkNotNull(em.find(ShareInfo::class.java, shareId)).imageObjectKey)
    }

    @Test
    fun `공유 페이지 삭제 시 연결 정보와 페이지를 삭제한다`() {
        val owner = persist(User.signUp("owner-share-delete@mail.com", "{bcrypt}hash", "소유자"))
        val calendarId = createOwnedCalendar(owner, "연결 캘린더")
        val created = postShare(owner, listOf(calendarId)).andReturn().response
        val shareId = readInternalShareId(created.contentAsString)
        val share = checkNotNull(em.find(ShareInfo::class.java, shareId))
        val imageObjectKey = "share-pages/$shareId/cover.png"
        share.assignImageObjectKey(imageObjectKey)
        val synchronizationCount = TransactionSynchronizationManager.getSynchronizations().size

        mockMvc.delete("/api/v1/shares/{shareId}", publicIds.encode(PublicIdKind.SHARE, shareId)) {
            with(authentication(
                UsernamePasswordAuthenticationToken(checkNotNull(owner.id).toString(), null, emptyList()),
            ))
        }.andExpect { status { isNoContent() } }

        runAfterCommitCallbacksSince(synchronizationCount)
        Mockito.verify(shareImageStorage).delete(imageObjectKey)
        em.flush()
        em.clear()
        assertEquals(null, em.find(ShareInfo::class.java, shareId))
        assertEquals(0, findConnections(shareId).size)
    }

    @Test
    fun `타인 캘린더가 포함되면 403을 반환하고 공유 페이지를 저장하지 않는다`() {
        val owner = persist(User.signUp("owner@mail.com", "{bcrypt}hash", "요청자"))
        val other = persist(User.signUp("other@mail.com", "{bcrypt}hash", "다른 소유자"))
        val myCalendarId = createOwnedCalendar(owner, "내 캘린더")
        val otherCalendarId = createOwnedCalendar(other, "타인 캘린더")
        val shareCountBefore = shareInfoRepository.count()

        postShare(owner, listOf(myCalendarId, otherCalendarId))
            .andExpect {
                status { isForbidden() }
                jsonPath("$.code") { value("FORBIDDEN") }
            }

        assertEquals(shareCountBefore, shareInfoRepository.count())
    }

    private fun findConnections(shareId: Long): List<ShareCalendarConnection> =
        em.createQuery(
            "select c from ShareCalendarConnection c where c.share.id = :shareId order by c.displayOrder",
            ShareCalendarConnection::class.java,
        ).setParameter("shareId", shareId).resultList

    private fun findTagConnections(shareId: Long): List<ShareTagConnection> =
        em.createQuery(
            "select c from ShareTagConnection c join fetch c.tag where c.share.id = :shareId order by c.id",
            ShareTagConnection::class.java,
        ).setParameter("shareId", shareId).resultList

    private fun postShare(
        user: User,
        calendarIds: List<Long>,
        isPublic: Boolean = true,
        image: MockMultipartFile? = null,
        tagsJson: String? = null,
    ) = mockMvc.multipart("/api/v1/shares") {
        val tagsField = tagsJson?.let { """, "tags": $it""" }.orEmpty()
        file(
            MockMultipartFile(
                "request",
                "request.json",
                "application/json",
                """
                {
                    "title": "동아리 공지",
                    "calendarIds": [${calendarIds.joinToString { "\"${code(PublicIdKind.CALENDAR, it)}\"" }}],
                    "isPublic": $isPublic$tagsField
                }
                """.trimIndent().toByteArray(),
            ),
        )
        if (image != null) file(image)
        with(authentication(
            UsernamePasswordAuthenticationToken(checkNotNull(user.id).toString(), null, emptyList()),
        ))
    }

    companion object {
        private val PNG_BYTES = byteArrayOf(
            0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
        )
    }

    private fun createOwnedCalendar(owner: User, name: String): Long {
        val group = persist(CalendarGroup.create(owner, "내 그룹", null))
        val calendar = persist(Calendar.create(name, null, null))
        persist(Subscribe.create(owner, group, calendar, CalendarRole.OWNER, null))
        return checkNotNull(calendar.id)
    }

    private fun persistShareWithCalendar(
        owner: User,
        title: String,
        content: String? = null,
        isPublic: Boolean = true,
    ): ShareInfo {
        val share = persist(ShareInfo.create(owner, title, null, content, isPublic))
        val calendar = em.getReference(Calendar::class.java, createOwnedCalendar(owner, title))
        persist(ShareCalendarConnection.create(share, calendar, 1))
        return share
    }

    private fun <T : Any> persist(entity: T): T = entity.also { em.persist(it) }

    @ParameterizedTest
    @ValueSource(booleans = [true, false])
    fun `일괄 구독하면 선택한 캘린더를 같은 내 그룹에 추가한다`(hasMatchingGroup: Boolean) {
        val owner = persist(User.signUp("owner@mail.com", "{bcrypt}hash", "공유자"))
        val subscriber = persist(User.signUp("subscriber@mail.com", "{bcrypt}hash", "구독자"))
        val subscriberId = checkNotNull(subscriber.id)
        val groupName = "운동/주말"

        val existingGroupId = if (hasMatchingGroup) {
            checkNotNull(persist(CalendarGroup.create(subscriber, groupName, null)).id)
        } else {
            persist(CalendarGroup.create(owner, groupName, null))
            null
        }

        val calendarIds = listOf(
            createOwnedCalendar(owner, "야구"),
            createOwnedCalendar(owner, "축구"),
        )
        val shareResponse = postShare(owner, calendarIds)
            .andExpect { status { isCreated() } }
            .andReturn().response
        val shareCode = JsonPath.read<String>(shareResponse.contentAsString, "$.shareId")

        val response = mockMvc.post("/api/v1/shares/{shareId}/subscriptions", shareCode) {
            with(authentication(UsernamePasswordAuthenticationToken(subscriberId.toString(), null, emptyList())))
            contentType = MediaType.APPLICATION_JSON
            content = """{"groupName": "  $groupName  ", "calendarIds": [${calendarIds.joinToString { "\"${code(PublicIdKind.CALENDAR, it)}\"" }}]}"""
        }.andExpect {
            status { isCreated() }
            jsonPath("$.subscriptionIds.length()") { value(2) }
        }.andReturn().response

        val subscriptionIds = JsonPath.read<List<String>>(response.contentAsString, "$.subscriptionIds").map { pk(PublicIdKind.SUBSCRIPTION, it) }
        em.flush()
        em.clear()

        val saved = subscriptionIds.map { id ->
            checkNotNull(em.find(Subscribe::class.java, id))
        }
        assertEquals(calendarIds, saved.map { it.calendar.id })
        assertTrue(saved.all { it.role == CalendarRole.SUBSCRIBER })
        assertTrue(saved.all { it.group.name == groupName && it.group.user.id == subscriberId })

        val savedGroupIds = saved.map { it.group.id }.distinct()
        assertEquals(1, savedGroupIds.size)
        if (existingGroupId != null) {
            assertEquals(existingGroupId, savedGroupIds.single())
        }
    }

    @Test
    fun `공유 페이지에 연결되지 않은 캘린더가 하나라도 있으면 일괄 구독을 거절한다`() {
        val owner = persist(User.signUp("owner@mail.com", "{bcrypt}hash", "공유자"))
        val subscriber = persist(User.signUp("subscriber@mail.com", "{bcrypt}hash", "구독자"))
        val subscriberId = checkNotNull(subscriber.id)

        val sharedCalendarId = createOwnedCalendar(owner, "야구")
        val unsharedCalendarId = createOwnedCalendar(owner, "축구")
        val shareResponse = postShare(owner, listOf(sharedCalendarId))
            .andExpect { status { isCreated() } }
            .andReturn().response
        val shareCode = JsonPath.read<String>(shareResponse.contentAsString, "$.shareId")

        mockMvc.post("/api/v1/shares/{shareId}/subscriptions", shareCode) {
            with(authentication(UsernamePasswordAuthenticationToken(subscriberId.toString(), null, emptyList())))
            contentType = MediaType.APPLICATION_JSON
            content = """
            {"groupName": "운동", "calendarIds": ["${code(PublicIdKind.CALENDAR, sharedCalendarId)}", "${code(PublicIdKind.CALENDAR, unsharedCalendarId)}"]}
        """.trimIndent()
        }.andExpect {
            status { isNotFound() }
            jsonPath("$.code") { value("PUBLIC_SHARE_CALENDAR_NOT_FOUND") }
        }

        assertTrue(calendarGroupRepository.findAllByUserIdOrdered(subscriberId).isEmpty())
        assertTrue(subscribeRepository.findAllWithCalendarByUserId(subscriberId).isEmpty())
    }

    @Test
    fun `다른 사용자의 공개 공유 항목을 조회하면 캘린더를 표시 순서대로 반환한다`() {
        val owner = persist(User.signUp("owner@mail.com", "{bcrypt}hash", "공유자"))
        val reader = persist(User.signUp("reader@mail.com", "{bcrypt}hash", "조회자"))
        val firstId = createOwnedCalendar(owner, "야구")
        val secondId = createOwnedCalendar(owner, "축구")

        val response = postShare(owner, listOf(secondId, firstId))
            .andExpect { status { isCreated() } }
            .andReturn().response
        val shareId = readInternalShareId(response.contentAsString)

        em.flush()
        em.clear()

        getShareDetail(reader, shareId).andExpect {
            status { isOk() }
            jsonPath("$.shareId") { value(publicIds.encode(PublicIdKind.SHARE, shareId)) }
            jsonPath("$.title") { value("동아리 공지") }
            jsonPath("$.calendars.length()") { value(2) }
            jsonPath("$.calendars[0].calendarId") { value(code(PublicIdKind.CALENDAR, secondId)) }
            jsonPath("$.calendars[0].name") { value("축구") }
            jsonPath("$.calendars[1].calendarId") { value(code(PublicIdKind.CALENDAR, firstId)) }
            jsonPath("$.calendars[1].name") { value("야구") }
            jsonPath("$.imageUrl") { value(null) }
        }
    }

    @Test
    fun `비공개 공유 항목을 조회하면 404를 반환한다`() {
        val owner = persist(User.signUp("owner@mail.com", "{bcrypt}hash", "공유자"))
        val calendarId = createOwnedCalendar(owner, "비공개 캘린더")
        val response = postShare(owner, listOf(calendarId), isPublic = false)
            .andExpect { status { isCreated() } }
            .andReturn().response
        val shareId = readInternalShareId(response.contentAsString)

        getShareDetail(owner, shareId).andExpect {
            status { isNotFound() }
            jsonPath("$.code") { value("SHARE_NOT_FOUND") }
        }
    }

    @Test
    fun `존재하지 않는 공유 항목을 조회하면 404를 반환한다`() {
        val reader = persist(User.signUp("reader@mail.com", "{bcrypt}hash", "조회자"))

        getShareDetail(reader, Long.MAX_VALUE).andExpect {
            status { isNotFound() }
            jsonPath("$.code") { value("SHARE_NOT_FOUND") }
        }
    }

    private fun readInternalShareId(responseBody: String): Long {
        val shareCode = JsonPath.read<String>(responseBody, "$.shareId")
        return checkNotNull(publicIds.decode(PublicIdKind.SHARE, shareCode))
    }

    private fun anyMultipartFile(): MultipartFile =
        Mockito.any(MultipartFile::class.java) ?: MockMultipartFile("image", byteArrayOf())

    private fun runAfterCommitCallbacksSince(previousCount: Int) {
        TransactionSynchronizationManager.getSynchronizations()
            .drop(previousCount)
            .forEach { it.afterCommit() }
    }

    // user가 null이면 로그인하지 않은 요청
    private fun getShareDetail(user: User?, shareId: Long) =
        mockMvc.get("/api/v1/shares/{shareId}", publicIds.encode(PublicIdKind.SHARE, shareId)) {
            if (user != null) {
                with(authentication(
                    UsernamePasswordAuthenticationToken(checkNotNull(user.id).toString(), null, emptyList()),
                ))
            }
        }

    @Test
    fun `로그인하지 않아도 공개 공유 목록과 상세를 조회한다`() {
        val owner = persist(User.signUp("owner@mail.com", "{bcrypt}hash", "공유자"))
        val calendarId = createOwnedCalendar(owner, "야구")
        val response = postShare(owner, listOf(calendarId))
            .andExpect { status { isCreated() } }
            .andReturn().response
        val shareId = readInternalShareId(response.contentAsString)
        persistShareWithCalendar(owner, "비공개 일정", isPublic = false)

        getShareList(null).andExpect {
            status { isOk() }
            jsonPath("$.content.length()") { value(1) }
            jsonPath("$.content[0].title") { value("동아리 공지") }
        }
        getShareDetail(null, shareId).andExpect {
            status { isOk() }
            jsonPath("$.calendars[0].calendarId") { value(code(PublicIdKind.CALENDAR, calendarId)) }
        }
    }

    @Test
    fun `마지막 캘린더를 삭제하면 공유가 비공개로 바뀌고 다시 공개하려면 공개 설정을 켜야 한다`() {
        val owner = persist(User.signUp("owner-empty-share@mail.com", "{bcrypt}hash", "공유자"))
        val reader = persist(User.signUp("reader-empty-share@mail.com", "{bcrypt}hash", "조회자"))
        val firstCalendarId = createOwnedCalendar(owner, "야구")
        val lastCalendarId = createOwnedCalendar(owner, "연습 일정")
        val response = postShare(owner, listOf(firstCalendarId, lastCalendarId), tagsJson = """["야구"]""")
            .andExpect { status { isCreated() } }
            .andReturn().response
        val shareId = readInternalShareId(response.contentAsString)
        val shareCode = publicIds.encode(PublicIdKind.SHARE, shareId)
        val ownerLogin = authentication(
            UsernamePasswordAuthenticationToken(checkNotNull(owner.id).toString(), null, emptyList()),
        )

        fun deleteCalendar(calendarId: Long) {
            mockMvc.delete("/api/v1/calendars/{calendarId}", code(PublicIdKind.CALENDAR, calendarId)) {
                with(ownerLogin)
            }.andExpect { status { isNoContent() } }
            em.flush()
            em.clear()
        }

        deleteCalendar(firstCalendarId)

        getShareList(null, keyword = "동아리", tag = "야구").andExpect {
            status { isOk() }
            jsonPath("$.content.length()") { value(1) }
            jsonPath("$.content[0].shareId") { value(shareCode) }
        }
        getShareDetail(null, shareId).andExpect {
            status { isOk() }
            jsonPath("$.calendars.length()") { value(1) }
            jsonPath("$.calendars[0].calendarId") { value(code(PublicIdKind.CALENDAR, lastCalendarId)) }
        }
        getTagSuggestions(reader, "야구").andExpect {
            status { isOk() }
            jsonPath("$[0]") { value("야구") }
        }

        deleteCalendar(lastCalendarId)
        assertEquals(false, em.find(ShareInfo::class.java, shareId).isPublic)

        getShareList(null).andExpect {
            status { isOk() }
            jsonPath("$.content.length()") { value(0) }
        }
        getShareList(reader, keyword = "동아리", tag = "야구").andExpect {
            status { isOk() }
            jsonPath("$.content.length()") { value(0) }
        }
        getShareDetail(null, shareId).andExpect {
            status { isNotFound() }
            jsonPath("$.code") { value("SHARE_NOT_FOUND") }
        }
        getTagSuggestions(reader, "야구").andExpect {
            status { isOk() }
            jsonPath("$.length()") { value(0) }
        }
        getTagSuggestions(owner, "야구").andExpect {
            status { isOk() }
            jsonPath("$[0]") { value("야구") }
        }
        mockMvc.get("/api/v1/shares/mine") {
            with(ownerLogin)
        }.andExpect {
            status { isOk() }
            jsonPath("$.length()") { value(1) }
            jsonPath("$[0].shareId") { value(shareCode) }
            jsonPath("$[0].isPublic") { value(false) }
            jsonPath("$[0].calendars.length()") { value(0) }
            jsonPath("$[0].tags[0]") { value("야구") }
        }

        mockMvc.patch("/api/v1/shares/{shareId}", shareCode) {
            with(ownerLogin)
            contentType = MediaType.APPLICATION_JSON
            content = """{"title":"동아리 공지","isPublic":true}"""
        }.andExpect {
            status { isBadRequest() }
            jsonPath("$.code") { value("INVALID_INPUT") }
        }

        val replacementCalendarId = createOwnedCalendar(owner, "새 야구 일정")
        mockMvc.patch("/api/v1/shares/{shareId}", shareCode) {
            with(ownerLogin)
            contentType = MediaType.APPLICATION_JSON
            content = """{"title":"동아리 공지","isPublic":false,"calendarIds": ["${code(PublicIdKind.CALENDAR, replacementCalendarId)}"]}"""
        }.andExpect { status { isNoContent() } }

        getShareList(null, keyword = "동아리", tag = "야구").andExpect {
            status { isOk() }
            jsonPath("$.content.length()") { value(0) }
        }
        getShareDetail(null, shareId).andExpect {
            status { isNotFound() }
            jsonPath("$.code") { value("SHARE_NOT_FOUND") }
        }

        mockMvc.patch("/api/v1/shares/{shareId}", shareCode) {
            with(ownerLogin)
            contentType = MediaType.APPLICATION_JSON
            content = """{"title":"동아리 공지","isPublic":true}"""
        }.andExpect { status { isNoContent() } }

        getShareList(null, keyword = "동아리", tag = "야구").andExpect {
            status { isOk() }
            jsonPath("$.content.length()") { value(1) }
            jsonPath("$.content[0].shareId") { value(shareCode) }
        }
        getShareDetail(null, shareId).andExpect {
            status { isOk() }
            jsonPath("$.calendars.length()") { value(1) }
            jsonPath("$.calendars[0].calendarId") { value(code(PublicIdKind.CALENDAR, replacementCalendarId)) }
        }
    }

    @Test
    fun `태그 추천은 로그인해야 조회할 수 있다`() {
        mockMvc.get("/api/v1/shares/tags").andExpect {
            status { isUnauthorized() }
            jsonPath("$.code") { value("UNAUTHORIZED") }
        }
    }

    @Test
    fun `태그 추천은 공개 공유와 내 비공개 공유에 연결된 태그만 반환한다`() {
        val reader = persist(User.signUp("reader-suggestions@mail.com", "{bcrypt}hash", "조회자"))
        val other = persist(User.signUp("other-suggestions@mail.com", "{bcrypt}hash", "다른 공유자"))
        val myPrivate = persist(ShareInfo.create(reader, "내 비공개 공유", null, null, isPublic = false))
        val otherPublic = persistShareWithCalendar(other, "공개 공유")
        val otherPrivate = persistShareWithCalendar(other, "다른 비공개 공유", isPublic = false)
        persist(ShareTagConnection.create(myPrivate, persist(Tag.create("Sports%_mine"))))
        val publicTag = persist(Tag.create("Sports%_public"))
        persist(ShareTagConnection.create(otherPublic, publicTag))
        persist(ShareTagConnection.create(otherPrivate, publicTag))
        persist(ShareTagConnection.create(otherPrivate, persist(Tag.create("Sports%_private"))))
        persist(ShareTagConnection.create(otherPublic, persist(Tag.create("Sports team"))))
        persist(Tag.create("Sports%_unused"))

        getTagSuggestions(reader, "  sPORTs%_  ").andExpect {
            status { isOk() }
            jsonPath("$.length()") { value(2) }
            jsonPath("$[0]") { value("Sports%_mine") }
            jsonPath("$[1]") { value("Sports%_public") }
        }
        getTagSuggestions(reader, "  ").andExpect {
            status { isOk() }
            jsonPath("$.length()") { value(0) }
        }
    }

    @Test
    fun `태그 추천은 이름순으로 최대 열 개까지 반환한다`() {
        val owner = persist(User.signUp("owner-tag-limit@mail.com", "{bcrypt}hash", "공유자"))
        val share = persistShareWithCalendar(owner, "공개 공유")
        (11 downTo 1).forEach { index ->
            val tag = persist(Tag.create("number-${index.toString().padStart(2, '0')}"))
            persist(ShareTagConnection.create(share, tag))
        }

        getTagSuggestions(owner, "number-").andExpect {
            status { isOk() }
            jsonPath("$.length()") { value(10) }
            jsonPath("$[0]") { value("number-01") }
            jsonPath("$[9]") { value("number-10") }
        }
    }

    private fun getTagSuggestions(user: User, keyword: String) =
        mockMvc.get("/api/v1/shares/tags") {
            with(authentication(
                UsernamePasswordAuthenticationToken(checkNotNull(user.id).toString(), null, emptyList()),
            ))
            param("keyword", keyword)
        }

    @Test
    fun `로그인하지 않으면 비공개 공유 상세는 404를 반환한다`() {
        val owner = persist(User.signUp("owner@mail.com", "{bcrypt}hash", "공유자"))
        val calendarId = createOwnedCalendar(owner, "비공개 캘린더")
        val response = postShare(owner, listOf(calendarId), isPublic = false)
            .andExpect { status { isCreated() } }
            .andReturn().response
        val shareId = readInternalShareId(response.contentAsString)

        getShareDetail(null, shareId).andExpect {
            status { isNotFound() }
            jsonPath("$.code") { value("SHARE_NOT_FOUND") }
        }
    }

    @Test
    fun `로그인하지 않으면 공유를 만들거나 구독할 수 없다`() {
        val owner = persist(User.signUp("owner@mail.com", "{bcrypt}hash", "공유자"))
        val calendarId = createOwnedCalendar(owner, "야구")
        val response = postShare(owner, listOf(calendarId))
            .andExpect { status { isCreated() } }
            .andReturn().response
        val shareCode = JsonPath.read<String>(response.contentAsString, "$.shareId")

        mockMvc.post("/api/v1/shares") {
            contentType = MediaType.APPLICATION_JSON
            content = """{"title": "동아리 공지", "calendarIds": ["${code(PublicIdKind.CALENDAR, calendarId)}"], "isPublic": true}"""
        }.andExpect {
            status { isUnauthorized() }
            jsonPath("$.code") { value("UNAUTHORIZED") }
        }

        mockMvc.post("/api/v1/shares/{shareId}/subscriptions", shareCode) {
            contentType = MediaType.APPLICATION_JSON
            content = """{"groupName": "운동", "calendarIds": ["${code(PublicIdKind.CALENDAR, calendarId)}"]}"""
        }.andExpect {
            status { isUnauthorized() }
            jsonPath("$.code") { value("UNAUTHORIZED") }
        }
    }

    @Test
    fun `잘못된 공유 코드는 상세 조회와 구독 등록에서 404를 반환한다`() {
        val user = persist(User.signUp("reader@mail.com", "{bcrypt}hash", "조회자"))
        val login = authentication(
            UsernamePasswordAuthenticationToken(checkNotNull(user.id).toString(), null, emptyList()),
        )
        val invalidShareCode = "UUUUUU"

        mockMvc.get("/api/v1/shares/{shareId}", invalidShareCode) {
            with(login)
        }.andExpect {
            status { isNotFound() }
            jsonPath("$.code") { value("SHARE_NOT_FOUND") }
        }

        mockMvc.post("/api/v1/shares/{shareId}/subscriptions", invalidShareCode) {
            with(login)
            contentType = MediaType.APPLICATION_JSON
            content = """{"groupName": "운동", "calendarIds": ["${code(PublicIdKind.CALENDAR, 31)}"]}"""
        }.andExpect {
            status { isNotFound() }
            jsonPath("$.code") { value("PUBLIC_SHARE_CALENDAR_NOT_FOUND") }
        }
    }

    @Test
    fun `공유 탐색은 공개 항목만 최신순으로 반환한다`() {
        val owner = persist(User.signUp("owner@mail.com", "{bcrypt}hash", "공유자"))
        val reader = persist(User.signUp("reader@mail.com", "{bcrypt}hash", "조회자"))
        val recent = persistShareWithCalendar(owner, "최근 공유", "일정 소개")
        val older = persistShareWithCalendar(owner, "이전 공유")
        persistShareWithCalendar(owner, "비공개 공유", isPublic = false)

        em.flush()
        setShareCreatedAt(recent, Instant.parse("2026-11-02T00:00:00Z"))
        setShareCreatedAt(older, Instant.parse("2026-11-01T00:00:00Z"))
        em.clear()

        getShareList(reader).andExpect {
            status { isOk() }
            jsonPath("$.content.length()") { value(2) }
            jsonPath("$.content[0].shareId") { value(publicIds.encode(PublicIdKind.SHARE, checkNotNull(recent.id))) }
            jsonPath("$.content[0].title") { value("최근 공유") }
            jsonPath("$.content[0].content") { value("일정 소개") }
            jsonPath("$.content[0].imageUrl") { value(null) }
            jsonPath("$.content[1].shareId") { value(publicIds.encode(PublicIdKind.SHARE, checkNotNull(older.id))) }
            jsonPath("$.content[1].title") { value("이전 공유") }
        }
    }

    @Test
    fun `공개 공유 항목이 없으면 빈 배열을 반환한다`() {
        val reader = persist(User.signUp("reader@mail.com", "{bcrypt}hash", "조회자"))
        persistShareWithCalendar(reader, "내 비공개 공유", isPublic = false)
        persist(ShareInfo.create(reader, "캘린더가 없는 공개 공유", null, null, isPublic = true))

        getShareList(reader).andExpect {
            status { isOk() }
            jsonPath("$.content.length()") { value(0) }
        }
    }

    @Test
    fun `키워드는 공개 공유 항목의 제목과 소개에서 찾는다`() {
        val owner = persist(User.signUp("owner@mail.com", "{bcrypt}hash", "공유자"))
        val reader = persist(User.signUp("reader@mail.com", "{bcrypt}hash", "조회자"))
        persistShareWithCalendar(owner, "MLB 경기 일정")
        persistShareWithCalendar(owner, "이번 주 경기", "다가오는 mlb 일정을 확인해요.")
        persistShareWithCalendar(owner, "MLB 연습 일정", isPublic = false)
        persistShareWithCalendar(owner, "개인 일정", "mlb 관람 준비", isPublic = false)
        persistShareWithCalendar(owner, "축구 일정")

        val response = getShareList(reader, keyword = "  mLb  ")
            .andExpect {
                status { isOk() }
                jsonPath("$.content.length()") { value(2) }
            }
            .andReturn().response

        val titles = JsonPath.read<List<String>>(response.contentAsString, "$.content[*].title")
        assertEquals(setOf("MLB 경기 일정", "이번 주 경기"), titles.toSet())
    }

    @Test
    fun `태그 이름이 일치하는 공개 공유 항목을 한 번만 반환한다`() {
        val owner = persist(User.signUp("owner@mail.com", "{bcrypt}hash", "공유자"))
        val reader = persist(User.signUp("reader@mail.com", "{bcrypt}hash", "조회자"))
        val sports = persist(Tag.create("Sports"))
        val sportsNews = persist(Tag.create("SportsNews"))
        val tagged = persistShareWithCalendar(owner, "경기 일정")
        val other = persistShareWithCalendar(owner, "스포츠 뉴스")
        val privateShare = persistShareWithCalendar(owner, "개인 운동 일정", isPublic = false)
        repeat(2) { persist(ShareTagConnection.create(tagged, sports)) }
        persist(ShareTagConnection.create(other, sportsNews))
        persist(ShareTagConnection.create(privateShare, sports))

        getShareList(reader, tag = "  sports  ").andExpect {
            status { isOk() }
            jsonPath("$.content.length()") { value(1) }
            jsonPath("$.content[0].title") { value("경기 일정") }
        }
    }

    @Test
    fun `키워드와 태그를 함께 보내면 두 조건을 만족하는 항목을 반환한다`() {
        val owner = persist(User.signUp("owner@mail.com", "{bcrypt}hash", "공유자"))
        val reader = persist(User.signUp("reader@mail.com", "{bcrypt}hash", "조회자"))
        val sports = persist(Tag.create("스포츠"))
        val both = persistShareWithCalendar(owner, "야구 경기 일정")
        val tagOnly = persistShareWithCalendar(owner, "농구 일정")
        persistShareWithCalendar(owner, "야구 관람 모임")
        persist(ShareTagConnection.create(both, sports))
        persist(ShareTagConnection.create(tagOnly, sports))

        getShareList(reader, keyword = "야구", tag = "스포츠").andExpect {
            status { isOk() }
            jsonPath("$.content.length()") { value(1) }
            jsonPath("$.content[0].title") { value("야구 경기 일정") }
        }
    }

    @Test
    fun `공백 검색 조건은 생략해 공개 목록을 반환한다`() {
        val reader = persist(User.signUp("reader@mail.com", "{bcrypt}hash", "조회자"))
        persistShareWithCalendar(reader, "공개 일정")
        persistShareWithCalendar(reader, "비공개 일정", isPublic = false)

        getShareList(reader, keyword = "  ", tag = "  ").andExpect {
            status { isOk() }
            jsonPath("$.content.length()") { value(1) }
            jsonPath("$.content[0].title") { value("공개 일정") }
        }
    }

    @Test
    fun `키워드는 공개 공유 항목의 태그 이름 일부에서도 찾는다`() {
        // given
        val owner = persist(User.signUp("owner@mail.com", "{bcrypt}hash", "공유자"))
        val reader = persist(User.signUp("reader@mail.com", "{bcrypt}hash", "조회자"))
        val study = persist(Tag.create("스터디그룹"))
        val tagged = persistShareWithCalendar(owner, "알고리즘 모임", "매주 문제 풀이")
        persistShareWithCalendar(owner, "독서 모임", "한 달에 한 권")
        val privateShare = persistShareWithCalendar(owner, "개인 공부", isPublic = false)
        persist(ShareTagConnection.create(tagged, study))
        persist(ShareTagConnection.create(privateShare, study))

        // when & then
        getShareList(reader, keyword = " 스터디 ").andExpect {
            status { isOk() }
            jsonPath("$.content.length()") { value(1) }
            jsonPath("$.content[0].title") { value("알고리즘 모임") }
        }
    }

    @Test
    fun `키워드가 여러 태그와 맞아도 공개 공유 항목을 한 번만 반환한다`() {
        // given
        val owner = persist(User.signUp("owner@mail.com", "{bcrypt}hash", "공유자"))
        val reader = persist(User.signUp("reader@mail.com", "{bcrypt}hash", "조회자"))
        val share = persistShareWithCalendar(owner, "주말 경기", "응원 일정")
        persist(ShareTagConnection.create(share, persist(Tag.create("야구"))))
        persist(ShareTagConnection.create(share, persist(Tag.create("야구장"))))

        // when & then
        // 결과가 한 페이지보다 적으면 개수 쿼리를 생략하므로 크기 1로 개수 쿼리까지 확인한다
        getShareList(reader, keyword = "야구", size = 1).andExpect {
            status { isOk() }
            jsonPath("$.content.length()") { value(1) }
            jsonPath("$.totalElements") { value(1) }
            jsonPath("$.content[0].title") { value("주말 경기") }
        }
    }

    @Test
    fun `키워드가 제목과 태그에 함께 맞아도 한 번만 반환한다`() {
        // given
        val owner = persist(User.signUp("owner@mail.com", "{bcrypt}hash", "공유자"))
        val reader = persist(User.signUp("reader@mail.com", "{bcrypt}hash", "조회자"))
        val share = persistShareWithCalendar(owner, "야구 일정")
        persist(ShareTagConnection.create(share, persist(Tag.create("야구"))))

        // when & then
        getShareList(reader, keyword = "야구").andExpect {
            status { isOk() }
            jsonPath("$.content.length()") { value(1) }
            jsonPath("$.totalElements") { value(1) }
            jsonPath("$.content[0].title") { value("야구 일정") }
        }
    }

    @Test
    fun `내 공유 검색은 태그 이름 일부에서도 찾는다`() {
        // given
        val owner = persist(User.signUp("owner@mail.com", "{bcrypt}hash", "공유자"))
        val other = persist(User.signUp("other@mail.com", "{bcrypt}hash", "다른 사람"))
        val study = persist(Tag.create("스터디그룹"))
        val myPublic = persistShareWithCalendar(owner, "알고리즘 모임", "매주 문제 풀이")
        val myPrivate = persistShareWithCalendar(owner, "개인 공부", isPublic = false)
        persistShareWithCalendar(owner, "독서 모임", "한 달에 한 권")
        val othersPublic = persistShareWithCalendar(other, "영어 회화 모임")
        persist(ShareTagConnection.create(myPublic, study))
        persist(ShareTagConnection.create(myPrivate, study))
        persist(ShareTagConnection.create(othersPublic, study))

        // when
        val response = mockMvc.get("/api/v1/shares/mine") {
            with(authentication(
                UsernamePasswordAuthenticationToken(checkNotNull(owner.id).toString(), null, emptyList()),
            ))
            param("keyword", "스터디")
        }.andExpect {
            status { isOk() }
            jsonPath("$.length()") { value(2) }
        }.andReturn().response

        // then
        val titles = JsonPath.read<List<String>>(response.contentAsString, "$[*].title")
        assertEquals(setOf("알고리즘 모임", "개인 공부"), titles.toSet())
    }

    // user가 null이면 로그인하지 않은 요청
    private fun getShareList(user: User?, keyword: String? = null, tag: String? = null, size: Int? = null) =
        mockMvc.get("/api/v1/shares") {
            if (user != null) {
                with(authentication(
                    UsernamePasswordAuthenticationToken(checkNotNull(user.id).toString(), null, emptyList()),
                ))
            }
            keyword?.let { param("keyword", it) }
            tag?.let { param("tag", it) }
            size?.let { param("size", it.toString()) }
        }

    private fun setShareCreatedAt(share: ShareInfo, createdAt: Instant) {
        em.createQuery("update ShareInfo s set s.createdAt = :createdAt where s.id = :shareId")
            .setParameter("createdAt", createdAt)
            .setParameter("shareId", checkNotNull(share.id))
            .executeUpdate()
    }
}
