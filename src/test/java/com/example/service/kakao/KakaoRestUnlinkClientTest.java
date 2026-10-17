package com.example.service.kakao;

import com.example.config.KakaoUnlinkProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.codec.HttpMessageWriter;
import org.springframework.mock.http.client.reactive.MockClientHttpRequest;
import org.springframework.web.reactive.function.BodyInserter;
import org.springframework.web.reactive.function.client.ClientRequest;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.ExchangeStrategies;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class KakaoRestUnlinkClientTest {
    private KakaoUnlinkProperties properties;

    @BeforeEach
    void setUp() {
        properties = new KakaoUnlinkProperties();
        properties.setEnabled(true);
        properties.setAdminKey("test-only-admin-key");
    }

    @Test
    void sends_only_the_required_form_to_the_official_endpoint_and_checks_the_returned_id() {
        AtomicReference<ClientRequest> sent = new AtomicReference<>();
        KakaoRestUnlinkClient client = new KakaoRestUnlinkClient(properties,
                WebClient.builder().exchangeFunction(request -> {
                    sent.set(request);
                    return Mono.just(response(HttpStatus.OK, "{\"id\":123456789}"));
                }));

        assertThat(client.unlink("123456789")).isEqualTo(KakaoUnlinkClient.Outcome.COMPLETED);
        ClientRequest request = sent.get();
        assertThat(request.method()).isEqualTo(HttpMethod.POST);
        assertThat(request.url().toString()).isEqualTo("https://kapi.kakao.com/v1/user/unlink");
        assertThat(request.headers().getFirst("Authorization")).isEqualTo("KakaoAK test-only-admin-key");
        assertThat(request.headers().getContentType()).isEqualTo(MediaType.APPLICATION_FORM_URLENCODED);
        assertThat(form(request)).isEqualTo("target_id_type=user_id&target_id=123456789");
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"id\":123456788}", "{\"id\":\"123456789\"}",
            "{\"id\":123456789.0}", "{\"id\":9223372036854775808}", ""})
    void a_success_status_without_the_exact_numeric_id_does_not_complete_the_job(String body) {
        assertThat(client(HttpStatus.OK, body).unlink("123456789"))
                .isEqualTo(KakaoUnlinkClient.Outcome.INVALID_RESPONSE);
    }

    @Test
    void already_disconnected_is_complete_only_for_documented_400_minus_101() {
        assertThat(client(HttpStatus.BAD_REQUEST, "{\"code\":-101,\"msg\":\"invalid user\"}")
                .unlink("123456789")).isEqualTo(KakaoUnlinkClient.Outcome.COMPLETED);
        assertThat(client(HttpStatus.UNAUTHORIZED, "{\"code\":-101}").unlink("123456789"))
                .isEqualTo(KakaoUnlinkClient.Outcome.KAKAO_REJECTED);
        assertThat(client(HttpStatus.BAD_REQUEST, "{\"code\":4294967195}").unlink("123456789"))
                .isEqualTo(KakaoUnlinkClient.Outcome.KAKAO_REJECTED);
        assertThat(client(HttpStatus.BAD_REQUEST, "{\"code\":\"-101\"}").unlink("123456789"))
                .isEqualTo(KakaoUnlinkClient.Outcome.KAKAO_REJECTED);
    }

    @Test
    void network_failures_do_not_expose_remote_bodies_subjects_or_credentials() {
        KakaoRestUnlinkClient client = new KakaoRestUnlinkClient(properties,
                WebClient.builder().exchangeFunction(request -> Mono.error(
                        new IllegalStateException("test-only-admin-key 123456789 private-body"))));
        assertThat(client.unlink("123456789")).isEqualTo(KakaoUnlinkClient.Outcome.KAKAO_UNAVAILABLE);
        assertThat(client(HttpStatus.BAD_REQUEST, "unparseable private response").unlink("123456789"))
                .isEqualTo(KakaoUnlinkClient.Outcome.KAKAO_UNAVAILABLE);
    }

    @Test
    void a_non_responding_server_has_a_bounded_timeout() {
        KakaoRestUnlinkClient client = new KakaoRestUnlinkClient(properties,
                WebClient.builder().exchangeFunction(request -> Mono.never()));
        assertThat(client.unlink("123456789")).isEqualTo(KakaoUnlinkClient.Outcome.KAKAO_UNAVAILABLE);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "not-a-number", "0", "-1", "001", "9223372036854775808"})
    void invalid_identifiers_never_send_a_request(String subject) {
        AtomicReference<ClientRequest> sent = new AtomicReference<>();
        KakaoRestUnlinkClient client = new KakaoRestUnlinkClient(properties,
                WebClient.builder().exchangeFunction(request -> {
                    sent.set(request);
                    return Mono.just(response(HttpStatus.OK, "{\"id\":1}"));
                }));
        assertThat(client.unlink(subject)).isEqualTo(KakaoUnlinkClient.Outcome.INVALID_SUBJECT);
        assertThat(sent.get()).isNull();
    }

    @Test
    void disabled_or_missing_admin_key_never_sends_a_request() {
        var exchange = mock(org.springframework.web.reactive.function.client.ExchangeFunction.class);
        KakaoRestUnlinkClient client = new KakaoRestUnlinkClient(properties, WebClient.builder().exchangeFunction(exchange));
        properties.setEnabled(false);
        assertThat(client.unlink("123456789")).isEqualTo(KakaoUnlinkClient.Outcome.NOT_CONFIGURED);
        properties.setEnabled(true);
        properties.setAdminKey("");
        assertThat(client.unlink("123456789")).isEqualTo(KakaoUnlinkClient.Outcome.NOT_CONFIGURED);
        verifyNoInteractions(exchange);
    }

    private KakaoRestUnlinkClient client(HttpStatus status, String body) {
        return new KakaoRestUnlinkClient(properties,
                WebClient.builder().exchangeFunction(request -> Mono.just(response(status, body))));
    }

    private static ClientResponse response(HttpStatus status, String body) {
        return ClientResponse.create(status).header("Content-Type", "application/json").body(body).build();
    }

    private static String form(ClientRequest request) {
        MockClientHttpRequest output = new MockClientHttpRequest(request.method(), request.url());
        request.body().insert(output, new BodyInserter.Context() {
            @Override
            public List<HttpMessageWriter<?>> messageWriters() {
                return ExchangeStrategies.withDefaults().messageWriters();
            }

            @Override
            public Optional<org.springframework.http.server.reactive.ServerHttpRequest> serverRequest() {
                return Optional.empty();
            }

            @Override
            public Map<String, Object> hints() {
                return Map.of();
            }
        }).block();
        return output.getBodyAsString().block();
    }
}
