package com.team4.live_calendar.global.publicid

import org.springframework.format.AnnotationFormatterFactory
import org.springframework.format.Parser
import org.springframework.format.Printer
import org.springframework.stereotype.Component

// @PathVariable·@RequestParam의 @PublicId 값을 코드 <-> 숫자 PK로 바꾼다 (@DateTimeFormat과 같은 방식)
// 못 읽는 코드에 예외를 던지지 않는다. 던지면 Spring이 기본 숫자 변환으로 다시 시도해서 숫자 PK가 그대로 통과한다
@Component
class PublicIdFormatterFactory(
    private val publicIds: PublicIds,
) : AnnotationFormatterFactory<PublicId> {

    // Kotlin의 Long은 null이 안 되면 기본형 long, null이 되면 java.lang.Long이라 둘 다 등록한다
    override fun getFieldTypes(): Set<Class<*>> = setOf(Long::class.javaPrimitiveType!!, Long::class.javaObjectType)

    override fun getPrinter(annotation: PublicId, fieldType: Class<*>): Printer<Long> =
        Printer { id, _ -> publicIds.encode(annotation.kind, id) }

    override fun getParser(annotation: PublicId, fieldType: Class<*>): Parser<Long> =
        Parser { code, _ -> publicIds.decodeOrUnknown(annotation.kind, code) }
}
