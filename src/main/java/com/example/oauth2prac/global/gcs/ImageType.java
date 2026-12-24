package com.example.oauth2prac.global.gcs;

import java.util.Arrays;

/**
 * 업로드를 허용하는 이미지 형식.
 * <p>
 * 파일 이름과 Content-Type 은 보내는 사람이 마음대로 적을 수 있으므로 믿지 않는다.
 * 파일 맨 앞의 고정된 바이트(매직 넘버)로 실제 형식을 판단하고, 저장할 때의 이름과 형식도 여기서 정한 값만 쓴다.
 * SVG 는 안에 스크립트를 넣을 수 있어 허용하지 않는다.
 */
public enum ImageType {
    JPEG("image/jpeg", "jpg"),
    PNG("image/png", "png"),
    WEBP("image/webp", "webp");

    /** 형식을 판단하는 데 필요한 앞부분 길이. */
    public static final int HEADER_LENGTH = 12;

    private static final byte[] JPEG_MAGIC = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF};
    private static final byte[] PNG_MAGIC = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'};
    private static final byte[] RIFF_MAGIC = {'R', 'I', 'F', 'F'};
    private static final byte[] WEBP_MAGIC = {'W', 'E', 'B', 'P'};

    private final String contentType;
    private final String extension;

    ImageType(String contentType, String extension) {
        this.contentType = contentType;
        this.extension = extension;
    }

    public String contentType() {
        return contentType;
    }

    public String extension() {
        return extension;
    }

    /** @throws IllegalArgumentException 허용하는 이미지가 아닐 때 (컨트롤러가 400 으로 응답) */
    public static ImageType detect(byte[] header) {
        if (hasBytesAt(header, 0, JPEG_MAGIC)) return JPEG;
        if (hasBytesAt(header, 0, PNG_MAGIC)) return PNG;
        if (hasBytesAt(header, 0, RIFF_MAGIC) && hasBytesAt(header, 8, WEBP_MAGIC)) return WEBP;
        throw new IllegalArgumentException("JPG, PNG, WEBP 이미지만 업로드할 수 있습니다.");
    }

    private static boolean hasBytesAt(byte[] data, int offset, byte[] expected) {
        return data.length >= offset + expected.length
                && Arrays.equals(data, offset, offset + expected.length, expected, 0, expected.length);
    }
}
