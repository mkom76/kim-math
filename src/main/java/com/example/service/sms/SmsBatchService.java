package com.example.service.sms;

import com.example.config.SmsProperties;
import com.example.config.security.TenantContext;
import com.example.dto.SmsBatchDto;
import com.example.dto.SmsBatchSummary;
import com.example.dto.SmsPreviewRequest;
import com.example.entity.*;
import com.example.exception.ForbiddenException;
import com.example.repository.SmsBatchRepository;
import com.example.repository.StudentRepository;
import com.example.service.AuthorizationService;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

@Service
public class SmsBatchService {
    private final SmsBatchRepository batches;
    private final StudentRepository students;
    private final AuthorizationService authorization;
    private final SmsAccountService accounts;
    private final AligoClient client;
    private final SmsProperties properties;
    private final EntityManager em;
    private final TransactionTemplate tx;
    private static final Charset SMS_CHARSET = Charset.forName("EUC-KR");

    public SmsBatchService(SmsBatchRepository batches,
            StudentRepository students,
            AuthorizationService authorization, SmsAccountService accounts, AligoClient client,
            SmsProperties properties, EntityManager em, PlatformTransactionManager manager) {
        this.batches = batches;
        this.students = students;
        this.authorization = authorization;
        this.accounts = accounts;
        this.client = client;
        this.properties = properties;
        this.em = em;
        this.tx = new TransactionTemplate(manager);
        // Reads after the student locks must see edits committed while waiting for the lock.
        this.tx.setIsolationLevel(TransactionTemplate.ISOLATION_READ_COMMITTED);
    }

    public SmsBatchDto preview(SmsPreviewRequest request) {
        var ctx = teacher();
        int bytes = messageBytes(request.message());
        // Serializing preparation on the personal account also makes duplicate request IDs safe.
        return tx.execute(ignored -> {
            var initial = accounts.credentials();
            TeacherSmsAccount account = em.find(TeacherSmsAccount.class, initial.accountId(), LockModeType.PESSIMISTIC_WRITE);
            em.refresh(account);
            var credentials = accounts.credentials();
            String hash = requestHash(request, ctx.academyId());
            var existing = batches.findByTeacherIdAndRequestId(ctx.teacherId(), request.requestId());
            if (existing.isPresent()) {
                if (!hash.equals(existing.get().getRequestHash())) {
                    throw conflict("같은 요청 번호로 다른 문자를 준비할 수 없습니다. 새로 미리보기 해주세요.");
                }
                return SmsBatchDto.from(existing.get());
            }
            SmsBatch batch = new SmsBatch();
            batch.setTeacherId(ctx.teacherId());
            batch.setAcademyId(ctx.academyId());
            batch.setAccountId(credentials.accountId());
            batch.setAccountRevision(credentials.revision());
            batch.setRequestId(request.requestId());
            batch.setRequestHash(hash);
            batch.setPurpose(request.purpose());
            batch.setStatus("DRAFT");
            batch.setSender(credentials.sender());
            batch.setTestMode(properties.isTestMode());
            batch.setCreatedAt(LocalDateTime.now());
            batch.setMessageType(bytes > 90 ? "LMS" : "SMS");
            Set<String> seenPhones = new HashSet<>();
            for (Student student : lockStudents(request.studentIds())) {
                SmsRecipient recipient = new SmsRecipient();
                recipient.setBatch(batch);
                recipient.setStudentId(student.getId());
                recipient.setStudentName(student.getName());
                batch.getRecipients().add(recipient);
                GuardianContact primary = primaryContact(student);
                String reason = exclusion(student, primary);
                if (reason != null) {
                    recipient.setSkipReason(reason);
                    continue;
                }
                String phone = normalizePhone(primary.getPhone());
                if (!seenPhones.add(phone)) {
                    recipient.setSkipReason("동일한 대표번호로 한 번만 발송");
                    continue;
                }
                recipient.setContactId(primary.getId());
                recipient.setPhone(phone);
                recipient.setText(request.message());
            }
            return SmsBatchDto.from(batches.saveAndFlush(batch));
        });
    }

    private static GuardianContact primaryContact(Student student) {
        return student.getGuardianContacts().stream().filter(GuardianContact::isPrimary).findFirst().orElse(null);
    }

    private static String exclusion(Student student, GuardianContact primary) {
        if (student.getWithdrawnAt() != null) return "퇴원한 학생";
        if (student.getStatus() != StudentStatus.ACTIVE) return "학생 계정 비활성";
        if (primary == null || normalizePhone(primary.getPhone()).isEmpty()) return "대표번호 미등록";
        if (!primary.isSmsEnabled()) return "대표 보호자 문자 수신 꺼짐";
        if (!normalizePhone(primary.getPhone()).matches("010[0-9]{8}|01[16789][0-9]{7,8}")) {
            return "대표 휴대폰 번호 확인 필요";
        }
        return null;
    }

