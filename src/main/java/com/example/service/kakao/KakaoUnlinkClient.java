package com.example.service.kakao;

public interface KakaoUnlinkClient {
    /** These fixed codes are safe to persist; never persist a remote response or exception. */
    enum Outcome {
        COMPLETED,
        NOT_CONFIGURED,
        INVALID_SUBJECT,
        INVALID_RESPONSE,
        KAKAO_REJECTED,
        KAKAO_UNAVAILABLE
    }

    Outcome unlink(String providerSubject);
}
