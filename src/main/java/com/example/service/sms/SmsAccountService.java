package com.example.service.sms;

import com.example.config.SmsProperties;
import com.example.config.security.TenantContext;
import com.example.dto.SmsAccountRequest;
import com.example.dto.SmsAccountStatus;
import com.example.entity.TeacherAcademyRole;
import com.example.entity.TeacherSmsAccount;
import com.example.exception.ForbiddenException;
import com.example.repository.TeacherSmsAccountRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.UUID;

@Service
@RequiredArgsConstructor
public class SmsAccountService {
    private static final String SOLAPI_PREFIX = "solapi:";
    private final TeacherSmsAccountRepository repository;
    private final SmsSecretCipher cipher;
    private final SmsProperties properties;
    private final SmsClient client;

    @Transactional(readOnly = true)
    public SmsAccountStatus status() {
        return status(repository.findByTeacherId(teacherId()).orElse(null));
    }

    @Transactional
    public SmsAccountStatus connect(SmsAccountRequest request) {
        Long teacherId = teacherId();
        requireAvailable();
        String apiKey = request.apiKey() == null ? "" : request.apiKey().strip();
        String secret = request.apiSecret() == null ? "" : request.apiSecret().strip();
        String sender = SmsCredentials.normalizeSender(request.sender());
        // Only safe header characters. These limits also fit the encrypted pair in VARCHAR(1024).
        if (!apiKey.matches("[a-zA-Z0-9_-]{1,100}") || !secret.matches("[!-~]{1,512}")
                || !sender.matches("[0-9]{8,16}")) {
            throw new IllegalArgumentException("솔라피 API Key, API Secret, 발신번호를 확인해 주세요.");
        }
        // Multiple keys can belong to one organization. Bind the verified billing ID, never a form value.
        String userId = client.verifyAccount(new SmsCredentials(null, teacherId, null, null, apiKey, secret, sender));
        if (repository.existsByUserIdIgnoreCaseAndTeacherIdNot(userId, teacherId)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "다른 선생님이 연결한 솔라피 계정입니다.");
        }
        TeacherSmsAccount account = repository.findLockedByTeacherId(teacherId).orElseGet(TeacherSmsAccount::new);
        account.setTeacherId(teacherId);
        account.setUserId(userId);
        account.setEncryptedApiKey(SOLAPI_PREFIX + cipher.encrypt(teacherId, apiKey + "\n" + secret));
        account.setSender(sender);
        account.setRevision(UUID.randomUUID().toString());
        account.setConnected(true);
        try {
            repository.saveAndFlush(account);
        } catch (DataIntegrityViolationException ex) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "계정 연결 상태가 변경되었습니다. 다시 확인해 주세요.");
        }
        return status(account);
    }

    @Transactional
    public void disconnect() {
        repository.findLockedByTeacherId(teacherId()).ifPresent(account -> {
            account.setConnected(false);
            account.setUserId(null);
            account.setEncryptedApiKey(null);
            account.setSender(null);
            account.setRevision(UUID.randomUUID().toString());
            repository.save(account);
        });
    }

    @Transactional(readOnly = true)
    public SmsCredentials credentials() {
        return credentialsFor(teacherId(), false);
    }

    // Batch callers must derive the payer from a verified class assignment or a stored batch.
    SmsCredentials credentialsFor(Long teacherId, boolean lock) {
        requireAvailable();
        var result = lock ? repository.findLockedByTeacherId(teacherId) : repository.findByTeacherId(teacherId);
        TeacherSmsAccount account = result.filter(this::isSolapiAccount)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT,
                        teacherId.equals(TenantContext.current().teacherId()) ? "먼저 본인의 솔라피 계정을 연결해 주세요."
                                : "담당 선생님의 솔라피 계정 연결이 필요합니다."));
        String encrypted = account.getEncryptedApiKey().substring(SOLAPI_PREFIX.length());
        String[] pair = cipher.decrypt(teacherId, encrypted).split("\n", 2);
        if (pair.length != 2) throw new ResponseStatusException(HttpStatus.CONFLICT, "솔라피 계정을 다시 연결해 주세요.");
        return new SmsCredentials(account.getId(), teacherId, account.getRevision(),
                account.getUserId(), pair[0], pair[1], account.getSender());
    }

    @Transactional(readOnly = true)
    public SmsClient.Balance balance() {
        return client.remain(credentials());
    }

    private boolean isSolapiAccount(TeacherSmsAccount account) {
        return account != null && account.isConnected() && account.getEncryptedApiKey() != null
                && account.getEncryptedApiKey().startsWith(SOLAPI_PREFIX);
    }

    private SmsAccountStatus status(TeacherSmsAccount account) {
        boolean connected = isSolapiAccount(account);
        boolean available = properties.isEnabled() && cipher.isAvailable();
        return new SmsAccountStatus(available, connected,
                connected ? account.getUserId() : null, connected ? account.getSender() : null,
                available ? null : "문자 기능의 서버 설정이 필요합니다.");
    }

    private void requireAvailable() {
        if (!properties.isEnabled()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "서버에서 문자 기능을 사용할 수 없습니다.");
        }
        cipher.requireAvailable();
    }

    private Long teacherId() {
        TenantContext.Context context = TenantContext.current();
        if (context == null || context.teacherId() == null || context.academyId() == null
                || (context.role() != TeacherAcademyRole.ASSISTANT && context.role() != TeacherAcademyRole.TEACHER && context.role() != TeacherAcademyRole.ACADEMY_ADMIN)) {
            throw new ForbiddenException("선생님 인증이 필요합니다.");
        }
        return context.teacherId();
    }
}
