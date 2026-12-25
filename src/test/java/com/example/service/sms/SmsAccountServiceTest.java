package com.example.service.sms;

import com.example.config.SmsProperties;
import com.example.config.security.TenantContext;
import com.example.dto.SmsAccountRequest;
import com.example.entity.TeacherAcademyRole;
import com.example.entity.TeacherSmsAccount;
import com.example.exception.ForbiddenException;
import com.example.repository.TeacherSmsAccountRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.web.server.ResponseStatusException;

import java.util.Optional;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class SmsAccountServiceTest {
    @Mock TeacherSmsAccountRepository repository;
    @Mock SmsClient client;
    SmsSecretCipher cipher;
    SmsAccountService service;

    @BeforeEach
    void setUp() {
        SmsProperties properties = SmsSecretCipherTest.configuredProperties();
        properties.setEnabled(true);
        cipher = new SmsSecretCipher(properties);
        service = new SmsAccountService(repository, cipher, properties, client);
        TenantContext.set(11L, 1L, TeacherAcademyRole.TEACHER);
    }

    @AfterEach
    void tearDown() { TenantContext.clear(); }

    @Test
    void connectUsesVerifiedAccountAndEncryptsBothKeys() {
        when(repository.findLockedByTeacherId(11L)).thenReturn(Optional.empty());
        when(client.verifyAccount(any())).thenReturn("org123");
        var status = service.connect(new SmsAccountRequest("my-api-key", "secret-key", "02-123-4567"));

        ArgumentCaptor<TeacherSmsAccount> saved = ArgumentCaptor.forClass(TeacherSmsAccount.class);
        verify(repository).saveAndFlush(saved.capture());
        TeacherSmsAccount account = saved.getValue();
        assertThat(account.getTeacherId()).isEqualTo(11L);
        assertThat(account.getEncryptedApiKey()).doesNotContain("my-api-key", "secret-key");
        assertThat(status.userId()).isEqualTo("org123");
        when(repository.findByTeacherId(11L)).thenReturn(Optional.of(account));
        assertThat(service.credentials().apiKey()).isEqualTo("my-api-key");
        assertThat(service.credentials().apiSecret()).isEqualTo("secret-key");
        assertThat(account.getRevision()).isNotBlank();
        assertThat(status.connected()).isTrue();
        assertThat(status.sender()).isEqualTo("021234567");
        verify(client).verifyAccount(argThat(c -> c.teacherId().equals(11L) && c.sender().equals("021234567")));
        verifyNoMoreInteractions(client);
    }

    @Test
    void internationalMobileInputIsVerifiedAndStoredInDomesticFormat() {
        when(client.verifyAccount(any())).thenReturn("org123");
        var status = service.connect(new SmsAccountRequest("key", "secret", "+82 (0)10 1234 5678"));
        assertThat(status.sender()).isEqualTo("01012345678");
        verify(client).verifyAccount(argThat(c -> c.sender().equals("01012345678")));
    }

    @Test
    void credentialsAreAlwaysScopedToCurrentTeacherEvenForAcademyAdmin() {
        TeacherSmsAccount account = account(11L);
        when(repository.findByTeacherId(11L)).thenReturn(Optional.of(account));
        assertThat(service.credentials().apiSecret()).isEqualTo("secret-key");

        TenantContext.set(12L, 1L, TeacherAcademyRole.ACADEMY_ADMIN);
        when(repository.findByTeacherId(12L)).thenReturn(Optional.empty());
        assertThatThrownBy(service::credentials).isInstanceOf(ResponseStatusException.class);
        verify(repository).findByTeacherId(12L);
        verifyNoInteractions(client);
    }

    @Test
    void sharingProviderAccountIsRejectedEvenWithDifferentKeys() {
        when(client.verifyAccount(any())).thenReturn("teacher");
        when(repository.existsByUserIdIgnoreCaseAndTeacherIdNot("teacher", 11L)).thenReturn(true);
        assertThatThrownBy(() -> service.connect(new SmsAccountRequest("different-api-key", "secret-key", "021234567")))
                .isInstanceOf(ResponseStatusException.class);
        verify(repository, never()).saveAndFlush(any());
    }

    @Test
    void disconnectErasesSecretAndInvalidatesPreparedRevision() {
        TeacherSmsAccount account = account(11L);
        when(repository.findLockedByTeacherId(11L)).thenReturn(Optional.of(account));
        service.disconnect();
        assertThat(account.isConnected()).isFalse();
        assertThat(account.getEncryptedApiKey()).isNull();
        assertThat(account.getUserId()).isNull();
        assertThat(account.getSender()).isNull();
        assertThat(account.getRevision()).isNotEqualTo("original-revision");
        verifyNoInteractions(client);
    }

    @Test
    void reconnectRotatesRevisionSoPreparedBatchCannotSwitchPayer() {
        TeacherSmsAccount account = account(11L);
        when(repository.findLockedByTeacherId(11L)).thenReturn(Optional.of(account));
        when(client.verifyAccount(any())).thenReturn("another-account");
        service.connect(new SmsAccountRequest("another-account", "another-secret", "021234567"));
        assertThat(account.getRevision()).isNotEqualTo("original-revision");
        assertThat(account.getUserId()).isEqualTo("another-account");
    }

    @Test
    void previousProviderSecretsCannotBeUsedWithSolapi() {
        var account = account(11L);
        account.setEncryptedApiKey(cipher.encrypt(11L, "legacy"));
        when(repository.findByTeacherId(11L)).thenReturn(Optional.of(account));
        assertThat(service.status().connected()).isFalse();
        assertThatThrownBy(service::credentials).isInstanceOf(ResponseStatusException.class);
        verifyNoInteractions(client);
    }

    @Test
    void invalidOrMissingSecretDoesNotReachProvider() {
        assertThatThrownBy(() -> service.connect(new SmsAccountRequest("key", null, "021234567")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.connect(new SmsAccountRequest("key\ninvalid", "secret", "021234567")))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(client, repository);
    }

    @Test
    void missingMasterKeyShowsUnavailableAndCannotCallProvider() {
        SmsProperties properties = new SmsProperties();
        properties.setEnabled(true);
        service = new SmsAccountService(repository, new SmsSecretCipher(properties), properties, client);
        when(repository.findByTeacherId(11L)).thenReturn(Optional.empty());
        assertThat(service.status().available()).isFalse();
        assertThatThrownBy(service::credentials).isInstanceOf(ResponseStatusException.class);
        verifyNoInteractions(client);
    }

    @Test
    void studentCannotUseTeacherBilling() {
        TenantContext.setStudent(11L, 1L);
        assertThatThrownBy(service::status).isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(service::credentials).isInstanceOf(ForbiddenException.class);
        verifyNoInteractions(repository, client);
    }

    @Test
    void assistantCanOnlyDecryptTheirOwnAccount() {
        TenantContext.set(12L, 1L, TeacherAcademyRole.ASSISTANT);
        when(repository.findByTeacherId(12L)).thenReturn(Optional.empty(), Optional.of(account(12L)));
        assertThatThrownBy(service::credentials).isInstanceOf(ResponseStatusException.class);
        assertThat(service.credentials().teacherId()).isEqualTo(12L);
        verify(repository, never()).findByTeacherId(11L);
        verifyNoInteractions(client);
    }

    private TeacherSmsAccount account(Long teacherId) {
        TeacherSmsAccount account = new TeacherSmsAccount();
        account.setId(100L);
        account.setTeacherId(teacherId);
        account.setUserId("teacher");
        account.setEncryptedApiKey("solapi:" + cipher.encrypt(teacherId, "key\nsecret-key"));
        account.setSender("021234567");
        account.setRevision("original-revision");
        account.setConnected(true);
        return account;
    }
}
