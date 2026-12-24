package com.example.oauth2prac.global.oauth;

import com.example.oauth2prac.global.jwt.LoginResponseDto;
import com.example.oauth2prac.global.jwt.TokenHasher;
import com.example.oauth2prac.global.jwt.JwtTokenProvider;
import com.example.oauth2prac.global.common.Role;
import com.example.oauth2prac.domain.user.User;
import com.example.oauth2prac.domain.user.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import java.util.Map;

@Slf4j
@Service
@RequiredArgsConstructor
public class OAuthService {

    private final UserRepository userRepository;
    private final JwtTokenProvider jwtTokenProvider;
    private final WebClient webClient;

    @Value("${spring.security.oauth2.client.registration.kakao.client-id}")
    private String kakaoClientId;

    @Value("${spring.security.oauth2.client.registration.kakao.client-secret}")
    private String kakaoClientSecret;

    @Value("${spring.security.oauth2.client.registration.kakao.redirect-uri}")
    private String kakaoRedirectUri;

    @Value("${spring.security.oauth2.client.provider.kakao.token-uri}")
    private String kakaoTokenUri;

    @Value("${spring.security.oauth2.client.provider.kakao.user-info-uri}")
    private String kakaoUserInfoUri;

    @Transactional
    public Mono<LoginResponseDto> loginWithKakao(String code) {
        return getKakaoAccessToken(code)
                .flatMap(this::getKakaoUserInfo)
                .flatMap(this::saveOrUpdateUser)
                .map(this::generateTokens);
    }

    // 카카오으로부터 accessToken을 발급받음.
    private Mono<String> getKakaoAccessToken(String code) {
        // MultiValueMap : key 하나에 여러 value(리스트)
        MultiValueMap<String, String> formData = new LinkedMultiValueMap<>();
        formData.add("grant_type", "authorization_code");
        formData.add("client_id", kakaoClientId);
        formData.add("client_secret", kakaoClientSecret); // client_secret 추가
        formData.add("redirect_uri", kakaoRedirectUri);
        formData.add("code", code);

        // 직렬화
        return webClient.post()
                .uri(kakaoTokenUri)
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .bodyValue(formData)
                .retrieve()
                .bodyToMono(Map.class)
                .map(response -> (String) response.get("access_token"));
    }

    private Mono<KakaoUserInfoResponseDto> getKakaoUserInfo(String accessToken) {
        return webClient.get()
                .uri(kakaoUserInfoUri)
                .headers(headers -> headers.setBearerAuth(accessToken))
                .retrieve()
                .bodyToMono(KakaoUserInfoResponseDto.class);
    }

    private Mono<User> saveOrUpdateUser(KakaoUserInfoResponseDto userInfo) {
        String email = userInfo.getKakaoAccount().getEmail();
        String nickname = userInfo.getProperties().getNickname();
        String profileImage = userInfo.getProperties().getProfileImageUrl();
        String oauthId = userInfo.getId().toString();

        // 사용자는 이메일이 아니라 카카오 회원번호로 구분한다. 이메일은 바뀌거나 다른 계정으로 옮겨갈 수 있어서,
        // 이메일로 찾으면 남의 계정으로 로그인될 수 있다.
        return Mono.fromCallable(() -> userRepository.findFirstByOauthIdOrderByIdAsc(oauthId)
                .orElseGet(() -> {
                    log.info("새 사용자 등록");
                    User newUser = User.builder()
                            .email(email)
                            .name(nickname)
                            .picture(profileImage)
                            .role(Role.USER)
                            .oauthId(oauthId)
                            .build();
                    return userRepository.save(newUser);
                })).subscribeOn(reactor.core.scheduler.Schedulers.boundedElastic());
    }

    private LoginResponseDto generateTokens(User user) {
        String accessToken = jwtTokenProvider.createToken(user.getId().toString(), user.getRoleKey());
        String refreshToken = jwtTokenProvider.createRefreshToken(user.getId().toString());
        user.updateRefreshToken(TokenHasher.hash(refreshToken));
        userRepository.save(user);
        return LoginResponseDto.builder()
                .accessToken(accessToken)
                .refreshToken(refreshToken)
                .build();
    }
}