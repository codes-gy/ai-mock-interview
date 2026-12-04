package com.mockinterview.common.error

import jakarta.servlet.http.HttpServletRequest
import org.slf4j.LoggerFactory
import org.springframework.http.ProblemDetail
import org.springframework.http.ResponseEntity
import org.springframework.http.converter.HttpMessageNotReadableException
import org.springframework.web.bind.MethodArgumentNotValidException
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice
import org.springframework.web.multipart.MaxUploadSizeExceededException
import org.springframework.web.servlet.resource.NoResourceFoundException
import java.net.URI

@RestControllerAdvice
class GlobalExceptionHandler {

    private val log = LoggerFactory.getLogger(javaClass)

    @ExceptionHandler(BusinessException::class)
    fun handleBusiness(e: BusinessException, request: HttpServletRequest) =
        problem(e.code, e.message, request)

    @ExceptionHandler(MethodArgumentNotValidException::class)
    fun handleValidation(e: MethodArgumentNotValidException, request: HttpServletRequest): ResponseEntity<ProblemDetail> {
        val response = problem(ErrorCode.VALIDATION_FAILED, ErrorCode.VALIDATION_FAILED.title, request)
        response.body?.setProperty(
            "errors",
            e.bindingResult.fieldErrors.map { mapOf("field" to it.field, "message" to (it.defaultMessage ?: "")) },
        )
        return response
    }

    @ExceptionHandler(HttpMessageNotReadableException::class)
    fun handleUnreadable(e: HttpMessageNotReadableException, request: HttpServletRequest) =
        problem(ErrorCode.VALIDATION_FAILED, "요청 본문을 읽을 수 없습니다", request)

    /** 업로드 한도(spring.servlet.multipart.max-file-size)를 넘은 파일. 이력서 크기 규칙(5MB)은 서비스가 따로 검사한다 */
    @ExceptionHandler(MaxUploadSizeExceededException::class)
    fun handleTooLarge(e: MaxUploadSizeExceededException, request: HttpServletRequest) =
        problem(ErrorCode.VALIDATION_FAILED, "파일이 너무 큽니다. PDF는 5MB 이하여야 합니다", request)

    @ExceptionHandler(NoResourceFoundException::class)
    fun handleNotFound(e: NoResourceFoundException, request: HttpServletRequest) =
        problem(ErrorCode.NOT_FOUND, ErrorCode.NOT_FOUND.title, request)

    @ExceptionHandler(Exception::class)
    fun handleUnexpected(e: Exception, request: HttpServletRequest): ResponseEntity<ProblemDetail> {
        log.error("처리하지 못한 예외: {} {}", request.method, request.requestURI, e)
        return problem(ErrorCode.INTERNAL_ERROR, ErrorCode.INTERNAL_ERROR.title, request)
    }

    companion object {
        fun problemDetail(code: ErrorCode, detail: String, instance: String): ProblemDetail =
            ProblemDetail.forStatusAndDetail(code.status, detail).apply {
                type = URI.create(code.type)
                title = code.title
                this.instance = URI.create(instance)
                setProperty("code", code.name)
            }

        private fun problem(code: ErrorCode, detail: String, request: HttpServletRequest) =
            ResponseEntity.status(code.status).body(problemDetail(code, detail, request.requestURI))
    }
}
