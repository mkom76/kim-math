package com.example.service.kakao;

import com.example.config.KakaoUnlinkProperties;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import java.time.Duration;

@Component
public class KakaoRestUnlinkClient implements KakaoUnlinkClient {
    private static final String UNLINK_URI = "https://kapi.kakao.com/v1/user/unlink";
    private static final Duration TIMEOUT = Duration.ofSeconds(5);
    private final KakaoUnlinkProperties properties;
    private final WebClient webClient;

    public KakaoRestUnlinkClient(KakaoUnlinkProperties properties, WebClient.Builder builder) {
        this.properties = properties;
        this.webClient = builder.build();
    }

    @Override
    public Outcome unlink(String providerSubject) {
        if (!properties.isConfigured()) {
            return Outcome.NOT_CONFIGURED;
        }
        final long targetId;
        try {
            targetId = Long.parseLong(providerSubject);
            if (targetId <= 0 || !Long.toString(targetId).equals(providerSubject)) {
                return Outcome.INVALID_SUBJECT;
            }
        } catch (RuntimeException ignored) {
            return Outcome.INVALID_SUBJECT;
        }
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("target_id_type", "user_id");
        form.add("target_id", Long.toString(targetId));
        try {
            Outcome outcome = webClient.post()
                    .uri(UNLINK_URI)
                    .header("Authorization", "KakaoAK " + properties.getAdminKey())
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .bodyValue(form)
                    .exchangeToMono(response -> {
                        if (response.statusCode().value() == HttpStatus.OK.value()) {
                            return response.bodyToMono(JsonNode.class)
                                    .map(body -> body.path("id").isIntegralNumber()
                                            && body.path("id").canConvertToLong()
                                            && body.path("id").longValue() == targetId
                                            ? Outcome.COMPLETED : Outcome.INVALID_RESPONSE)
                                    .defaultIfEmpty(Outcome.INVALID_RESPONSE)
                                    .onErrorReturn(Outcome.INVALID_RESPONSE);
                        }
                        if (response.statusCode().value() == HttpStatus.BAD_REQUEST.value()) {
                            // Kakao documents -101 as a user already not connected to this app.
                            return response.bodyToMono(JsonNode.class)
                                    .map(body -> body.path("code").isIntegralNumber()
                                            && body.path("code").canConvertToInt()
                                            && body.path("code").intValue() == -101
                                            ? Outcome.COMPLETED : Outcome.KAKAO_REJECTED)
                                    .defaultIfEmpty(Outcome.KAKAO_REJECTED);
                        }
                        return response.releaseBody().then(Mono.just(Outcome.KAKAO_REJECTED));
                    })
                    .timeout(TIMEOUT)
                    .block();
            return outcome == null ? Outcome.INVALID_RESPONSE : outcome;
        } catch (RuntimeException ignored) {
            // HTTP exceptions may contain the admin key, subject or response body. Do not log them.
            return Outcome.KAKAO_UNAVAILABLE;
        }
    }
}