    public SmsBatchDto send(Long id) {
        SmsBatchDto before = get(id);
        if (!"DRAFT".equals(before.status())) return before;
        SmsCredentials credentials = accounts.credentials();
        AligoClient.Balance balance = client.remain(credentials);
        Outbound outbound = tx.execute(ignored -> claim(id, credentials, balance));
        if (outbound == null) return get(id);
        // The durable SENDING record commits before the HTTP request. No automatic send retry.
        try {
            var result = client.sendMass(outbound.credentials(), outbound.messages(),
                    outbound.type(), outbound.testMode());
            if (result.successCount() + result.errorCount() != outbound.messages().size()
                    || result.successCount() < 0 || result.errorCount() < 0
                    || (result.successCount() > 0 && (result.messageId() == null || result.messageId().isBlank()))) {
                finish(id, "UNKNOWN", result.messageId(), "접수 결과가 불명확합니다. 알리고 내역을 확인해주세요.");
            } else {
                String status = result.successCount() == 0 ? "FAILED"
                        : result.errorCount() > 0 ? "PARTIAL"
                        : outbound.testMode() ? "TESTED" : "ACCEPTED";
                String counts = "접수 " + result.successCount() + "건 / 접수 실패 " + result.errorCount() + "건";
                finish(id, status, result.messageId(), outbound.testMode()
                        ? "테스트 " + counts : counts + ". 접수는 수신 완료와 다릅니다.");
            }
        } catch (AligoRejectedException rejected) {
            finish(id, "FAILED", null, "알리고가 요청을 거절했습니다. 계정·발신번호·잔액을 확인해주세요.");
        } catch (RuntimeException unknown) {
            // Includes timeout, dropped connection, malformed response, or failure to save the result.
            finish(id, "UNKNOWN", null, "접수 여부를 확인하지 못했습니다. 중복 발송 방지를 위해 알리고 내역을 먼저 확인해주세요.");
        }
        return get(id);
    }

    private Outbound claim(Long id, SmsCredentials expected, AligoClient.Balance balance) {
        SmsBatch batch = owned(id, true);
        if (!"DRAFT".equals(batch.getStatus())) return null;
        TeacherSmsAccount account = em.find(TeacherSmsAccount.class, expected.accountId(), LockModeType.PESSIMISTIC_WRITE);
        em.refresh(account);
        SmsCredentials current = accounts.credentials();
        if (!batch.getAccountId().equals(current.accountId())
                || !batch.getAccountRevision().equals(current.revision())
                || !current.revision().equals(expected.revision())) {
            throw conflict("연결된 문자 계정이 변경되었습니다. 새로 미리보기 해주세요.");
        }
        if (batch.isTestMode() != properties.isTestMode()) {
            throw conflict("발송 모드가 변경되었습니다. 새로 미리보기 해주세요.");
        }
        if (batch.getCreatedAt().isBefore(LocalDateTime.now().minusMinutes(15))) {
            throw conflict("미리보기 유효시간이 지났습니다. 새로 미리보기 해주세요.");
        }
        var recipients = batch.getRecipients().stream().filter(r -> r.getSkipReason() == null).toList();
        if (recipients.isEmpty()) throw new IllegalArgumentException("발송할 수 있는 대표번호가 없습니다.");
        // A purge or account merge may have removed or reassigned rows since preview.
        var snapshot = new SmsPreviewRequest(batch.getRequestId(),
                batch.getRecipients().stream().map(SmsRecipient::getStudentId).toList(),
                batch.getPurpose(), recipients.getFirst().getText());
        if (!batch.getRequestHash().equals(requestHash(snapshot, batch.getAcademyId()))) {
            throw conflict("학생 목록이 변경되었습니다. 다시 미리보기 해주세요.");
        }
        var selected = lockStudents(recipients.stream().map(SmsRecipient::getStudentId).toList());
        var byId = selected.stream().collect(Collectors.toMap(Student::getId, s -> s));
        Set<String> seen = new HashSet<>();
        List<AligoClient.OutgoingMessage> messages = new ArrayList<>();
        for (SmsRecipient recipient : recipients) {
            Student student = byId.get(recipient.getStudentId());
            GuardianContact primary = primaryContact(student);
            if (exclusion(student, primary) != null
                    || !primary.getId().equals(recipient.getContactId())
                    || !normalizePhone(primary.getPhone()).equals(recipient.getPhone())
                    || !seen.add(recipient.getPhone())) {
                throw conflict("대표 보호자 또는 문자 수신 설정이 변경되었습니다. 다시 미리보기 해주세요.");
            }
            messageBytes(recipient.getText());
            messages.add(new AligoClient.OutgoingMessage(recipient.getPhone(), recipient.getText()));
        }
        int remaining = "SMS".equals(batch.getMessageType()) ? balance.smsRemaining() : balance.lmsRemaining();
        if (!batch.isTestMode() && remaining < messages.size()) throw conflict("문자 잔액이 부족합니다. 알리고에서 충전해주세요.");
        batch.setStatus("SENDING");
        batch.setSentAt(LocalDateTime.now());
        batches.flush();
        return new Outbound(current, messages, batch.getMessageType(), batch.isTestMode());
    }

