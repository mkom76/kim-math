package com.example.service.sms;

import com.example.config.security.TenantContext;
import com.example.dto.SmsBatchDto;
import com.example.dto.SmsBatchSummary;
import com.example.dto.SmsPreviewRequest;
import com.example.entity.*;
import com.example.exception.ForbiddenException;
import com.example.repository.ClassAssistantRepository;
import com.example.repository.ClassAssistantRepository.SmsAssignment;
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

import java.math.BigDecimal;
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
    private final ClassAssistantRepository assignments;
    private final AuthorizationService authorization;
    private final SmsAccountService accounts;
    private final SmsClient client;
    private final EntityManager em;
    private final TransactionTemplate tx;
    private static final String DIRECT = "DIRECT";
    private static final String MOBILE = "010[0-9]{8}|01[16789][0-9]{7,8}";
    private static final Charset SMS_CHARSET = Charset.forName("EUC-KR");

    public SmsBatchService(SmsBatchRepository batches,
            StudentRepository students, ClassAssistantRepository assignments,
            AuthorizationService authorization, SmsAccountService accounts, SmsClient client,
            EntityManager em, PlatformTransactionManager manager) {
        this.batches = batches;
        this.students = students;
        this.assignments = assignments;
        this.authorization = authorization;
        this.accounts = accounts;
        this.client = client;
        this.em = em;
        this.tx = new TransactionTemplate(manager);
        // Reads after the student locks must see edits committed while waiting for the lock.
        this.tx.setIsolationLevel(TransactionTemplate.ISOLATION_READ_COMMITTED);
    }

    public SmsBatchDto preview(SmsPreviewRequest request) {
        var ctx = teacher();
        checkPurpose(request.purpose());
        if ((ctx.role() == TeacherAcademyRole.ASSISTANT) != (request.assistantClassId() != null)) {
            throw new ForbiddenException("조교는 배정된 반을 하나 선택해 주세요.");
        }
        if (DIRECT.equals(request.purpose()) && request.studentIds().isEmpty() && !request.phones().isEmpty()) {
            List<String> phones = request.phones().stream().map(SmsBatchService::directPhone).distinct().toList();
            return prepare(ctx, new SmsPreviewRequest(request.requestId(), List.of(), DIRECT, request.message(), phones));
        }
        if ("GENERAL".equals(request.purpose()) && !request.studentIds().isEmpty() && request.phones().isEmpty()) {
            return prepare(ctx, request);
        }
        throw new IllegalArgumentException("학생 선택 또는 번호 직접 입력 중 한 가지 방법으로 수신자를 지정해 주세요.");
    }

    private SmsBatchDto prepare(TenantContext.Context ctx, SmsPreviewRequest request) {
        int bytes = messageBytes(request.message());
        Prepared prepared = tx.execute(ignored -> {
            var assignment = request.assistantClassId() == null ? null : assignment(ctx, request.assistantClassId());
            Long payer = assignment == null ? ctx.teacherId() : assignment.getOwnerId();
            var credentials = accounts.credentialsFor(payer, true);
            String hash = requestHash(request, ctx.academyId());
            var existing = batches.findByTeacherIdAndRequestId(ctx.teacherId(), request.requestId());
            if (existing.isPresent()) {
                if (!hash.equals(existing.get().getRequestHash())) {
                    throw conflict("같은 요청 번호로 다른 문자를 준비할 수 없습니다. 새로 미리보기 해주세요.");
                }
                if (assignment != null) checkAccount(existing.get(), credentials);
                return new Prepared(SmsBatchDto.from(existing.get()), assignment, credentials);
            }
            SmsBatch batch = new SmsBatch();
            batch.setTeacherId(ctx.teacherId());
            batch.setAssistantClassId(request.assistantClassId());
            batch.setAcademyId(ctx.academyId());
            batch.setAccountId(credentials.accountId());
            batch.setAccountRevision(credentials.revision());
            batch.setRequestId(request.requestId());
            batch.setRequestHash(hash);
            batch.setPurpose(request.purpose());
            batch.setStatus("DRAFT");
            batch.setSender(credentials.sender());
            batch.setCreatedAt(LocalDateTime.now());
            batch.setMessageType(bytes > 90 ? "LMS" : "SMS");
            if (DIRECT.equals(request.purpose())) {
                var contacts = directContacts(batch.getAcademyId(), request.phones());
                for (String phone : request.phones()) {
                    var contact = contacts.get(phone);
                    SmsRecipient recipient = new SmsRecipient();
                    recipient.setBatch(batch);
                    recipient.setStudentName("직접 입력");
                    if (contact != null) {
                        recipient.setStudentId(contact.studentId());
                        recipient.setContactId(contact.contactId());
                    }
                    recipient.setPhone(phone);
                    recipient.setText(request.message());
                    batch.getRecipients().add(recipient);
                }
                return new Prepared(SmsBatchDto.from(batches.saveAndFlush(batch)), assignment, credentials);
            }
            Set<String> seenPhones = new HashSet<>();
            for (Student student : lockStudents(request.studentIds(), request.assistantClassId())) {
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
            return new Prepared(SmsBatchDto.from(batches.saveAndFlush(batch)), assignment, credentials);
        });
        var dto = prepared.dto();
        if (prepared.assignment() == null || !"DRAFT".equals(dto.status())) return dto;
        BigDecimal cost = BigDecimal.ZERO;
        if (!dto.recipients().isEmpty()) {
            // Never hold database locks while calling the provider or expose the owner's balance.
            var rates = client.remain(prepared.credentials());
            var price = "SMS".equals(dto.messageType()) ? rates.smsPrice() : rates.lmsPrice();
            cost = price.multiply(BigDecimal.valueOf(dto.recipients().size()));
        }
        return dto.withBilling(new SmsBatchDto.Billing(prepared.assignment().getOwnerName(),
                prepared.assignment().getClassName(), cost));
    }

    private record Prepared(SmsBatchDto dto, SmsAssignment assignment, SmsCredentials credentials) {}

    private SmsAssignment assignment(TenantContext.Context ctx, Long classId) {
        return assignments.lockSmsAssignment(classId, ctx.teacherId(), ctx.academyId())
                .orElseThrow(() -> new ForbiddenException("배정된 진행 중인 반과 담당 선생님을 확인해 주세요."));
    }

    private static GuardianContact primaryContact(Student student) {
        return student.getGuardianContacts().stream().filter(GuardianContact::isPrimary).findFirst().orElse(null);
    }

    private static String exclusion(Student student, GuardianContact primary) {
        if (student.getWithdrawnAt() != null) return "퇴원한 학생";
        if (student.getStatus() != StudentStatus.ACTIVE) return "학생 계정 비활성";
        if (primary == null || normalizePhone(primary.getPhone()).isEmpty()) return "대표번호 미등록";
        if (!primary.isSmsEnabled()) return "대표 보호자 문자 수신 꺼짐";
        if (!normalizePhone(primary.getPhone()).matches(MOBILE)) {
            return "대표 휴대폰 번호 확인 필요";
        }
        return null;
    }

    public SmsBatchDto send(Long id) {
        SmsCredentials credentials = tx.execute(ignored -> {
            SmsBatch batch = owned(id, true);
            if (!"DRAFT".equals(batch.getStatus())) return null;
            requireSendable(batch.isTestMode(), batch.getPurpose());
            return batchCredentials(batch);
        });
        if (credentials == null) return get(id);
        SmsClient.Balance balance = client.remain(credentials);
        Outbound outbound = tx.execute(ignored -> claim(id, credentials, balance));
        if (outbound == null) return get(id);
        // The durable SENDING record commits before the HTTP request. No automatic send retry.
        try {
            var result = client.sendMass(outbound.credentials(), outbound.messages(), outbound.type());
            if (result.successCount() + result.errorCount() != outbound.messages().size()
                    || result.successCount() < 0 || result.errorCount() < 0
                    || (result.successCount() > 0 && (result.messageId() == null || result.messageId().isBlank()))) {
                finish(id, "UNKNOWN", result.messageId(), "접수 결과가 불명확합니다. 솔라피 내역을 확인해주세요.");
            } else {
                String status = result.successCount() == 0 ? "FAILED"
                        : result.errorCount() > 0 ? "PARTIAL"
                        : "ACCEPTED";
                String counts = "접수 " + result.successCount() + "건 / 접수 실패 " + result.errorCount() + "건";
                finish(id, status, result.messageId(), counts + ". 접수는 수신 완료와 다릅니다.", result.rejectedPhones());
            }
        } catch (SmsRejectedException rejected) {
            finish(id, "FAILED", null, rejected.getReason());
        } catch (RuntimeException unknown) {
            // Includes timeout, dropped connection, malformed response, or failure to save the result.
            finish(id, "UNKNOWN", null, "접수 여부를 확인하지 못했습니다. 중복 발송 방지를 위해 솔라피 내역을 먼저 확인해주세요.");
        }
        return get(id);
    }

    private Outbound claim(Long id, SmsCredentials expected, SmsClient.Balance balance) {
        SmsBatch batch = owned(id, true);
        if (!"DRAFT".equals(batch.getStatus())) return null;
        TeacherSmsAccount account = em.find(TeacherSmsAccount.class, expected.accountId(), LockModeType.PESSIMISTIC_WRITE);
        em.refresh(account);
        SmsCredentials current = batchCredentials(batch);
        if (!current.accountId().equals(expected.accountId()) || !current.revision().equals(expected.revision())) {
            throw conflict("연결된 문자 계정이 변경되었습니다. 새로 미리보기 해주세요.");
        }
        requireSendable(batch.isTestMode(), batch.getPurpose());
        if (batch.getCreatedAt().isBefore(LocalDateTime.now().minusMinutes(15))) {
            throw conflict("미리보기 유효시간이 지났습니다. 새로 미리보기 해주세요.");
        }
        List<SmsClient.OutgoingMessage> messages = DIRECT.equals(batch.getPurpose())
                ? directMessages(batch) : guardianMessages(batch);
        long remaining = "SMS".equals(batch.getMessageType()) ? balance.smsRemaining() : balance.lmsRemaining();
        if (remaining < messages.size()) {
            throw conflict(batch.getAssistantClassId() == null ? "문자 잔액이 부족합니다. 솔라피에서 충전해주세요."
                    : "문자 잔액이 부족합니다. 담당 선생님께 충전을 요청해 주세요.");
        }
        batch.setStatus("SENDING");
        batch.setSentAt(LocalDateTime.now());
        batches.flush();
        return new Outbound(current, messages, batch.getMessageType());
    }

    private void checkPurpose(String purpose) {
        if (DIRECT.equals(purpose) && !authorization.hasGuardianManagementRole()) {
            throw new ForbiddenException("조교는 배정된 반의 대표 보호자에게만 문자를 보낼 수 있습니다.");
        }
    }

    // A preview saved by a previous build must never turn into a billable request.
    private void requireSendable(boolean testMode, String purpose) {
        checkPurpose(purpose);
        if (testMode || !("GENERAL".equals(purpose) || DIRECT.equals(purpose))) {
            throw conflict("이전 버전의 미리보기로는 발송할 수 없습니다. 새로 미리보기 해주세요.");
        }
    }

    private static String directPhone(String value) {
        String phone = normalizePhone(value);
        if (!phone.matches(MOBILE)) throw new IllegalArgumentException("수신번호를 확인해 주세요. 국내 휴대폰 번호만 입력할 수 있습니다.");
        return phone;
    }

    private record ContactRef(Long studentId, String contactId) {}

    // Direct entry must not override a known guardian's preferences or the teacher's scope.
    private Map<String, ContactRef> directContacts(Long academyId, List<String> phones) {
        List<String> digits = new ArrayList<>(phones);
        for (String phone : phones) digits.add("82" + phone.substring(1));
        List<Long> ids = students.findStudentIdsByGuardianPhones(academyId, digits);
        if (ids.isEmpty()) return Map.of();
        Set<String> requested = new HashSet<>(phones);
        Map<String, ContactRef> contacts = new HashMap<>();
        for (Student student : lockStudents(ids, null)) {
            for (GuardianContact contact : student.getGuardianContacts()) {
                String phone = normalizePhone(contact.getPhone());
                if (!requested.contains(phone)) continue;
                if (exclusion(student, contact) != null) {
                    throw conflict("문자 수신이 꺼져 있거나 발송할 수 없는 보호자 번호가 포함되어 있습니다.");
                }
                contacts.putIfAbsent(phone, new ContactRef(student.getId(), contact.getId()));
            }
        }
        return contacts;
    }

    private List<SmsClient.OutgoingMessage> directMessages(SmsBatch batch) {
        var recipients = batch.getRecipients();
        if (recipients.isEmpty()) throw conflict("직접 입력한 수신자가 변경되었습니다. 다시 미리보기 해주세요.");
        List<String> phones = recipients.stream().map(r -> directPhone(r.getPhone())).toList();
        String text = recipients.getFirst().getText();
        var snapshot = new SmsPreviewRequest(batch.getRequestId(), List.of(), DIRECT, text, phones);
        if (!batch.getRequestHash().equals(requestHash(snapshot, batch.getAcademyId()))
                || !batch.getMessageType().equals(messageBytes(text) > 90 ? "LMS" : "SMS")) {
            throw conflict("수신번호나 내용이 변경되었습니다. 다시 미리보기 해주세요.");
        }
        var contacts = directContacts(batch.getAcademyId(), phones);
        for (SmsRecipient recipient : recipients) {
            ContactRef saved = recipient.getStudentId() == null ? null
                    : new ContactRef(recipient.getStudentId(), recipient.getContactId());
            if (!Objects.equals(saved, contacts.get(recipient.getPhone()))) {
                throw conflict("보호자 연락처가 변경되었습니다. 다시 미리보기 해주세요.");
            }
        }
        return phones.stream().map(phone -> new SmsClient.OutgoingMessage(phone, text)).toList();
    }

    private List<SmsClient.OutgoingMessage> guardianMessages(SmsBatch batch) {
        var recipients = batch.getRecipients().stream().filter(r -> r.getSkipReason() == null).toList();
        if (recipients.isEmpty()) throw new IllegalArgumentException("발송할 수 있는 대표번호가 없습니다.");
        // A purge or account merge may have removed or reassigned rows since preview.
        var snapshot = new SmsPreviewRequest(batch.getRequestId(),
                batch.getRecipients().stream().map(SmsRecipient::getStudentId).toList(),
                batch.getPurpose(), recipients.getFirst().getText(), List.of(), batch.getAssistantClassId());
        if (!batch.getRequestHash().equals(requestHash(snapshot, batch.getAcademyId()))) {
            throw conflict("학생 목록이 변경되었습니다. 다시 미리보기 해주세요.");
        }
        var selected = lockStudents(recipients.stream().map(SmsRecipient::getStudentId).toList(), batch.getAssistantClassId());
        var byId = selected.stream().collect(Collectors.toMap(Student::getId, s -> s));
        Set<String> seen = new HashSet<>();
        List<SmsClient.OutgoingMessage> messages = new ArrayList<>();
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
            messages.add(new SmsClient.OutgoingMessage(recipient.getPhone(), recipient.getText()));
        }
        return messages;
    }

    private void finish(Long id, String status, String messageId, String note) {
        finish(id, status, messageId, note, Set.of());
    }

    private void finish(Long id, String status, String messageId, String note, Set<String> rejectedPhones) {
        tx.executeWithoutResult(ignored -> {
            // Persist the provider result even if the assignment changed during the HTTP call.
            SmsBatch batch = locked(id);
            batch.setStatus(status);
            batch.setProviderMessageId(messageId);
            batch.setNote(note);
            for (SmsRecipient recipient : batch.getRecipients()) {
                if (recipient.getPhone() != null && rejectedPhones.contains(recipient.getPhone())) {
                    recipient.setDeliveryState("접수 실패");
                }
            }
        });
    }

    public SmsBatchDto get(Long id) {
        return tx.execute(ignored -> SmsBatchDto.from(owned(id, false)));
    }

    public List<SmsBatchSummary> list() {
        var ctx = teacher();
        return batches.history(ctx.teacherId(), ctx.academyId(),
                ctx.role() == TeacherAcademyRole.ASSISTANT, LocalDateTime.now().minusMinutes(1), PageRequest.of(0, 50));
    }

    public SmsBatchDto refresh(Long id) {
        SmsBatchDto batch = get(id);
        if (batch.testMode() || batch.providerMessageId() == null) return batch;
        SmsCredentials credentials = tx.execute(ignored -> batchCredentials(owned(id, false)));
        var deliveries = client.deliveries(credentials, batch.providerMessageId());
        return tx.execute(ignored -> {
            SmsBatch stored = owned(id, false);
            for (SmsRecipient recipient : stored.getRecipients()) {
                if (recipient.getSkipReason() != null || "접수 실패".equals(recipient.getDeliveryState())) continue;
                var matching = deliveries.stream()
                        .filter(d -> recipient.getPhone().equals(normalizePhone(d.phone())))
                        .toList();
                List<String> states = matching.stream().map(SmsClient.Delivery::state)
                        .filter(Objects::nonNull).distinct().toList();
                if (states.size() == 1) recipient.setDeliveryState(states.get(0).substring(0, Math.min(100, states.get(0).length())));
                else if (states.size() > 1) recipient.setDeliveryState("같은 번호의 개별 결과는 솔라피에서 확인해주세요.");
            }
            return SmsBatchDto.from(stored);
        });
    }

    private SmsBatch locked(Long id) {
        var batch = batches.findLockedById(id)
                .orElseThrow(() -> new ForbiddenException("문자 내역에 접근할 수 없습니다."));
        // OSIV can retain an earlier DRAFT across transactions in the same request.
        em.refresh(batch);
        return batch;
    }

    private SmsBatch owned(Long id, boolean sending) {
        var ctx = teacher();
        SmsBatch batch = locked(id);
        boolean actor = ctx.teacherId().equals(batch.getTeacherId());
        if (!ctx.academyId().equals(batch.getAcademyId()) || (sending && !actor)) {
            throw new ForbiddenException("본인의 현재 학원 문자만 발송할 수 있습니다.");
        }
        Long payer = ctx.teacherId();
        if (ctx.role() == TeacherAcademyRole.ASSISTANT) {
            if (!actor || batch.getAssistantClassId() == null) {
                throw new ForbiddenException("배정된 반에서 직접 작성한 문자만 확인할 수 있습니다.");
            }
            payer = assignment(ctx, batch.getAssistantClassId()).getOwnerId();
        } else if (sending && batch.getAssistantClassId() != null) {
            throw new ForbiddenException("조교가 작성한 문자는 해당 조교만 발송할 수 있습니다.");
        }
        if (!payer.equals(em.find(TeacherSmsAccount.class, batch.getAccountId()).getTeacherId())) {
            throw new ForbiddenException("발송 계정이 다릅니다. 반 담당자를 확인해 주세요.");
        }
        markStale(batch);
        return batch;
    }

    private SmsCredentials batchCredentials(SmsBatch batch) {
        Long payer = em.find(TeacherSmsAccount.class, batch.getAccountId()).getTeacherId();
        var credentials = accounts.credentialsFor(payer, false);
        checkAccount(batch, credentials);
        return credentials;
    }

    private static void checkAccount(SmsBatch batch, SmsCredentials credentials) {
        if (!batch.getAccountId().equals(credentials.accountId())
                || !batch.getAccountRevision().equals(credentials.revision())) {
            throw conflict("DRAFT".equals(batch.getStatus()) ? "연결된 문자 계정이 변경되었습니다. 새로 미리보기 해주세요."
                    : "발송 당시 계정 연결이 변경되어 솔라피 사이트에서 결과를 확인해주세요.");
        }
    }

    private void markStale(SmsBatch batch) {
        if ("SENDING".equals(batch.getStatus()) && batch.getSentAt() != null
                && batch.getSentAt().isBefore(LocalDateTime.now().minusMinutes(1))) {
            batch.setStatus("UNKNOWN");
            batch.setNote("솔라피 내역에서 접수 여부를 확인해 주세요.");
        }
    }

    private List<Student> lockStudents(List<Long> ids, Long assistantClassId) {
        List<Long> unique = ids.stream().distinct().sorted().toList();
        List<Student> locked = students.findAllLockedById(unique);
        if (locked.size() != unique.size()) throw new ForbiddenException("학생에 접근할 수 없습니다.");
        authorization.assertCanSendSms(locked, assistantClassId);
        return locked;
    }

    private TenantContext.Context teacher() {
        if (!authorization.hasSmsRole()) throw new ForbiddenException("문자 발송 권한이 필요합니다.");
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
            String content = academyId + "|"
                    + (request.assistantClassId() == null ? "" : "class=" + request.assistantClassId() + "|")
                    + request.purpose() + "|"
                    + (DIRECT.equals(request.purpose()) ? request.phones() : request.studentIds().stream().distinct().sorted().toList())
                    + "|" + Objects.toString(request.message(), "");
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }

    private static ResponseStatusException conflict(String message) {
        return new ResponseStatusException(HttpStatus.CONFLICT, message);
    }

    private record Outbound(SmsCredentials credentials, List<SmsClient.OutgoingMessage> messages,
                            String type) {}
}
