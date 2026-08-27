package com.example.service.kakao;

import com.example.config.KakaoAuthProperties;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.reactive.function.client.WebClient;

@Component
public class KakaoRestTokenClient implements KakaoTokenClient {
    private final KakaoAuthProperties properties;
    private final WebClient webClient;

    public KakaoRestTokenClient(KakaoAuthProperties properties, WebClient.Builder webClientBuilder) {
        this.properties = properties;
        this.webClient = webClientBuilder.build();
    }

    @Override
    public KakaoTokenResponse exchange(String authorizationCode) {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("grant_type", "authorization_code");
        form.add("client_id", properties.getClientId());
        form.add("redirect_uri", properties.getRedirectUri());
        form.add("code", authorizationCode);
        form.add("client_secret", properties.getClientSecret());

        KakaoTokenResponse response = webClient.post()
                .uri(properties.getTokenUri())
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .bodyValue(form)
                .retrieve()
                .bodyToMono(KakaoTokenResponse.class)
                .block();
        if (response == null || response.idToken() == null || response.idToken().isBlank()) {
            throw new KakaoAuthException("KAKAO_TOKEN_INVALID", "카카오 ID 토큰을 받지 못했습니다.");
        }
        return response;
    }
}
