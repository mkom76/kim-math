package com.example.service.ai;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.*;

class OpenAiApiClientTest {
    private OpenAiApiClient client(WebClient web) {
        var client = new OpenAiApiClient(web);
        ReflectionTestUtils.setField(client, "model", "test-model");
        return client;
    }
    @Test void a_stalled_response_is_cancelled_instead_of_holding_the_worker_forever() {
        var cancelled = new AtomicBoolean();
        var client = client(WebClient.builder().exchangeFunction(request -> Mono.<ClientResponse>never()
                .doOnCancel(() -> cancelled.set(true))).build());
        ReflectionTestUtils.setField(client, "timeout", Duration.ofMillis(30));
        assertThatThrownBy(() -> client.sendMessage("test", List.of())).hasRootCauseInstanceOf(TimeoutException.class);
        assertThat(cancelled).isTrue();
    }
    @Test void normal_feedback_is_preserved_with_a_timeout_configured() {
        var response = ClientResponse.create(HttpStatus.OK).header("Content-Type", "application/json")
                .body("{\"choices\":[{\"message\":{\"content\":\"검증 피드백\"}}]}").build();
        var client = client(WebClient.builder().exchangeFunction(request -> Mono.just(response)).build());
        assertThat(client.sendMessage("test", List.of(Map.of("role", "user", "content", "data"))))
                .isEqualTo("검증 피드백");
    }
}
