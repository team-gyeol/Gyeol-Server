package com.example.oauth2prac.domain.segmentedImage;

/**
 * ML 서버가 응답은 했지만 형식이 깨진 경우. 같은 요청을 다시 보내도 결과가 같으므로 재시도하지 않는다.
 * <p>
 * IllegalStateException 을 상속해 동기 API 의 기존 처리(5xx + 원본 정리)는 그대로 유지된다.
 */
public class InvalidMlResponseException extends IllegalStateException {
    public InvalidMlResponseException(String message, Throwable cause) {
        super(message, cause);
    }
}
