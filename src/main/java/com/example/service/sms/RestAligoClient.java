package com.example.service.sms;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.server.ResponseStatusException;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

@Component
public class RestAligoClient implements AligoClient {
    private final RestClient restClient;
    private final ObjectMapper mapper;

    @Autowired
    public RestAligoClient(ObjectMapper mapper) {
        this(defaultClient(), mapper);
    }

    RestAligoClient(RestClient restClient, ObjectMapper mapper) {
        this.restClient = restClient;
        this.mapper = mapper;
    }

    private static RestClient defaultClient() {
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5)).followRedirects(HttpClient.Redirect.NEVER).build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(Duration.ofSeconds(15));
        return RestClient.builder().baseUrl("https://apis.aligo.in").requestFactory(factory).build();
    }

    @Override
    public Balance remain(SmsCredentials credentials) {
        JsonNode result = post("/remain/", authentication(credentials));
        return new Balance(nonNegativeInt(result, "SMS_CNT"), nonNegativeInt(result, "LMS_CNT"));
    }

    @Override
    public SendResult sendMass(SmsCredentials credentials, List<OutgoingMessage> messages,
                               String messageType, boolean testMode) {
        if (messages == null || messages.isEmpty() || messages.size() > 500
                || !("SMS".equals(messageType) || "LMS".equals(messageType))) {
            throw new IllegalArgumentException("한 번에 같은 문자 유형으로 1~500건을 발송할 수 있습니다.");
        }
        MultiValueMap<String, String> form = authentication(credentials);
        form.set("sender", credentials.sender());
        form.set("msg_type", messageType);
        form.set("cnt", Integer.toString(messages.size()));
        if (testMode) form.set("testmode_yn", "Y");
        for (int index = 0; index < messages.size(); index++) {
            OutgoingMessage message = messages.get(index);
            form.set("rec_" + (index + 1), message.phone());
            form.set("msg_" + (index + 1), message.text());
        }
        // Deliberately one attempt: a transport failure can follow provider acceptance.
        JsonNode result = post("/send_mass/", form);
        String messageId = result.path("msg_id").asText();
        if (!messageId.matches("[0-9]{1,32}")) throw unknownOutcome();
        int successCount = nonNegativeInt(result, "success_cnt");
        int errorCount = nonNegativeInt(result, "error_cnt");
        if (successCount + (long) errorCount != messages.size()) throw unknownOutcome();
        return new SendResult(messageId, successCount, errorCount);
    }

    @Override
    public List<Delivery> deliveries(SmsCredentials credentials, String messageId) {
        if (messageId == null || !messageId.matches("[0-9]{1,32}")) {
            throw new IllegalArgumentException("올바른 문자 발송 ID가 필요합니다.");
        }
        List<Delivery> deliveries = new ArrayList<>();
        // Each application batch has at most 500 recipients; this bound also stops malformed pagination.
        for (int page = 1; page <= 20; page++) {
            MultiValueMap<String, String> form = authentication(credentials);
            form.set("mid", messageId);
            form.set("page", Integer.toString(page));
            form.set("page_size", "500");
            JsonNode result = post("/sms_list/", form);
            JsonNode rows = result.path("list");
            if (!rows.isArray() || rows.size() > 500) throw unknownOutcome();
            for (JsonNode row : rows) {
                String phone = row.path("receiver").asText().replaceAll("[-\\s]", "");
                String state = row.path("sms_state").asText();
                if (!phone.matches("[0-9]{8,16}") || state.isBlank() || state.length() > 100) throw unknownOutcome();
                deliveries.add(new Delivery(phone, state));
            }
            String next = result.path("next_yn").asText();
            if ("N".equals(next)) return List.copyOf(deliveries);
            if (!"Y".equals(next) || rows.isEmpty()) throw unknownOutcome();
        }
        throw unknownOutcome();
    }

    private MultiValueMap<String, String> authentication(SmsCredentials credentials) {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.set("user_id", credentials.userId());
        form.set("key", credentials.apiKey());
        return form;
    }

    private JsonNode post(String path, MultiValueMap<String, String> form) {
        try {
            String response = restClient.post().uri(path)
                    .contentType(new MediaType(MediaType.APPLICATION_FORM_URLENCODED, java.nio.charset.StandardCharsets.UTF_8))
                    .accept(MediaType.APPLICATION_JSON).body(form).retrieve().body(String.class);
            if (response == null || response.length() > 2_000_000) throw unknownOutcome();
            JsonNode result = mapper.readTree(response);
            if (result == null || !result.isObject()) throw unknownOutcome();
            String codeValue = result.path("result_code").asText();
            if (!codeValue.matches("-?[0-9]{1,8}")) throw unknownOutcome();
            int code = Integer.parseInt(codeValue);
            if (code != 1) throw new AligoRejectedException(code);
            return result;
        } catch (RestClientException | JsonProcessingException ex) {
            // Never retain provider exception causes or response bodies: they may contain credentials.
            throw unknownOutcome();
        }
    }

    private int nonNegativeInt(JsonNode result, String field) {
        try {
            int value = Integer.parseInt(result.path(field).asText());
            if (value >= 0) return value;
        } catch (NumberFormatException ignored) {
        }
        throw unknownOutcome();
    }

    private ResponseStatusException unknownOutcome() {
        return new ResponseStatusException(HttpStatus.BAD_GATEWAY,
                "알리고 응답을 확인하지 못했습니다. 발송 요청이었다면 알리고 전송내역을 확인한 뒤 다시 시도해 주세요.");
    }
}
