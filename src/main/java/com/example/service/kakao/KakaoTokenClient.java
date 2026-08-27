package com.example.service.kakao;

public interface KakaoTokenClient {
    KakaoTokenResponse exchange(String authorizationCode);
}
