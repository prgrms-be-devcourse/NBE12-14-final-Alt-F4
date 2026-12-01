package com.team4.live_calendar.domain.user.dto

import jakarta.validation.Constraint
import jakarta.validation.Payload
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size
import kotlin.reflect.KClass

// 닉네임 규칙 한 곳. 가입과 닉네임 변경이 같이 쓴다
// 화면과 검색에서 "닉네임#태그"로 쓰므로 한글(완성형)·영문·숫자만 허용한다 (#, 공백, 특수문자, 이모지 금지)
@Target(AnnotationTarget.FIELD)
@Retention(AnnotationRetention.RUNTIME)
@Constraint(validatedBy = [])
@NotBlank
@Size(min = 2, max = 20)
@Pattern(regexp = "^[가-힣A-Za-z0-9]+$", message = "닉네임은 한글, 영문, 숫자만 쓸 수 있습니다.")
annotation class Nickname(
    val message: String = "닉네임이 올바르지 않습니다.",
    val groups: Array<KClass<*>> = [],
    val payload: Array<KClass<out Payload>> = [],
)
