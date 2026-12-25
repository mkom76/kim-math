package com.example.service.sms;

import com.example.config.SmsProperties;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.util.Base64;

import static org.assertj.core.api.Assertions.*;

class SmsSecretCipherTest {
    static SmsProperties configuredProperties() {
        SmsProperties properties = new SmsProperties();
        properties.setEncryptionKey(Base64.getEncoder().encodeToString(new byte[32]));
        return properties;
    }

    @Test
    void authenticatesTeacherAndUsesRandomNonce() {
        SmsSecretCipher cipher = new SmsSecretCipher(configuredProperties());
        String encrypted = cipher.encrypt(11L, "secret-key");

        assertThat(encrypted).doesNotContain("secret-key");
        assertThat(cipher.decrypt(11L, encrypted)).isEqualTo("secret-key");
        assertThat(cipher.encrypt(11L, "secret-key")).isNotEqualTo(encrypted);
        assertThatThrownBy(() -> cipher.decrypt(12L, encrypted))
                .isInstanceOf(ResponseStatusException.class).hasMessageNotContaining("secret-key");
    }

    @Test
    void rejectsTamperedCiphertextAndChangedMasterKey() {
        SmsSecretCipher cipher = new SmsSecretCipher(configuredProperties());
        String encrypted = cipher.encrypt(11L, "secret-key");
        byte[] payload = Base64.getDecoder().decode(encrypted.substring(3));
        payload[payload.length - 1] ^= 1;
        String tampered = "v1:" + Base64.getEncoder().encodeToString(payload);
        assertThatThrownBy(() -> cipher.decrypt(11L, tampered)).isInstanceOf(ResponseStatusException.class);

        SmsProperties changed = configuredProperties();
        byte[] otherKey = new byte[32];
        otherKey[0] = 1;
        changed.setEncryptionKey(Base64.getEncoder().encodeToString(otherKey));
        assertThatThrownBy(() -> new SmsSecretCipher(changed).decrypt(11L, encrypted))
                .isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void absentOrInvalidMasterKeyDisablesSmsWithoutStartupFailure() {
        SmsProperties properties = new SmsProperties();
        assertThat(new SmsSecretCipher(properties).isAvailable()).isFalse();
        properties.setEncryptionKey("invalid");
        SmsSecretCipher cipher = new SmsSecretCipher(properties);
        assertThat(cipher.isAvailable()).isFalse();
        assertThatThrownBy(() -> cipher.encrypt(11L, "secret-key"))
                .isInstanceOf(ResponseStatusException.class).hasMessageNotContaining("secret-key");
    }

    @Test
    void credentialStringDoesNotExposeSecretOrSender() {
        assertThat(new SmsCredentials(1L, 11L, "r", "username", "secret-key", "api-secret", "01012345678").toString())
                .doesNotContain("secret-key", "api-secret", "username", "01012345678");
    }
}
