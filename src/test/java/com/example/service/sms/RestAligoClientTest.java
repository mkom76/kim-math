package com.example.service.sms;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;

import java.net.SocketTimeoutException;
import java.util.List;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

class RestAligoClientTest {
    MockRestServiceServer server;
    RestAligoClient client;
    final SmsCredentials credentials = new SmsCredentials(1L, 11L, "r", "teacher", "secret-key", "021234567");

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder().baseUrl("https://apis.aligo.in");
        server = MockRestServiceServer.bindTo(builder).build();
        client = new RestAligoClient(builder.build(), new ObjectMapper());
    }

    @Test
    void sendsIndividualUtf8MessagesWithRequiredFieldsAndExplicitTestMode() {
        LinkedMultiValueMap<String, String> expected = new LinkedMultiValueMap<>();
        expected.add("user_id", "teacher");
        expected.add("key", "secret-key");
        expected.add("sender", "021234567");
        expected.add("msg_type", "LMS");
        expected.add("cnt", "2");
        expected.add("testmode_yn", "Y");
        expected.add("rec_1", "01012345678");
        expected.add("msg_1", "김학생 동의 링크 https://example.test/a?x=1&y=2");
        expected.add("rec_2", "01012345678");
        expected.add("msg_2", "다른 학생의 안내");
        server.expect(requestTo("https://apis.aligo.in/send_mass/"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_FORM_URLENCODED))
                .andExpect(content().formData(expected))
                .andRespond(withSuccess("{\"result_code\":1,\"msg_id\":123,\"success_cnt\":2,\"error_cnt\":0}", MediaType.APPLICATION_JSON));

        AligoClient.SendResult result = client.sendMass(credentials, List.of(
                new AligoClient.OutgoingMessage("01012345678", "김학생 동의 링크 https://example.test/a?x=1&y=2"),
                new AligoClient.OutgoingMessage("01012345678", "다른 학생의 안내")), "LMS", true);
        assertThat(result.messageId()).isEqualTo("123");
        assertThat(result.successCount()).isEqualTo(2);
        server.verify();
    }

    @Test
    void balanceUsesReadOnlyRemainEndpointAndParsesStringCounts() {
        server.expect(requestTo("https://apis.aligo.in/remain/"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess("{\"result_code\":\"1\",\"SMS_CNT\":\"100\",\"LMS_CNT\":\"32\"}", MediaType.APPLICATION_JSON));
        assertThat(client.remain(credentials)).isEqualTo(new AligoClient.Balance(100, 32));
        server.verify();
    }

    @Test
    void rejectionIsDistinctFromUnknownOutcomeAndNeverExposesProviderMessage() {
        server.expect(requestTo("https://apis.aligo.in/remain/"))
                .andRespond(withSuccess("{\"result_code\":-102,\"message\":\"key=secret-key personal data\"}", MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> client.remain(credentials))
                .isInstanceOf(AligoRejectedException.class).hasMessageContaining("-102")
                .hasMessageNotContaining("secret-key").hasMessageNotContaining("personal data").hasNoCause();
        server.verify();
    }

    @Test
    void timeoutNeverRetriesAndDoesNotExposeRequestOrCause() {
        server.expect(requestTo("https://apis.aligo.in/send_mass/"))
                .andRespond(withException(new SocketTimeoutException("key=secret-key")));
        assertThatThrownBy(() -> client.sendMass(credentials,
                List.of(new AligoClient.OutgoingMessage("01012345678", "안내")), "SMS", false))
                .isInstanceOf(ResponseStatusException.class).isNotInstanceOf(AligoRejectedException.class)
                .hasMessageNotContaining("secret-key").hasNoCause();
        server.verify();
    }

    @Test
    void deliveryPaginationKeepsMultipleMessagesForSamePhone() {
        server.expect(requestTo("https://apis.aligo.in/sms_list/"))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("page_size=500")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("page=1")))
                .andRespond(withSuccess("{\"result_code\":1,\"list\":[{\"receiver\":\"01012345678\",\"sms_state\":\"발송완료\"}],\"next_yn\":\"Y\"}", MediaType.APPLICATION_JSON));
        server.expect(requestTo("https://apis.aligo.in/sms_list/"))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("page=2")))
                .andRespond(withSuccess("{\"result_code\":1,\"list\":[{\"receiver\":\"01012345678\",\"sms_state\":\"가입자없음\"}],\"next_yn\":\"N\"}", MediaType.APPLICATION_JSON));
        assertThat(client.deliveries(credentials, "123")).containsExactly(
                new AligoClient.Delivery("01012345678", "발송완료"),
                new AligoClient.Delivery("01012345678", "가입자없음"));
        server.verify();
    }

    @Test
    void malformedSuccessIsAnUnknownOutcome() {
        server.expect(requestTo("https://apis.aligo.in/send_mass/"))
                .andRespond(withSuccess("{\"result_code\":1,\"msg_id\":123,\"success_cnt\":0,\"error_cnt\":0}", MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> client.sendMass(credentials,
                List.of(new AligoClient.OutgoingMessage("01012345678", "안내")), "SMS", false))
                .isInstanceOf(ResponseStatusException.class).isNotInstanceOf(AligoRejectedException.class);
        server.verify();
    }
}
