package com.team4.live_calendar.global.exception

import org.slf4j.LoggerFactory
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.dao.OptimisticLockingFailureException
import org.springframework.dao.PessimisticLockingFailureException
import org.springframework.data.core.PropertyReferenceException
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatusCode
import org.springframework.http.ProblemDetail
import org.springframework.http.ResponseEntity
import org.springframework.security.access.AccessDeniedException
import org.springframework.security.core.AuthenticationException
import org.springframework.web.bind.MethodArgumentNotValidException
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice
import org.springframework.web.context.request.WebRequest
import org.springframework.web.multipart.MaxUploadSizeExceededException
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler
import java.sql.SQLException

@RestControllerAdvice
class GlobalExceptionHandler : ResponseEntityExceptionHandler() {

    private val log = LoggerFactory.getLogger(javaClass)

    @ExceptionHandler(BusinessException::class)
    fun handleBusinessException(e: BusinessException): ResponseEntity<ProblemDetail> {
        log.debug("Business exception: {}", e.errorCode, e)
        return toResponse(e.errorCode, e.message)
    }

    // Security 필터의 인증 실패(토큰 없음·만료·위조)도 EntryPoint를 거쳐 여기로 와서 같은 형식으로 응답한다
    @ExceptionHandler(AuthenticationException::class)
    fun handleAuthentication(e: AuthenticationException): ResponseEntity<ProblemDetail> {
        log.debug("Authentication failed: {}", e.message)
        return toResponse(ErrorCode.UNAUTHORIZED)
    }

    // 이 핸들러가 없으면 AccessDeniedException이 맨 아래 Exception 처리로 가서 500이 된다
    @ExceptionHandler(AccessDeniedException::class)
    fun handleAccessDenied(e: AccessDeniedException): ResponseEntity<ProblemDetail> {
        log.debug("Access denied: {}", e.message)
        return toResponse(ErrorCode.FORBIDDEN)
    }

    override fun handleMethodArgumentNotValid(
        ex: MethodArgumentNotValidException,
        headers: HttpHeaders,
        status: HttpStatusCode,
        request: WebRequest,
    ): ResponseEntity<Any>? {
        val problem = problemOf(ErrorCode.INVALID_INPUT).apply {
            setProperty(
                "errors",
                ex.bindingResult.fieldErrors.map {
                    mapOf("field" to it.field, "reason" to (it.defaultMessage ?: ""))
                },
            )
        }
        return ResponseEntity.status(problem.status).body(problem)
    }

    override fun handleMaxUploadSizeExceededException(
        ex: MaxUploadSizeExceededException,
        headers: HttpHeaders,
        status: HttpStatusCode,
        request: WebRequest,
    ): ResponseEntity<Any>? =
        handleExceptionInternal(ex, problemOf(ErrorCode.INVALID_INPUT), headers, ErrorCode.INVALID_INPUT.status, request)

    // MySQL 데드락(1213)·잠금 대기 초과(1205)는 CannotAcquireLockException(이 예외의 하위)으로 온다. 500 대신 409로 다시 시도하게 한다
    // 다른 버그를 가리지 않도록 ConcurrencyFailureException 전체가 아니라 비관적 잠금 실패만 잡는다
    @ExceptionHandler(PessimisticLockingFailureException::class)
    fun handlePessimisticLockingFailure(e: PessimisticLockingFailureException): ResponseEntity<ProblemDetail> {
        log.warn("Lock conflict ({}): {}", e.javaClass.simpleName, e.message)
        return toResponse(ErrorCode.CONCURRENT_UPDATE_CONFLICT)
    }

    // 삭제와 저장이 겹쳐 FK 검사에 걸리면(MySQL 1451 부모 삭제, 1452 자식 저장) 500 대신 409로 다시 시도하게 한다
    // 다시 보내면 원래 규칙대로 처리된다 (지워진 카테고리면 400, 캘린더가 들어간 그룹이면 409 GROUP_NOT_EMPTY 등)
    // 유니크 위반 등 나머지는 서비스가 따로 잡거나 진짜 버그라 지금처럼 500이다
    // 진짜 버그의 FK 오류도 409로 보이므로 오류 번호·FK 이름(메시지)과 스택 트레이스를 warn으로 남긴다
    // 원인 사슬의 SQLException을 모두 본다 (배치를 켜면 BatchUpdateException이 겉에 올 수 있다)
    @ExceptionHandler(DataIntegrityViolationException::class)
    fun handleDataIntegrityViolation(e: DataIntegrityViolationException): ResponseEntity<ProblemDetail> {
        val foreignKeyError = generateSequence<Throwable>(e) { it.cause }
            .filterIsInstance<SQLException>()
            .firstOrNull { it.errorCode == 1451 || it.errorCode == 1452 }
            ?: return handleUnexpected(e)
        log.warn("Foreign key conflict ({}): {}", foreignKeyError.errorCode, foreignKeyError.message, e)
        return toResponse(ErrorCode.CONCURRENT_UPDATE_CONFLICT)
    }

    // 고치려고 읽은 줄을 그사이 다른 요청이 지우고 커밋하면, 커밋할 때 UPDATE가 0줄이라 이 예외가 난다 (카테고리·캘린더·그룹 수정 대 삭제)
    // 500 대신 409로 다시 시도하게 한다. 다시 보내면 원래 규칙대로 404 (CATEGORY_NOT_FOUND 등)
    // JPA @Version을 쓰는 엔티티는 없다 (일정 version은 서비스가 직접 비교해 EVENT_VERSION_CONFLICT). 진짜 버그도 409로 보이므로 스택 트레이스를 warn으로 남긴다
    @ExceptionHandler(OptimisticLockingFailureException::class)
    fun handleOptimisticLockingFailure(e: OptimisticLockingFailureException): ResponseEntity<ProblemDetail> {
        log.warn("Row changed or deleted by another request: {}", e.message, e)
        return toResponse(ErrorCode.CONCURRENT_UPDATE_CONFLICT)
    }

    // 없는 속성으로 정렬하면(?sort=nope) 500 대신 400. 예외 문구에 속성 이름이 들어 있어 기본 문구로 답한다
    @ExceptionHandler(PropertyReferenceException::class)
    fun handlePropertyReference(e: PropertyReferenceException): ResponseEntity<ProblemDetail> {
        log.debug("Invalid property reference: {}", e.message)
        return toResponse(ErrorCode.INVALID_INPUT)
    }

    @ExceptionHandler(Exception::class)
    fun handleUnexpected(e: Exception): ResponseEntity<ProblemDetail> {
        log.error("Unhandled exception", e)
        return toResponse(ErrorCode.INTERNAL_SERVER_ERROR)
    }

    private fun toResponse(code: ErrorCode, detail: String = code.message) =
        ResponseEntity.status(code.status).body(problemOf(code, detail))

    private fun problemOf(code: ErrorCode, detail: String = code.message): ProblemDetail =
        ProblemDetail.forStatusAndDetail(code.status, detail).apply {
            title = code.status.reasonPhrase
            setProperty("code", code.name)
        }
}
