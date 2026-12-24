package com.example.oauth2prac.global.common;

import lombok.extern.slf4j.Slf4j;
import io.github.resilience4j.bulkhead.BulkheadFullException;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.reactive.function.client.WebClientResponseException;

@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {

    @ExceptionHandler(WebClientResponseException.class)
    public ResponseEntity<ErrorResponse> handleWebClientResponseException(WebClientResponseException ex) {
        // 로그에는 전체 응답을 기록하되, 클라이언트에는 일반적인 메시지만 전달
        log.error("FastAPI server error: {}", ex.getResponseBodyAsString(), ex);
        ErrorResponse response = new ErrorResponse(HttpStatus.valueOf(ex.getStatusCode().value()), "외부 서비스 처리 중 오류가 발생했습니다.");
        return new ResponseEntity<>(response, HttpStatus.valueOf(ex.getStatusCode().value()));
    }

    // 유효하지 않거나 DB 에 없는 refresh 토큰 → 클라이언트가 다시 로그인해야 하는 상황
    @ExceptionHandler(io.jsonwebtoken.JwtException.class)
    public ResponseEntity<ErrorResponse> handleJwtException(io.jsonwebtoken.JwtException ex) {
        ErrorResponse response = new ErrorResponse(HttpStatus.UNAUTHORIZED, "토큰이 유효하지 않습니다. 다시 로그인해 주세요.");
        return new ResponseEntity<>(response, HttpStatus.UNAUTHORIZED);
    }

    // 하류 보호 장치(서킷 브레이커/벌크헤드)의 거절 → "잠시 후 다시" (503 + Retry-After)
    @ExceptionHandler({CallNotPermittedException.class, BulkheadFullException.class})
    public ResponseEntity<ErrorResponse> handleDownstreamProtection(RuntimeException ex) {
        log.warn("하류 보호로 요청 거절: {}", ex.getMessage());
        ErrorResponse response = new ErrorResponse(HttpStatus.SERVICE_UNAVAILABLE,
                "요청이 많거나 분석 서버가 일시적으로 불안정합니다. 잠시 후 다시 시도해 주세요.");
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .header(HttpHeaders.RETRY_AFTER, "10")
                .body(response);
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ErrorResponse> handleIllegalArgumentException(IllegalArgumentException ex) {
        ErrorResponse response = new ErrorResponse(HttpStatus.BAD_REQUEST, ex.getMessage());
        return new ResponseEntity<>(response, HttpStatus.BAD_REQUEST);
    }

    @ExceptionHandler(org.springframework.web.servlet.resource.NoResourceFoundException.class)
    public ResponseEntity<ErrorResponse> handleNotFound(org.springframework.web.servlet.resource.NoResourceFoundException ex) {
        return new ResponseEntity<>(new ErrorResponse(HttpStatus.NOT_FOUND, "Not Found"), HttpStatus.NOT_FOUND);
    }

    // 요청 자체가 잘못된 경우(잘못된 형식, 누락된 값, 너무 큰 파일 등)는 서버 오류(500)가 아니라 4xx 로 알린다.
    // 스프링이 만든 메시지에는 클래스 이름 같은 내부 정보가 있어 그대로 내보내지 않는다.
    @ExceptionHandler({MethodArgumentTypeMismatchException.class, HttpMessageNotReadableException.class})
    public ResponseEntity<ErrorResponse> handleBadRequest(Exception ex) {
        return badRequest(HttpStatus.BAD_REQUEST);
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<ErrorResponse> handleTooLarge(MaxUploadSizeExceededException ex) {
        return new ResponseEntity<>(new ErrorResponse(HttpStatus.PAYLOAD_TOO_LARGE, "파일은 10MB까지 올릴 수 있습니다."),
                HttpStatus.PAYLOAD_TOO_LARGE);
    }

    private ResponseEntity<ErrorResponse> badRequest(HttpStatus status) {
        return new ResponseEntity<>(new ErrorResponse(status, "잘못된 요청입니다."), status);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ErrorResponse> handleException(Exception ex) {
        // 스프링 MVC 의 4xx 예외(필수 값 누락, 지원하지 않는 메서드 등)는 자기 상태 코드를 알고 있다
        if (ex instanceof org.springframework.web.ErrorResponse known && known.getStatusCode().is4xxClientError()) {
            return badRequest(HttpStatus.valueOf(known.getStatusCode().value()));
        }
        // 자세한 원인은 서버 로그에만 남긴다
        log.error("처리하지 못한 오류", ex);
        ErrorResponse response = new ErrorResponse(HttpStatus.INTERNAL_SERVER_ERROR, "서버에서 오류가 발생했습니다. 잠시 후 다시 시도해 주세요.");
        return new ResponseEntity<>(response, HttpStatus.INTERNAL_SERVER_ERROR);
    }
}