    private void finish(Long id, String status, String messageId, String note) {
        tx.executeWithoutResult(ignored -> {
            SmsBatch batch = owned(id, true);
            batch.setStatus(status);
            batch.setProviderMessageId(messageId);
            batch.setNote(note);
        });
    }

    public SmsBatchDto get(Long id) {
        return tx.execute(ignored -> SmsBatchDto.from(owned(id, true)));
    }

    public List<SmsBatchSummary> list() {
        var ctx = teacher();
        return batches.history(ctx.teacherId(), ctx.academyId(), LocalDateTime.now().minusMinutes(1), PageRequest.of(0, 50));
    }

    public SmsBatchDto refresh(Long id) {
        SmsBatchDto batch = get(id);
        if (batch.testMode() || batch.providerMessageId() == null) return batch;
        SmsCredentials credentials = accounts.credentials();
        tx.executeWithoutResult(ignored -> {
            SmsBatch stored = owned(id, false);
            if (!stored.getAccountId().equals(credentials.accountId())
                    || !stored.getAccountRevision().equals(credentials.revision())) {
                throw conflict("발송 당시 계정 연결이 변경되어 알리고 사이트에서 결과를 확인해주세요.");
            }
        });
        var deliveries = client.deliveries(credentials, batch.providerMessageId());
        return tx.execute(ignored -> {
            SmsBatch stored = owned(id, true);
            for (SmsRecipient recipient : stored.getRecipients()) {
                if (recipient.getSkipReason() != null) continue;
                var matching = deliveries.stream()
                        .filter(d -> recipient.getPhone().equals(normalizePhone(d.phone())))
                        .toList();
                List<String> states = matching.stream().map(AligoClient.Delivery::state)
                        .filter(Objects::nonNull).distinct().toList();
                if (states.size() == 1) recipient.setDeliveryState(states.get(0).substring(0, Math.min(100, states.get(0).length())));
                else if (states.size() > 1) recipient.setDeliveryState("같은 번호의 개별 결과는 알리고에서 확인해주세요.");
            }
            return SmsBatchDto.from(stored);
        });
    }

    private SmsBatch owned(Long id, boolean lock) {
        var ctx = teacher();
        SmsBatch batch = (lock ? batches.findLockedById(id) : batches.findById(id))
                .orElseThrow(() -> new ForbiddenException("문자 내역에 접근할 수 없습니다."));
        // OSIV can retain an earlier DRAFT from get() across transactions in the same request.
        // The lock must refresh that snapshot before deciding whether to send.
        if (lock) em.refresh(batch);
        if (!ctx.teacherId().equals(batch.getTeacherId()) || !ctx.academyId().equals(batch.getAcademyId())) {
            throw new ForbiddenException("본인의 현재 학원 문자 내역만 확인할 수 있습니다.");
        }
        if (lock) markStale(batch);
        return batch;
    }

    private void markStale(SmsBatch batch) {
        if ("SENDING".equals(batch.getStatus()) && batch.getSentAt() != null
                && batch.getSentAt().isBefore(LocalDateTime.now().minusMinutes(1))) {
            batch.setStatus("UNKNOWN");
            batch.setNote("알리고 내역에서 접수 여부를 확인해 주세요.");
        }
    }

    private List<Student> lockStudents(List<Long> ids) {
        List<Long> unique = ids.stream().distinct().sorted().toList();
        List<Student> locked = students.findAllLockedById(unique);
        if (locked.size() != unique.size()) throw new ForbiddenException("학생에 접근할 수 없습니다.");
        authorization.assertCanContactGuardians(locked);
        return locked;
    }

    private TenantContext.Context teacher() {
        if (!authorization.hasGuardianManagementRole()) throw new ForbiddenException("선생님 권한이 필요합니다.");
        return TenantContext.current();
    }

    private static int messageBytes(String text) {
        if (text == null || text.isBlank()) throw new IllegalArgumentException("문자 내용을 입력해주세요.");
        if (!SMS_CHARSET.newEncoder().canEncode(text)) throw new IllegalArgumentException("문자에서 지원하지 않는 이모지나 특수문자를 제거해주세요.");
        int bytes = text.getBytes(SMS_CHARSET).length;
        if (bytes > 2000) throw new IllegalArgumentException("문자 내용은 2,000바이트 이내로 입력해주세요.");
        return bytes;
    }

    private static String normalizePhone(String phone) {
        if (phone == null) return "";
        String normalized = phone.replaceAll("[\\s()\\-]", "");
        return normalized.startsWith("+82") ? "0" + normalized.substring(3) : normalized;
    }

    private static String requestHash(SmsPreviewRequest request, Long academyId) {
        try {
            String content = academyId + "|" + request.purpose() + "|"
                    + request.studentIds().stream().distinct().sorted().toList() + "|" + Objects.toString(request.message(), "");
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }

    private static ResponseStatusException conflict(String message) {
        return new ResponseStatusException(HttpStatus.CONFLICT, message);
    }

    private record Outbound(SmsCredentials credentials, List<AligoClient.OutgoingMessage> messages,
                            String type, boolean testMode) {}
}
