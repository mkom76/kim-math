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
    private final TeacherSmsAccountRepository repository;
    private final SmsSecretCipher cipher;
    private final SmsProperties properties;
    private final AligoClient client;

    @Transactional(readOnly = true)
    public SmsAccountStatus status() {
        return status(repository.findByTeacherId(teacherId()).orElse(null));
    }

    @Transactional
    public SmsAccountStatus connect(SmsAccountRequest request) {
        Long teacherId = teacherId();
        cipher.requireAvailable();
        String userId = request.userId().trim();
        String apiKey = request.apiKey().trim();
        String sender = request.sender().replaceAll("[-\\s]", "");
        if (userId.isBlank() || userId.length() > 100 || apiKey.isBlank() || apiKey.length() > 512
                || !sender.matches("[0-9]{8,16}")) {
            throw new IllegalArgumentException("알리고 ID, API Key, 발신번호를 확인해 주세요.");
        }
        if (repository.existsByUserIdIgnoreCaseAndTeacherIdNot(userId, teacherId)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "다른 선생님이 연결한 알리고 계정입니다.");
        }
        // A balance request validates the credentials without sending or charging for a message.
        client.remain(new SmsCredentials(null, teacherId, null, userId, apiKey, sender));
        TeacherSmsAccount account = repository.findLockedByTeacherId(teacherId).orElseGet(TeacherSmsAccount::new);
        account.setTeacherId(teacherId);
        account.setUserId(userId);
        account.setEncryptedApiKey(cipher.encrypt(teacherId, apiKey));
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
        Long teacherId = teacherId();
        cipher.requireAvailable();
        TeacherSmsAccount account = repository.findByTeacherId(teacherId)
                .filter(TeacherSmsAccount::isConnected)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT, "먼저 본인의 알리고 계정을 연결해 주세요."));
        return new SmsCredentials(account.getId(), teacherId, account.getRevision(),
                account.getUserId(), cipher.decrypt(teacherId, account.getEncryptedApiKey()), account.getSender());
    }

    @Transactional(readOnly = true)
    public AligoClient.Balance balance() {
        return client.remain(credentials());
    }

    private SmsAccountStatus status(TeacherSmsAccount account) {
        boolean connected = account != null && account.isConnected();
        return new SmsAccountStatus(cipher.isAvailable(), connected,
                connected ? account.getUserId() : null, connected ? account.getSender() : null,
                properties.isTestMode(), cipher.isAvailable() ? null : "문자 기능의 서버 설정이 필요합니다.");
    }

    private Long teacherId() {
        TenantContext.Context context = TenantContext.current();
        if (context == null || context.teacherId() == null
                || (context.role() != TeacherAcademyRole.TEACHER && context.role() != TeacherAcademyRole.ACADEMY_ADMIN)) {
            throw new ForbiddenException("선생님 인증이 필요합니다.");
        }
        return context.teacherId();
    }
}
