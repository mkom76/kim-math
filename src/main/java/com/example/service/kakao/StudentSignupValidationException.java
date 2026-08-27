package com.example.service.kakao;

/** Expected signup rejection that may keep login-attempt bookkeeping. */
public class StudentSignupValidationException extends KakaoAuthException {
    public StudentSignupValidationException(String code, String message) {
        super(code, message);
    }
}
