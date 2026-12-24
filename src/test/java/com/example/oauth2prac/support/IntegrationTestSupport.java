package com.example.oauth2prac.support;

import com.example.oauth2prac.domain.analysisJob.AnalysisJobRepository;
import com.example.oauth2prac.domain.originalImage.OriginalImage;
import com.example.oauth2prac.domain.originalImage.OriginalImageRepository;
import com.example.oauth2prac.domain.segmentedImage.SegmentedImage;
import com.example.oauth2prac.domain.segmentedImage.SegmentedImageRepository;
import com.example.oauth2prac.domain.user.User;
import com.example.oauth2prac.domain.user.UserRepository;
import com.example.oauth2prac.global.common.Role;
import com.example.oauth2prac.global.gcs.GCSUploadService;
import com.example.oauth2prac.global.jwt.JwtTokenProvider;
import com.github.tomakehurst.wiremock.WireMockServer;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.kafka.KafkaContainer;

import java.util.UUID;

import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;

/**
 * 통합 테스트 공통 기반.
 *
 * <ul>
 *   <li><b>MySQL</b> — Testcontainers 로 진짜 MySQL 8 을 Docker 에 띄운다. (운영과 같은 DB)</li>
 *   <li><b>ML 서버</b> — WireMock 으로 FastAPI 를 흉내 낸다(Stub). 응답을 테스트마다 정한다.</li>
 *   <li><b>Redis</b> — Testcontainers 로 진짜 Redis 를 띄운다. 로그아웃 토큰 블랙리스트 검증용.</li>
 *   <li><b>Kafka</b> — Testcontainers 로 진짜 Kafka(KRaft 단일 노드)를 띄운다. 비동기 분석 흐름 검증용.</li>
 *   <li><b>GCS</b> — {@link GCSUploadService} 를 Mockito Mock 으로 바꾼다.
 *       "업로드/삭제가 호출됐는가" 를 검증하는 용도.</li>
 * </ul>
 *
 * 컨테이너는 static 블록에서 한 번만 띄우고 모든 테스트 클래스가 공유한다(싱글턴 컨테이너 패턴).
 * MySQL 기동에 수 초가 걸리므로 클래스마다 새로 띄우면 테스트가 크게 느려진다.
 * 테스트가 끝나면 Testcontainers 의 Ryuk 컨테이너가 남은 컨테이너를 지운다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
public abstract class IntegrationTestSupport {

    protected static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.4")
            .withDatabaseName("gyeol")
            .withUsername("gyeol")
            .withPassword("gyeol");

    protected static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:3.9.1");

    /** 로그아웃 토큰 블랙리스트용. */
    protected static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7.4-alpine").withExposedPorts(6379);

    protected static final WireMockServer ML_SERVER = new WireMockServer(options().dynamicPort());

    static {
        MYSQL.start();
        KAFKA.start();
        REDIS.start();
        ML_SERVER.start();
    }

    @DynamicPropertySource
    static void overrideProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", MYSQL::getJdbcUrl);
        registry.add("spring.datasource.username", MYSQL::getUsername);
        registry.add("spring.datasource.password", MYSQL::getPassword);
        registry.add("spring.datasource.driver-class-name", MYSQL::getDriverClassName);
        registry.add("fastapi.server.url", ML_SERVER::baseUrl);
        // 카카오 서버도 같은 WireMock 으로 흉내 낸다
        registry.add("spring.security.oauth2.client.provider.kakao.token-uri", () -> ML_SERVER.baseUrl() + "/kakao/token");
        registry.add("spring.security.oauth2.client.provider.kakao.user-info-uri", () -> ML_SERVER.baseUrl() + "/kakao/me");
        registry.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
    }

    @Autowired protected MockMvc mockMvc;
    @Autowired protected JwtTokenProvider jwtTokenProvider;
    @Autowired protected UserRepository userRepository;
    @Autowired protected OriginalImageRepository originalImageRepository;
    @Autowired protected SegmentedImageRepository segmentedImageRepository;
    @Autowired protected AnalysisJobRepository analysisJobRepository;
    @Autowired protected CircuitBreakerRegistry circuitBreakerRegistry;

    @MockitoBean protected GCSUploadService gcsUploadService;

    @BeforeEach
    void resetState() {
        // 테스트끼리 데이터가 섞이지 않도록 매번 비운다 (FK 순서: 자식 → 부모)
        // deleteAll() 은 한 건씩 읽어서 지우므로 @Version 검사를 한다. 비동기 워커가 막 갱신한 작업과 부딪히지 않게
        // 한 번의 DELETE 문으로 지운다(deleteAllInBatch).
        analysisJobRepository.deleteAllInBatch();
        segmentedImageRepository.deleteAllInBatch();
        originalImageRepository.deleteAllInBatch();
        userRepository.deleteAllInBatch();
        ML_SERVER.resetAll();
        // 스프링 컨텍스트(=서킷 브레이커 빈)는 테스트끼리 공유된다. 앞 테스트가 열어둔 회로가 남지 않게 닫는다.
        circuitBreakerRegistry.getAllCircuitBreakers().forEach(CircuitBreaker::reset);
    }

    protected User createUser(String name) {
        User user = User.builder()
                .name(name)
                .email(name + "@test.com")
                .role(Role.USER)
                .oauthId(UUID.randomUUID().toString())
                .build();
        return userRepository.save(user);
    }

    /** Authorization 헤더 값. JwtAuthenticationFilter 가 이 헤더를 1순위로 읽는다. */
    protected String bearer(User user) {
        return "Bearer " + jwtTokenProvider.createToken(user.getId().toString(), user.getRoleKey());
    }

    /** 이미 분석이 끝난 이미지 한 장을 DB 에 직접 만들어 둔다 (마이페이지 테스트용). */
    protected SegmentedImage createAnalyzedImage(User user, String name) {
        OriginalImage original = originalImageRepository.save(OriginalImage.builder()
                .user(user)
                .imageUrl("https://storage.googleapis.com/gyeol-bucket/originalImage/" + name)
                .fileName(name)
                .build());
        return segmentedImageRepository.save(SegmentedImage.builder()
                .user(user)
                .originalImage(original)
                .imageUrl("https://storage.googleapis.com/gyeol-bucket/segmented/" + name)
                .analysisResult("propeller: 4개")
                .propellerCount(4)
                .build());
    }
}
