package com.team4.live_calendar.global.publicid

import org.springframework.boot.context.properties.bind.Binder
import org.springframework.boot.context.properties.source.ConfigurationPropertySources
import org.springframework.boot.env.YamlPropertySourceLoader
import org.springframework.core.io.ClassPathResource

// 테스트에서 숫자 PK를 API가 주고받는 코드로 바꾼다 (경로·본문·jsonPath 검증에 쓴다)
// 앱과 같은 값을 쓰도록 application-test.yaml(알파벳)과 application.yaml(min-length)을 읽는다. 앞에 둔 test가 이긴다
private val testPublicIds: PublicIds by lazy {
    val loader = YamlPropertySourceLoader()
    val sources = loader.load("test", ClassPathResource("application-test.yaml")) +
        loader.load("main", ClassPathResource("application.yaml"))
    val properties = Binder(ConfigurationPropertySources.from(sources))
        .bind("app.sqids", PublicIdProperties::class.java)
        .get()
    PublicIds(properties)
}

fun code(kind: PublicIdKind, id: Long?): String = testPublicIds.encode(kind, requireNotNull(id))

fun pk(kind: PublicIdKind, code: String): Long = requireNotNull(testPublicIds.decode(kind, code))
