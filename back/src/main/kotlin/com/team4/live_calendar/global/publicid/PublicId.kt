package com.team4.live_calendar.global.publicid

// 숫자 PK를 밖에서는 코드로 주고받는다. 컨트롤러 파라미터와 DTO 필드에 붙인다
// 경로·쿼리 값은 PublicIdFormatterFactory, JSON 값은 PublicIdJacksonModule이 바꾼다 (List<Long>도 된다)
// 서비스와 리포지토리는 숫자 PK를 그대로 쓴다
@Target(AnnotationTarget.VALUE_PARAMETER, AnnotationTarget.FIELD)
@Retention(AnnotationRetention.RUNTIME)
annotation class PublicId(val kind: PublicIdKind)
