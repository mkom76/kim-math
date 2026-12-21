package com.example.service.sms;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** A definite provider rejection, unlike an unknown outcome after a network failure. */
public class AligoRejectedException extends ResponseStatusException {
    private final int resultCode;

    public AligoRejectedException(int resultCode) {
        super(HttpStatus.BAD_GATEWAY, "알리고 요청이 거절되었습니다. 연결 정보와 잔액을 확인해 주세요. (코드 " + resultCode + ")");
        this.resultCode = resultCode;
    }

    public int getResultCode() { return resultCode; }
}
