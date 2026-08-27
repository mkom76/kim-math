package com.example.service.kakao;

public class KakaoAuthException extends RuntimeException {
    private final String code;

    public KakaoAuthException(String code, String message) {
        super(message);
        this.code = code;
    }

    public String getCode() { return code; }
}
