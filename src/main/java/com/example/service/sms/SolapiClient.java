package com.example.service.sms;

import com.example.config.SmsProperties;
import com.example.service.sms.SmsRejectedException.Operation;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.MissingNode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.server.ResponseStatusException;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;

@Component
@Slf4j
public class SolapiClient implements SmsClient {
    private static final String BALANCE = "/cash/v1/balance";
    private static final String GROUP_ID = "[A-Za-z0-9_-]{1,40}";
    private final RestClient http;
    private final ObjectMapper mapper;
    private final SmsProperties properties;

    @Autowired
    public SolapiClient(ObjectMapper mapper, SmsProperties properties) {
        this(defaultClient(), mapper, properties);
    }

    SolapiClient(RestClient http, ObjectMapper mapper, SmsProperties properties) {
        this.http = http;
        this.mapper = mapper;
        this.properties = properties;
    }

    private static RestClient defaultClient() {
        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5)).followRedirects(HttpClient.Redirect.NEVER).build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(client);
        factory.setReadTimeout(Duration.ofSeconds(15));
        return RestClient.builder().baseUrl("https://api.solapi.com").requestFactory(factory).build();
    }

    @Override
    public String verifyAccount(SmsCredentials credentials) {
        String id = request(credentials, Operation.BALANCE, BALANCE, null).path("accountId").asText("");
        if (!id.matches("[A-Za-z0-9_-]{1,100}")) throw unknownOutcome();
        // The active-only endpoint cannot distinguish pending, expired and unregistered numbers.
        JsonNode directory = request(credentials, Operation.SENDERS, "/senderid/v1/numbers", null);
        JsonNode senders = directory.path("senderIds");
        if (!id.equals(directory.path("accountId").asText("")) || !senders.isArray()) {
            throw senderFormatError();
        }
        if (senders.isEmpty()) {
            throw senderUnavailable("이 API Key의 솔라피 조직에 등록된 발신번호가 없습니다. 발신번호 등록과 명의 확인을 완료해 주세요.");
        }
        String status = null;
        boolean unreadable = false;
        for (JsonNode sender : senders) {
            String number = SmsCredentials.normalizeSender(sender.path("phoneNumber").asText(""));
            if (!number.matches("[0-9]{8,16}")) {
                unreadable = true;
                continue;
            }
            if (!credentials.sender().equals(number)) continue;
            status = sender.path("status").asText("").strip().toUpperCase(Locale.ROOT);
            if ("ACTIVE".equals(status)) return id;
        }
        if (status == null) {
            if (unreadable) throw senderFormatError();
            throw senderUnavailable("입력한 번호가 이 API Key의 솔라피 조직에 없습니다. 발신번호와 API Key가 같은 조직에 등록됐는지 확인해 주세요.");
        }
        throw senderUnavailable(switch (status) {
            case "PENDING" -> "발신번호 승인 대기 중입니다 (PENDING). 솔라피에서 ARS 인증, 명의 확인과 서류 심사 상태를 확인해 주세요.";
            case "INACTIVE" -> "발신번호가 비활성 상태입니다 (INACTIVE). 솔라피 발신번호 관리에서 활성화 상태를 확인해 주세요.";
            case "BLOCKED" -> "발신번호가 차단된 상태입니다 (BLOCKED). 솔라피 고객센터에 문의해 주세요.";
            case "DUPLICATED" -> "발신번호가 중복 등록된 상태입니다 (DUPLICATED). 솔라피에서 중복 해제 절차를 확인해 주세요.";
            case "EXPIRED" -> "발신번호 인증이 만료되었습니다 (EXPIRED). 솔라피에서 인증을 갱신해 주세요.";
            case "OVERLIMIT" -> "발신번호 등록 한도를 초과했습니다 (OVERLIMIT). 솔라피에서 등록 가능한 회선 수를 확인해 주세요.";
            default -> throw senderFormatError();
        });
    }

    private ResponseStatusException senderUnavailable(String reason) {
        // The messages above are fixed text. Never log sender records, numbers or account identifiers.
        log.warn("SOLAPI sender check: {}", reason);
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, reason);
    }

    private ResponseStatusException senderFormatError() {
        log.warn("SOLAPI sender check: unrecognized directory response");
        return new ResponseStatusException(HttpStatus.BAD_GATEWAY,
                "솔라피 발신번호 목록의 응답 형식을 확인할 수 없습니다. 발신번호 연결을 중단했습니다.");
    }

    @Override
    public Balance remain(SmsCredentials credentials) {
        JsonNode funds = request(credentials, Operation.BALANCE, BALANCE, null);
        if (!credentials.userId().equals(funds.path("accountId").asText())) throw unknownOutcome();
        JsonNode prices = request(credentials, Operation.PRICES, "/pricing/v1/messaging?countryId=82&serviceMethod=MT", null);
        if (!"82".equals(prices.path("countryId").asText()) || !"MT".equals(prices.path("serviceMethod").asText()))
            throw unknownOutcome();
        BigDecimal sms = amount(prices, "sms");
        BigDecimal lms = amount(prices, "lms");
        if (sms.signum() <= 0 || lms.signum() <= 0) throw unknownOutcome();
        return new Balance(amount(funds, "balance"), amount(funds, "point"), sms, lms);
    }

    @Override
    public SendResult sendMass(SmsCredentials credentials, List<OutgoingMessage> messages, String messageType) {
        if (!properties.isEnabled()) throw new IllegalStateException("서버에서 문자 발송이 비활성화되어 있습니다.");
        if (messages == null || messages.isEmpty() || messages.size() > 500
                || !("SMS".equals(messageType) || "LMS".equals(messageType))) {
            throw new IllegalArgumentException("한 번에 같은 문자 유형으로 1~500건을 발송할 수 있습니다.");
        }
        var rows = messages.stream().map(m -> Map.of("from", credentials.sender(),
                "to", m.phone(), "text", m.text(), "type", messageType, "country", "82")).toList();
        // A transport failure may follow acceptance. Never retry the POST.
        JsonNode response = request(credentials, "SMS".equals(messageType) ? Operation.SMS : Operation.LMS,
                "/messages/v4/send-many/detail",
                Map.of("messages", rows, "allowDuplicates", false, "showMessageList", false));
        JsonNode group = response.path("groupInfo");
        String id = group.path("groupId").asText("");
        if (!id.matches(GROUP_ID) || !credentials.userId().equals(group.path("accountId").asText())) throw unknownOutcome();
        JsonNode count = group.path("count");
        int accepted = count(count, "registeredSuccess");
        int rejected = count(count, "registeredFailed");
        JsonNode failures = response.path("failedMessageList");
        if ((long) accepted + rejected != messages.size() || !failures.isArray() || failures.size() != rejected)
            throw unknownOutcome();
        Set<String> requested = messages.stream().map(OutgoingMessage::phone).collect(Collectors.toSet());
        Set<String> failed = new HashSet<>();
        for (JsonNode failure : failures) {
            String phone = failure.path("to").asText("");
            if (!requested.contains(phone) || !failed.add(phone)) throw unknownOutcome();
        }
        return new SendResult(id, accepted, Set.copyOf(failed));
    }

    @Override
    public List<Delivery> deliveries(SmsCredentials credentials, String messageId) {
        if (messageId == null || !messageId.matches(GROUP_ID)) {
            throw new IllegalArgumentException("올바른 솔라피 그룹 ID가 필요합니다.");
        }
        String path = "/messages/v4/groups/" + messageId + "/messages?limit=500";
        List<Delivery> result = new ArrayList<>();
        Set<String> cursors = new HashSet<>();
        String cursor = "";
        do {
            JsonNode response = request(credentials, Operation.RESULTS, path + (cursor.isEmpty() ? "" : "&startKey=" + cursor), null);
            JsonNode rows = response.path("messageList");
            if (!rows.isObject() || result.size() + rows.size() > 500) throw unknownOutcome();
            for (JsonNode row : rows) {
                String phone = row.path("to").asText("");
                if (!phone.matches("[0-9]{8,16}") || !messageId.equals(row.path("groupId").asText())
                        || !credentials.userId().equals(row.path("accountId").asText())) throw unknownOutcome();
                result.add(new Delivery(phone, deliveryState(row)));
            }
            cursor = response.path("nextKey").asText("");
            if (cursor.isEmpty()) break;
            if (rows.isEmpty() || !cursor.matches("[A-Za-z0-9_-]{1,100}") || !cursors.add(cursor)) throw unknownOutcome();
        } while (true);
        return List.copyOf(result);
    }

    private String deliveryState(JsonNode row) {
        String code = row.path("statusCode").asText("");
        if ("4000".equals(code)) return "발송 완료";
        if ("2000".equals(code)) return "접수 완료";
        return switch (row.path("status").asText()) {
            case "PENDING" -> "발송 대기";
            case "SENDING" -> "발송 중";
            case "COMPLETE" -> code.matches("[0-9]{4}") ? "발송 실패 (" + code + ")" : "결과 확인 필요";
            default -> "결과 확인 필요";
        };
    }

    private JsonNode request(SmsCredentials credentials, Operation operation, String path, Object body) {
        try {
            RestClient.RequestHeadersSpec<?> request = body == null ? http.get().uri(path)
                    : http.post().uri(path).contentType(MediaType.APPLICATION_JSON).body(mapper.writeValueAsBytes(body));
            byte[] bytes = request.header(HttpHeaders.AUTHORIZATION, authorization(credentials))
                    .accept(MediaType.APPLICATION_JSON).retrieve().body(byte[].class);
            if (bytes == null || bytes.length > 6_000_000) throw unknownOutcome();
            JsonNode result = mapper.readTree(bytes);
            if (result == null || !(result.isObject() || result.isArray())) throw unknownOutcome();
            return result;
        } catch (HttpClientErrorException ex) {
            if (ex.getStatusCode().value() == 408) throw unknownOutcome();
            var rejection = new SmsRejectedException(ex.getStatusCode().value(), operation, errorDetails(ex));
            log.warn("SOLAPI rejected [{}] {}", operation, rejection.getReason());
            throw rejection;
        } catch (RestClientException | IOException ex) {
            // Never retain raw provider errors. They may contain request data or keys.
            throw unknownOutcome();
        }
    }

    private JsonNode errorDetails(HttpClientErrorException error) {
        byte[] bytes = error.getResponseBodyAsByteArray();
        if (bytes.length > 0 && bytes.length <= 16_384) {
            try {
                JsonNode body = mapper.readTree(bytes);
                if (body != null && body.isObject()) return body;
            } catch (IOException ignored) {
                // Non-JSON gateway responses keep the HTTP status and operation only.
            }
        }
        return MissingNode.getInstance();
    }

    private String authorization(SmsCredentials credentials) {
        String date = Instant.now().toString();
        String salt = UUID.randomUUID().toString().replace("-", "");
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(credentials.apiSecret().getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            String signature = HexFormat.of().formatHex(mac.doFinal((date + salt).getBytes(StandardCharsets.UTF_8)));
            return "HMAC-SHA256 apiKey=" + credentials.apiKey() + ", date=" + date
                    + ", salt=" + salt + ", signature=" + signature;
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("솔라피 인증 요청을 생성하지 못했습니다.");
        }
    }

    private BigDecimal amount(JsonNode node, String key) {
        if (!node.path(key).isNumber()) throw unknownOutcome();
        return node.get(key).decimalValue();
    }

    private int count(JsonNode node, String key) {
        JsonNode value = node.path(key);
        if (!value.isIntegralNumber() || !value.canConvertToInt() || value.intValue() < 0) throw unknownOutcome();
        return value.intValue();
    }

    private ResponseStatusException unknownOutcome() {
        return new ResponseStatusException(HttpStatus.BAD_GATEWAY,
                "솔라피 응답을 확인하지 못했습니다. 발송 요청이었다면 솔라피 발송 내역을 먼저 확인해 주세요.");
    }
}
