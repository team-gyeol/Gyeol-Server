package com.example.oauth2prac.global.gcs;

import com.google.cloud.storage.BlobInfo;
import com.google.cloud.storage.Storage;
import io.github.resilience4j.bulkhead.BulkheadRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** 업로드 파일 검사: 이름과 Content-Type 이 아니라 파일 내용으로 판단한다. */
class ImageTypeTest {

    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n', 0, 0, 0, 0, 0};

    @Test
    @DisplayName("JPG, PNG, WEBP 를 파일 앞부분으로 구분한다")
    void detectsAllowedTypes() {
        assertThat(ImageType.detect(new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 0})).isEqualTo(ImageType.JPEG);
        assertThat(ImageType.detect(PNG)).isEqualTo(ImageType.PNG);
        assertThat(ImageType.detect("RIFF\0\0\0\0WEBP".getBytes(StandardCharsets.ISO_8859_1))).isEqualTo(ImageType.WEBP);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "<script>alert(1)</script>", "<svg onload=alert(1)>", "GIF89a......", "RIFF\0\0\0\0WAVE", "%PDF-1.7 ....."})
    @DisplayName("이름을 .jpg 로 바꾸고 image/jpeg 라고 적어도, 내용이 이미지가 아니면 저장소에 올리지 않는다")
    void rejectsOthers(String content) {
        Storage storage = mock(Storage.class);
        MockMultipartFile file = new MockMultipartFile("image", "photo.jpg", "image/jpeg",
                content.getBytes(StandardCharsets.ISO_8859_1));

        assertThatThrownBy(() -> service(storage).upload(file)).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(storage);
    }

    @Test
    @DisplayName("진짜 이미지라도 보낸 사람이 적은 이름과 형식(text/html)은 쓰지 않는다")
    void ignoresClientSuppliedNameAndType() throws Exception {
        Storage storage = mock(Storage.class);
        service(storage).upload(new MockMultipartFile("image", "../../evil.html", "text/html", PNG));

        ArgumentCaptor<BlobInfo> saved = ArgumentCaptor.forClass(BlobInfo.class);
        verify(storage).create(saved.capture(), any(byte[].class));
        assertThat(saved.getValue().getContentType()).isEqualTo("image/png");
        assertThat(saved.getValue().getName()).matches("originalImage/[0-9a-f-]{36}\\.png");
    }

    private static GCSUploadService service(Storage storage) {
        GCSUploadService service = new GCSUploadService(storage, new SimpleMeterRegistry(), BulkheadRegistry.ofDefaults());
        ReflectionTestUtils.setField(service, "bucketName", "test-bucket");
        return service;
    }
}
