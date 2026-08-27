package com.example.service.kakao;

public interface KakaoIdTokenVerifier {
    String verifyAndGetSubject(String idToken, String expectedNonce);
}
