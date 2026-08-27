package com.example.service.kakao;

import com.example.config.KakaoAuthProperties;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

@Component
public class NimbusKakaoIdTokenVerifier implements KakaoIdTokenVerifier {
    private final KakaoAuthProperties properties;
    private volatile JwtDecoder decoder;

    public NimbusKakaoIdTokenVerifier(KakaoAuthProperties properties) {
        this.properties = properties;
    }

    @Override
    public String verifyAndGetSubject(String idToken, String expectedNonce) {
        Jwt jwt = decoder().decode(idToken);
        String nonce = jwt.getClaimAsString("nonce");
        if (nonce == null || !MessageDigest.isEqual(
                nonce.getBytes(StandardCharsets.UTF_8), expectedNonce.getBytes(StandardCharsets.UTF_8))) {
            throw new KakaoAuthException("KAKAO_NONCE_INVALID", "카카오 로그인 요청을 확인할 수 없습니다.");
        }
        if (jwt.getSubject() == null || jwt.getSubject().isBlank()) {
            throw new KakaoAuthException("KAKAO_SUBJECT_MISSING", "카카오 사용자 식별자가 없습니다.");
        }
        return jwt.getSubject();
    }

    private JwtDecoder decoder() {
        JwtDecoder current = decoder;
        if (current != null) return current;
        synchronized (this) {
            if (decoder == null) {
                NimbusJwtDecoder nimbus = NimbusJwtDecoder.withJwkSetUri(properties.getJwkSetUri()).build();
                OAuth2TokenValidator<Jwt> issuer = JwtValidators.createDefaultWithIssuer(properties.getIssuer());
                OAuth2TokenValidator<Jwt> audience = jwt -> jwt.getAudience().contains(properties.getClientId())
                        ? OAuth2TokenValidatorResult.success()
                        : OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token", "Invalid audience", null));
                nimbus.setJwtValidator(new DelegatingOAuth2TokenValidator<>(issuer, audience));
                decoder = nimbus;
            }
            return decoder;
        }
    }
}
