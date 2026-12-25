package com.example.service.sms;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.Locale;

/** A definite rejection. Only app-defined labels may reach the UI, batch notes or logs. */
public class SmsRejectedException extends ResponseStatusException {
    enum Operation {
        BALANCE("잔액 조회", "cash:read"),
        SENDERS("발신번호 조회", "senderid:read"),
        PRICES("단가 조회", "pricing:read"),
        SMS("단문 발송", "message:send-sms"),
        LMS("장문 발송", "message:send-lms"),
        RESULTS("발송 결과 조회", "message:read");

        final String label;
        final String scope;

        Operation(String label, String scope) {
            this.label = label;
            this.scope = scope;
        }
    }

    SmsRejectedException(int status, Operation operation, JsonNode error) {
        super(HttpStatus.BAD_GATEWAY, "솔라피 " + operation.label + " 거절 (HTTP " + status + ") "
                + reason(status, operation, error));
    }

    private static String reason(int status, Operation operation, JsonNode error) {
        String code = error.path("errorCode").asText("").toLowerCase(Locale.ROOT);
        switch (code) {
            case "invalidapikey":
                return "API Key가 유효하지 않습니다. 솔라피에서 키와 활성 상태를 확인해 주세요. (InvalidAPIKey)";
            case "signaturedoesnotmatch":
                return "서명이 일치하지 않습니다. 같은 키에서 발급한 API Key와 Secret을 입력해 주세요. (SignatureDoesNotMatch)";
            case "requesttimetooskewed":
                return "서버 시간이 솔라피와 다릅니다. 서버의 시간 동기화를 확인해 주세요. (RequestTimeTooSkewed)";
            case "duplicatedsignature":
                return "이미 사용된 서명입니다. 솔라피 요청의 중복 여부를 확인해 주세요. (DuplicatedSignature)";
        }
        String detail = error.path("errorMessage").asText(error.path("message").asText(""))
                .toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
        if (code.equals("ipnotallowed") || code.equals("invalidip") || code.equals("ipblocked")
                || detail.contains("지정한 ip") || detail.contains("허용 ip") || detail.contains("허용되지 않은 ip")
                || detail.contains("허용된 ip") || detail.contains("ip address is not allowed")) {
            return "허용 IP를 확인해 주세요. 솔라피 API Key 관리에서 최근 거절된 IP와 서버의 공인 IP를 대조해 주세요.";
        }
        if (code.equals("insufficientscope") || code.equals("permissiondenied") || detail.contains("권한이 없")
                || detail.contains("insufficient scope") || detail.contains(operation.scope)) {
            return "이 API Key의 " + operation.scope + " 권한을 확인해 주세요. 누락됐다면 해당 권한을 포함해 키를 다시 발급해 주세요.";
        }
        return switch (status) {
            case 401, 403 -> "인증 또는 접근이 거절됐습니다. " + operation.scope
                    + " 권한과 허용 IP, API Key와 Secret 조합을 확인해 주세요.";
            case 429 -> "솔라피 요청 한도에 도달했습니다. 발송 한도와 요청 횟수를 확인해 주세요.";
            default -> "계정 설정과 요청 정보를 확인해 주세요.";
        };
    }
}
