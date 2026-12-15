package com.example.oauth2prac.global.common;

import lombok.extern.slf4j.Slf4j;
import io.github.resilience4j.bulkhead.BulkheadFullException;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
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

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ErrorResponse> handleException(Exception ex) {
        ErrorResponse response = new ErrorResponse(HttpStatus.INTERNAL_SERVER_ERROR, "An unexpected error occurred: " + ex.getMessage());
        return new ResponseEntity<>(response, HttpStatus.INTERNAL_SERVER_ERROR);
    }
}
