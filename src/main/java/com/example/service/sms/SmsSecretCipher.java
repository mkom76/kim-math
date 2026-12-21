package com.example.service.sms;

import com.example.config.SmsProperties;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;

@Component
public class SmsSecretCipher {
    private final SecretKeySpec key;
    private final SecureRandom random = new SecureRandom();

    public SmsSecretCipher(SmsProperties properties) {
        SecretKeySpec configuredKey = null;
        try {
            byte[] decoded = Base64.getDecoder().decode(properties.getEncryptionKey());
            if (decoded.length == 32) configuredKey = new SecretKeySpec(decoded, "AES");
        } catch (IllegalArgumentException ignored) {
            // Missing or invalid deployment settings disable SMS without blocking application startup.
        }
        key = configuredKey;
    }

    public boolean isAvailable() { return key != null; }

    public String encrypt(Long teacherId, String secret) {
        requireAvailable();
        byte[] nonce = new byte[12];
        random.nextBytes(nonce);
        try {
            Cipher cipher = cipher(Cipher.ENCRYPT_MODE, teacherId, nonce);
            byte[] encrypted = cipher.doFinal(secret.getBytes(StandardCharsets.UTF_8));
            return "v1:" + Base64.getEncoder().encodeToString(
                    ByteBuffer.allocate(nonce.length + encrypted.length).put(nonce).put(encrypted).array());
        } catch (GeneralSecurityException ex) {
            throw unavailable();
        }
    }

    public String decrypt(Long teacherId, String encrypted) {
        requireAvailable();
        try {
            if (encrypted == null || !encrypted.startsWith("v1:")) throw new IllegalArgumentException();
            byte[] data = Base64.getDecoder().decode(encrypted.substring(3));
            if (data.length < 28) throw new IllegalArgumentException();
            ByteBuffer buffer = ByteBuffer.wrap(data);
            byte[] nonce = new byte[12];
            buffer.get(nonce);
            byte[] payload = new byte[buffer.remaining()];
            buffer.get(payload);
            return new String(cipher(Cipher.DECRYPT_MODE, teacherId, nonce).doFinal(payload), StandardCharsets.UTF_8);
        } catch (GeneralSecurityException | IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "문자 연결 정보를 복호화할 수 없습니다. 계정을 다시 연결해 주세요.");
        }
    }

    public void requireAvailable() {
        if (!isAvailable()) throw unavailable();
    }

    private Cipher cipher(int mode, Long teacherId, byte[] nonce) throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(mode, key, new GCMParameterSpec(128, nonce));
        cipher.updateAAD(("kim-math:sms:v1:teacher:" + teacherId).getBytes(StandardCharsets.UTF_8));
        return cipher;
    }

    private ResponseStatusException unavailable() {
        return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                "문자 기능의 서버 설정이 필요합니다. 관리자에게 문의해 주세요.");
    }
}
