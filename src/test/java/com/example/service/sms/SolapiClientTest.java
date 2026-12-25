package com.example.service.sms;

import com.example.config.SmsProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.HexFormat;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

class SolapiClientTest {
    private static final String API = "https://api.solapi.com";
    private static final String SEND = API + "/messages/v4/send-many/detail";
    private static final String BALANCE = API + "/cash/v1/balance";
    private static final String DIRECTORY = API + "/senderid/v1/numbers";
    private static final String FUNDS = """
            {"accountId":"12345678","balance":50,"point":300,"deposit":55}
            """;
    private final SmsCredentials credentials = new SmsCredentials(1L, 11L, "r", "12345678", "MYKEY", "MYSECRET", "021234567");
    private final List<SmsClient.OutgoingMessage> messages = List.of(
            new SmsClient.OutgoingMessage("01012345678", "학부모 안내"),
            new SmsClient.OutgoingMessage("01099998888", "다른 학생의 안내"));
    private final SmsProperties properties = new SmsProperties();
    private MockRestServiceServer server;
    private SolapiClient client;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder().baseUrl(API);
        server = MockRestServiceServer.bindTo(builder).build();
        client = new SolapiClient(builder.build(), new ObjectMapper(), properties);
        properties.setEnabled(true);
    }

    @Test
    void verifiesActiveSenderWithSignedGetRequestsAndUniqueSalts() throws Exception {
        Set<String> salts = new HashSet<>();
        for (String url : List.of(BALANCE, DIRECTORY)) {
            server.expect(requestTo(url)).andExpect(method(HttpMethod.GET))
                    .andExpect(request -> {
                        String header = request.getHeaders().getFirst("Authorization");
                        assertThat(header).doesNotContain("MYSECRET");
                        var match = Pattern.compile("HMAC-SHA256 apiKey=MYKEY, date=(.+), salt=(\\w{32}), signature=([0-9a-f]{64})")
                                .matcher(header);
                        assertThat(match.matches()).isTrue();
                        assertThat(Instant.parse(match.group(1))).isNotNull();
                        assertThat(salts.add(match.group(2))).isTrue();
                        try {
                            Mac mac = Mac.getInstance("HmacSHA256");
                            mac.init(new SecretKeySpec("MYSECRET".getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
                            byte[] input = (match.group(1) + match.group(2)).getBytes(StandardCharsets.UTF_8);
                            assertThat(match.group(3)).isEqualTo(HexFormat.of().formatHex(mac.doFinal(input)));
                        } catch (java.security.GeneralSecurityException e) {
                            throw new AssertionError(e);
                        }
                    }).andRespond(withSuccess(url.equals(BALANCE) ? FUNDS :
                            """
                            {"accountId":"12345678","senderIds":[{"phoneNumber":"02-123-4567","status":"ACTIVE"}]}
                            """, MediaType.APPLICATION_JSON));
        }
        assertThat(client.verifyAccount(credentials)).isEqualTo("12345678");
        server.verify();
    }

    private void expectDirectory(String records) {
        server.expect(requestTo(BALANCE)).andRespond(withSuccess(FUNDS, MediaType.APPLICATION_JSON));
        server.expect(requestTo(DIRECTORY)).andRespond(withSuccess(
                "{\"accountId\":\"12345678\",\"senderIds\":" + records + "}", MediaType.APPLICATION_JSON));
    }

    @Test
    void approvedMobileMatchesCountryCodeButNeverSubstitutesAnotherActiveNumber() {
        var mobile = new SmsCredentials(1L, 11L, "r", "12345678", "MYKEY", "MYSECRET", "01012345678");
        expectDirectory("""
                [{"phoneNumber":"01099998888","status":"ACTIVE"},{"phoneNumber":"+82 10-1234-5678","status":"ACTIVE"}]
                """);
        assertThat(client.verifyAccount(mobile)).isEqualTo("12345678");
        server.verify();
    }

    @Test
    void distinguishesAnEmptyDirectoryFromADifferentNumberWithoutReturningAnyNumber() {
        expectDirectory("[]");
        expectDirectory("""
                [{"phoneNumber":"01012345678","status":"ACTIVE"}]
                """);
        assertThatThrownBy(() -> client.verifyAccount(credentials)).isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("등록된 발신번호가 없습니다");
        assertThatThrownBy(() -> client.verifyAccount(credentials)).isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("같은 조직").hasMessageNotContaining("01012345678").hasMessageNotContaining("021234567");
        server.verify();
    }

    @Test
    void everyNonActiveStatusIsRejectedEvenWhenAnotherNumberIsActive() {
        var statuses = List.of("PENDING", "INACTIVE", "EXPIRED", "BLOCKED", "DUPLICATED", "OVERLIMIT");
        for (String status : statuses) {
            expectDirectory("""
                    [{"phoneNumber":"01099998888","status":"ACTIVE"},{"phoneNumber":"021234567","status":"%s"}]
                    """.formatted(status));
        }
        for (String status : statuses) {
            assertThatThrownBy(() -> client.verifyAccount(credentials))
                    .isInstanceOf(ResponseStatusException.class).hasMessageContaining(status)
                    .hasMessageNotContaining("021234567").hasMessageNotContaining("01099998888");
        }
        server.verify();
    }

    @Test
    void unknownStructuresAndCrossAccountResponsesNeverPassOrExposeProviderData() {
        expectDirectory("[\"021234567\"]");
        expectDirectory("[{\"phoneNumber\":\"021234567\",\"status\":\"sensitive-data\"}]");
        server.expect(requestTo(BALANCE)).andRespond(withSuccess(FUNDS, MediaType.APPLICATION_JSON));
        server.expect(requestTo(DIRECTORY)).andRespond(withSuccess("""
                {"accountId":"different","senderIds":[{"phoneNumber":"021234567","status":"ACTIVE"}]}
                """, MediaType.APPLICATION_JSON));
        for (int n = 0; n < 3; n++) {
            assertThatThrownBy(() -> client.verifyAccount(credentials))
                    .isInstanceOf(ResponseStatusException.class).hasMessageContaining("응답 형식")
                    .hasMessageNotContaining("021234567").hasMessageNotContaining("sensitive-data");
        }
        server.verify();
    }

    @Test
    void usesAccountSpecificPricesAndPointsWithoutDoubleCountingDeposit() {
        server.expect(requestTo(BALANCE)).andRespond(withSuccess(FUNDS, MediaType.APPLICATION_JSON));
        server.expect(requestTo(API + "/pricing/v1/messaging?countryId=82&serviceMethod=MT"))
                .andRespond(withSuccess("""
                        {"countryId":"82","serviceMethod":"MT","sms":17.5,"lms":45}
                        """, MediaType.APPLICATION_JSON));
        var funds = client.remain(credentials);
        assertThat(funds.smsRemaining()).isEqualTo(20);
        assertThat(funds.lmsRemaining()).isEqualTo(7);
        server.verify();
    }

    @Test
    void sendsTypedUtf8MessagesOnceAndRecordsOnlyRegistrationFailures() {
        server.expect(requestTo(SEND)).andExpect(method(HttpMethod.POST))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(content().json("""
                        {"messages":[
                         {"from":"021234567","to":"01012345678","text":"학부모 안내","type":"LMS","country":"82"},
                         {"from":"021234567","to":"01099998888","text":"다른 학생의 안내","type":"LMS","country":"82"}],
                         "allowDuplicates":false,"showMessageList":false}
                        """, org.springframework.test.json.JsonCompareMode.STRICT))
                .andRespond(withSuccess("""
                        {"groupInfo":{"groupId":"G4V123","accountId":"12345678",
                        "count":{"registeredSuccess":1,"registeredFailed":1,"sentSuccess":0}},
                        "failedMessageList":[{"to":"01099998888","statusMessage":"sensitive data"}]}
                        """, MediaType.APPLICATION_JSON));
        assertThat(client.sendMass(credentials, messages, "LMS"))
                .isEqualTo(new SmsClient.SendResult("G4V123", 1, Set.of("01099998888")));
        server.verify();
    }

    @Test
    void disabledProviderBlocksPostEvenIfCalledDirectly() {
        properties.setEnabled(false);
        assertThatThrownBy(() -> client.sendMass(credentials, messages, "SMS")).isInstanceOf(IllegalStateException.class);
        server.verify();
    }

    @Test
    void distinguishesMissingCashScopeFromMissingSenderScopeWithoutDisclosingErrors() {
        server.expect(requestTo(BALANCE)).andRespond(withStatus(HttpStatus.FORBIDDEN).body("""
                {"errorCode":"Forbidden","errorMessage":"이 API Key 에는 cash:read 권한이 없습니다. MYSECRET"}
                """));
        server.expect(requestTo(BALANCE)).andRespond(withSuccess(FUNDS, MediaType.APPLICATION_JSON));
        server.expect(requestTo(DIRECTORY)).andRespond(withStatus(HttpStatus.FORBIDDEN).body("""
                {"errorCode":"Forbidden","errorMessage":"이 API Key 에는 senderid:read 권한이 없습니다. 01012345678"}
                """));
        assertThatThrownBy(() -> client.verifyAccount(credentials)).isInstanceOf(SmsRejectedException.class)
                .hasMessageContaining("잔액 조회").hasMessageContaining("cash:read").hasMessageContaining("다시 발급")
                .hasMessageNotContaining("MYSECRET").hasNoCause();
        assertThatThrownBy(() -> client.verifyAccount(credentials)).isInstanceOf(SmsRejectedException.class)
                .hasMessageContaining("발신번호 조회").hasMessageContaining("senderid:read")
                .hasMessageNotContaining("01012345678").hasNoCause();
        server.verify();
    }

    @Test
    void distinguishesIpKeySignatureAndTimeAndNeverEchoesUnknownErrorFields() {
        var cases = List.of("InvalidAPIKey", "SignatureDoesNotMatch", "RequestTimeTooSkewed", "DuplicatedSignature");
        for (String code : cases) {
            server.expect(requestTo(BALANCE)).andRespond(withStatus(HttpStatus.FORBIDDEN)
                    .body("{\"errorCode\":\"" + code + "\",\"errorMessage\":\"MYKEY MYSECRET\"}"));
        }
        server.expect(requestTo(BALANCE)).andRespond(withStatus(HttpStatus.FORBIDDEN).body("""
                {"errorCode":"Forbidden","errorMessage":"발송은 API Key 에 직접 지정한 IP 에서만 할 수 있습니다. 192.0.2.1"}
                """));
        server.expect(requestTo(BALANCE)).andRespond(withStatus(HttpStatus.UNAUTHORIZED)
                .body("{\"errorCode\":\"MYKEY\",\"errorMessage\":\"MYSECRET\"}"));
        for (String code : cases) {
            assertThatThrownBy(() -> client.verifyAccount(credentials)).isInstanceOf(SmsRejectedException.class)
                    .hasMessageContaining(code).hasMessageNotContaining("MYKEY").hasMessageNotContaining("MYSECRET").hasNoCause();
        }
        assertThatThrownBy(() -> client.verifyAccount(credentials)).isInstanceOf(SmsRejectedException.class)
                .hasMessageContaining("최근 거절된 IP").hasMessageNotContaining("192.0.2.1").hasNoCause();
        assertThatThrownBy(() -> client.verifyAccount(credentials)).isInstanceOf(SmsRejectedException.class)
                .hasMessageContaining("HTTP 401").hasMessageContaining("cash:read")
                .hasMessageNotContaining("MYKEY").hasMessageNotContaining("MYSECRET").hasNoCause();
        server.verify();
    }

    @Test
    void pricingAndDeliveryErrorsShowTheirOwnScopesEvenWithEmptyErrorBodies() {
        server.expect(requestTo(BALANCE)).andRespond(withSuccess(FUNDS, MediaType.APPLICATION_JSON));
        server.expect(requestTo(API + "/pricing/v1/messaging?countryId=82&serviceMethod=MT"))
                .andRespond(withStatus(HttpStatus.FORBIDDEN));
        server.expect(requestTo(API + "/messages/v4/groups/G4V123/messages?limit=500"))
                .andRespond(withStatus(HttpStatus.FORBIDDEN));
        assertThatThrownBy(() -> client.remain(credentials)).hasMessageContaining("단가 조회").hasMessageContaining("pricing:read");
        assertThatThrownBy(() -> client.deliveries(credentials, "G4V123")).hasMessageContaining("message:read");
        server.verify();
    }

    @Test
    void rejectionDoesNotExposeProviderMessage() {
        server.expect(requestTo(SEND)).andRespond(withStatus(HttpStatus.FORBIDDEN).body("MYSECRET personal data"));
        assertThatThrownBy(() -> client.sendMass(credentials, messages, "SMS"))
                .isInstanceOf(SmsRejectedException.class).hasMessageContaining("인증")
                .hasMessageNotContaining("MYSECRET").hasMessageNotContaining("personal data").hasNoCause();
        server.verify();
    }

    @Test
    void timeoutsAndInconsistentResultsAreUnknownWithoutRetry() {
        server.expect(requestTo(SEND)).andRespond(withException(new SocketTimeoutException("MYSECRET")));
        server.expect(requestTo(SEND)).andRespond(withSuccess("""
                {"groupInfo":{"groupId":"G4V123","accountId":"12345678","count":{"registeredSuccess":1,"registeredFailed":0}},
                 "failedMessageList":[]}
                """, MediaType.APPLICATION_JSON));
        for (int attempt = 0; attempt < 2; attempt++) {
            assertThatThrownBy(() -> client.sendMass(credentials, messages, "SMS"))
                    .isInstanceOf(ResponseStatusException.class).isNotInstanceOf(SmsRejectedException.class)
                    .hasMessageNotContaining("MYSECRET").hasNoCause();
        }
        server.verify();
    }

    @Test
    void followsGroupMessageCursorAndDistinguishesAcceptanceFromDelivery() {
        String url = API + "/messages/v4/groups/G4V123/messages?limit=500";
        server.expect(requestTo(url)).andRespond(withSuccess("""
                {"nextKey":"M4V987","messageList":{"m1":{"groupId":"G4V123","accountId":"12345678",
                "to":"01012345678","statusCode":"2000","status":"SENDING"}}}
                """, MediaType.APPLICATION_JSON));
        server.expect(requestTo(url + "&startKey=M4V987")).andRespond(withSuccess("""
                {"nextKey":null,"messageList":{"m2":{"groupId":"G4V123","accountId":"12345678",
                "to":"01099998888","statusCode":"4000","status":"COMPLETE"}}}
                """, MediaType.APPLICATION_JSON));
        assertThat(client.deliveries(credentials, "G4V123")).containsExactly(
                new SmsClient.Delivery("01012345678", "접수 완료"), new SmsClient.Delivery("01099998888", "발송 완료"));
        server.verify();
    }
}
