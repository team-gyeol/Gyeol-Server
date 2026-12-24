package com.example.oauth2prac.domain.user;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface UserRepository extends JpaRepository<User, Long> {
    Optional<User> findFirstByOauthIdOrderByIdAsc(String oauthId);
    /** DB 에는 토큰 원문이 아니라 해시가 들어 있다 (TokenHasher). */
    Optional<User> findByRefreshToken(String refreshTokenHash);
}
