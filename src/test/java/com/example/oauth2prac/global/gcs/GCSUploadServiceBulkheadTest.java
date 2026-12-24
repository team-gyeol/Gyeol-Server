package com.example.oauth2prac.global.gcs;

import com.google.cloud.storage.BlobInfo;
import com.google.cloud.storage.Storage;
import io.github.resilience4j.bulkhead.Bulkhead;
import io.github.resilience4j.bulkhead.BulkheadConfig;
import io.github.resilience4j.bulkhead.BulkheadFullException;
import io.github.resilience4j.bulkhead.BulkheadRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * GCS 업로드 벌크헤드 단위 테스트 (스프링 없이).
 * 동시 업로드 상한 1, 대기 0 으로 두고 "자리가 없으면 Storage 를 호출하지 않고 거절" 을 확인한다.
 */
class GCSUploadServiceBulkheadTest {

    private Storage storage;
    private Bulkhead bulkhead;
    private GCSUploadService service;

    private final MockMultipartFile image =
            new MockMultipartFile("image", "drone.jpg", "image/jpeg", new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 1, 2, 3});

    @BeforeEach
    void setUp() {
        storage = mock(Storage.class);
        BulkheadRegistry registry = BulkheadRegistry.of(BulkheadConfig.custom()
                .maxConcurrentCalls(1)
                .maxWaitDuration(Duration.ZERO)
                .build());
        bulkhead = registry.bulkhead("gcs");
        service = new GCSUploadService(storage, new SimpleMeterRegistry(), registry);
        ReflectionTestUtils.setField(service, "bucketName", "test-bucket");
    }

    @Test
    @DisplayName("자리가 있으면 업로드하고, 끝나면 자리를 반납한다")
    void uploadReleasesPermit() throws Exception {
        String url = service.upload(image);

        assertThat(url).startsWith("https://storage.googleapis.com/test-bucket/originalImage/");
        verify(storage).create(any(BlobInfo.class), any(byte[].class));
        assertThat(bulkhead.getMetrics().getAvailableConcurrentCalls()).isEqualTo(1);
    }

    @Test
    @DisplayName("업로드가 실패해도 자리는 반납된다 (반납 누락 시 상한이 영구히 줄어든다)")
    void failedUploadReleasesPermit() {
        when(storage.create(any(BlobInfo.class), any(byte[].class)))
                .thenThrow(new RuntimeException("GCS down"));

        assertThatThrownBy(() -> service.upload(image)).hasMessage("GCS down");
        assertThat(bulkhead.getMetrics().getAvailableConcurrentCalls()).isEqualTo(1);
    }

    @Test
    @DisplayName("자리가 없으면 GCS 를 호출하지 않고 BulkheadFullException 으로 거절한다")
    void rejectsWhenFull() {
        bulkhead.acquirePermission(); // 다른 업로드가 자리를 차지하고 있는 상황

        assertThatThrownBy(() -> service.upload(image)).isInstanceOf(BulkheadFullException.class);
        verifyNoInteractions(storage);
    }
}
