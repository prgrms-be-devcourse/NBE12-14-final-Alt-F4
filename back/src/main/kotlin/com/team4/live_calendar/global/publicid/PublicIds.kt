package com.team4.live_calendar.global.publicid

import org.springframework.stereotype.Component

// 종류별 인코더. HTTP 요청·응답은 @PublicId가 바꾸고, 여기는 STOMP 주소처럼 그 밖에서 쓴다
@Component
class PublicIds(properties: PublicIdProperties) {

    private val codecs: Map<PublicIdKind, PublicIdCodec>

    init {
        // 알파벳이 빠진 채로 뜨면 그 종류의 코드를 못 만든다. 시작할 때 바로 실패시킨다
        val missing = PublicIdKind.entries.filter { it !in properties.alphabets }
        require(missing.isEmpty()) { "공개 ID 알파벳이 없습니다: $missing" }
        // 같은 알파벳이면 종류가 달라도 같은 코드가 나와서, 다른 종류의 코드를 넣어도 읽힌다
        require(properties.alphabets.values.toSet().size == properties.alphabets.size) {
            "공개 ID 알파벳은 종류마다 달라야 합니다."
        }
        codecs = properties.alphabets.mapValues { (_, alphabet) -> PublicIdCodec(alphabet, properties.minLength) }
    }

    // 종류별 인코더를 직접 쓰는 기존 코드용 (조율방·회원·공유)
    val room: PublicIdCodec get() = codec(PublicIdKind.ROOM)
    val user: PublicIdCodec get() = codec(PublicIdKind.USER)
    val share: PublicIdCodec get() = codec(PublicIdKind.SHARE)

    fun encode(kind: PublicIdKind, id: Long): String = codec(kind).encode(id)

    // 못 읽는 코드는 null
    fun decode(kind: PublicIdKind, code: String): Long? = codec(kind).decode(code)

    // 못 읽는 코드는 어느 행과도 맞지 않는 UNKNOWN으로 바꾼다
    // 그래서 없는 리소스와 같은 길(그 API의 404 등)을 타고, 코드가 맞는지 따로 알려주지 않는다
    fun decodeOrUnknown(kind: PublicIdKind, code: String): Long = decode(kind, code) ?: UNKNOWN

    private fun codec(kind: PublicIdKind): PublicIdCodec = requireNotNull(codecs[kind])

    companion object {
        // AUTO_INCREMENT는 1부터라 PK가 0인 행은 없다
        const val UNKNOWN = 0L
    }
}
