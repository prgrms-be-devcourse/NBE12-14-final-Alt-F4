package com.team4.live_calendar.global.publicid

import org.springframework.stereotype.Component
import tools.jackson.core.JsonGenerator
import tools.jackson.core.JsonParser
import tools.jackson.core.JsonToken
import tools.jackson.core.Version
import tools.jackson.databind.DeserializationContext
import tools.jackson.databind.JacksonModule
import tools.jackson.databind.SerializationContext
import tools.jackson.databind.ValueDeserializer
import tools.jackson.databind.ValueSerializer
import tools.jackson.databind.cfg.MapperConfig
import tools.jackson.databind.introspect.Annotated
import tools.jackson.databind.introspect.NopAnnotationIntrospector

// JSON의 @PublicId 필드를 코드 <-> 숫자 PK로 바꾼다. Long 필드는 값 자체를, List<Long> 필드는 원소를 바꾼다
// Spring Boot가 JacksonModule 빈을 앱의 JsonMapper에 등록한다 (HTTP 응답, SSE, STOMP, 멱등성 저장 응답이 모두 같은 JsonMapper다)
// 못 읽는 코드는 경로 값과 똑같이 PublicIds.UNKNOWN으로 바꾼다
@Component
class PublicIdJacksonModule(
    private val publicIds: PublicIds,
) : JacksonModule() {

    override fun getModuleName(): String = "PublicIdModule"

    override fun version(): Version = Version.unknownVersion()

    override fun setupModule(context: SetupContext) {
        context.insertAnnotationIntrospector(Introspector())
    }

    private inner class Introspector : NopAnnotationIntrospector() {

        override fun findSerializer(config: MapperConfig<*>, annotated: Annotated): Any? =
            kindOf(annotated)?.takeUnless { isCollection(annotated) }?.let(::Serializer)

        override fun findContentSerializer(config: MapperConfig<*>, annotated: Annotated): Any? =
            kindOf(annotated)?.takeIf { isCollection(annotated) }?.let(::Serializer)

        override fun findDeserializer(config: MapperConfig<*>, annotated: Annotated): Any? =
            kindOf(annotated)?.takeUnless { isCollection(annotated) }?.let(::Deserializer)

        override fun findContentDeserializer(config: MapperConfig<*>, annotated: Annotated): Any? =
            kindOf(annotated)?.takeIf { isCollection(annotated) }?.let(::Deserializer)

        private fun kindOf(annotated: Annotated): PublicIdKind? = annotated.getAnnotation(PublicId::class.java)?.kind

        private fun isCollection(annotated: Annotated): Boolean = Collection::class.java.isAssignableFrom(annotated.rawType)
    }

    private inner class Serializer(private val kind: PublicIdKind) : ValueSerializer<Long>() {
        override fun serialize(value: Long, gen: JsonGenerator, ctxt: SerializationContext) {
            gen.writeString(publicIds.encode(kind, value))
        }
    }

    private inner class Deserializer(private val kind: PublicIdKind) : ValueDeserializer<Long>() {
        // 숫자를 그대로 보내도 받지 않는다 (숫자 PK로 조회하는 길을 막는다)
        override fun deserialize(p: JsonParser, ctxt: DeserializationContext): Long {
            if (p.currentToken() != JsonToken.VALUE_STRING) {
                return ctxt.handleUnexpectedToken(Long::class.java, p) as Long
            }
            return publicIds.decodeOrUnknown(kind, p.string)
        }
    }
}
