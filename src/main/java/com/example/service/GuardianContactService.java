package com.example.service;

import com.example.config.security.TenantContext;
import com.example.dto.GuardianContactUpdateRequest.Item;
import com.example.dto.StudentEnrollmentDto;
import com.example.entity.GuardianContact;
import com.example.entity.GuardianContactChange;
import com.example.entity.Student;
import com.example.entity.StudentStatus;
import com.example.entity.TeacherAcademyRole;
import com.example.exception.ForbiddenException;
import com.example.repository.GuardianContactChangeRepository;
import com.example.repository.GuardianInvitationRepository;
import com.example.repository.StudentConsentRepository;
import com.example.repository.StudentRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.Objects;

@Service
@RequiredArgsConstructor
public class GuardianContactService {
    private final AuthorizationService authorization;
    private final StudentRepository students;
    private final StudentEnrollmentManagementService enrollments;
    private final GuardianInvitationRepository invitations;
    private final GuardianContactChangeRepository changes;
    private final StudentConsentRepository consents;
    private final StudentConsentIssuer consentIssuer;

    public record ReplacementLink(long studentId, String studentName, String token) {}
    public record Result(int updated, int revokedInvitations, List<ReplacementLink> consentLinks) {}
    public record Change(long teacherId, String changedFields, LocalDateTime changedAt) {}

    static boolean canManage(Student student, List<StudentEnrollmentDto> visible) {
        var ctx = TenantContext.current();
        if (ctx == null || student.getAcademy() == null || !student.getAcademy().getId().equals(ctx.academyId())
                || student.getWithdrawnAt() != null || student.getStatus() == StudentStatus.REVOKED) {
            return false;
        }
        return ctx.role() == TeacherAcademyRole.ACADEMY_ADMIN ||
                (ctx.role() == TeacherAcademyRole.TEACHER &&
                        visible.stream().anyMatch(StudentEnrollmentDto::isCanInviteGuardian));
    }

    private void requireAccess(Student student) {
        if (!canManage(student, enrollments.visibleEnrollments(student))) {
            throw unavailable();
        }
    }

    private static ForbiddenException unavailable() {
        return new ForbiddenException("관리할 수 없는 학생이 있습니다. 학생 목록을 새로고침해 주세요.");
    }

    @Transactional(readOnly = true)
    public List<Change> history(long studentId) {
        if (!authorization.hasGuardianManagementRole()) throw unavailable();
        requireAccess(students.findById(studentId).orElseThrow(GuardianContactService::unavailable));
        return changes.findTop10ByStudentIdOrderByIdDesc(studentId).stream()
                .map(c -> new Change(c.getTeacherId(), c.getChangedFields(), c.getChangedAt()))
                .toList();
    }

    @Transactional
    public Result update(List<Item> items) {
        if (!authorization.hasGuardianManagementRole()) throw unavailable();
        var byId = new HashMap<Long, Item>();
        for (Item item : items) {
            if (byId.put(item.studentId(), item) != null) {
                throw new IllegalArgumentException("중복된 학생 ID가 있습니다.");
            }
        }
        // The same student-first lock order is used during guardian signup and merges.
        var locked = students.findAllLockedById(byId.keySet().stream().sorted().toList());
        if (locked.size() != items.size()) throw unavailable();
        int updated = 0;
        int revoked = 0;
        var consentLinks = new ArrayList<ReplacementLink>();
        var now = LocalDateTime.now();
        for (Student student : locked) {
            requireAccess(student);
            Item item = byId.get(student.getId());
            if (!student.getName().strip().equals(item.studentName().strip())
                    || student.getGuardianContactVersion() != item.version()) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "학생 ID " + student.getId()
                        + "의 정보가 변경되었습니다. 목록을 새로고침한 뒤 다시 확인해 주세요.");
            }
            List<GuardianContact> before = student.getGuardianContacts();
            List<GuardianContact> after = validateContacts(item, before);
            if (after.isEmpty() && student.getStatus() == StudentStatus.PENDING_CONSENT) {
                throw new IllegalArgumentException("동의 대기 중인 학생은 대표 보호자가 필요합니다.");
            }
            var fields = changedFields(before, after);
            if (fields.isEmpty()) continue;

            if (!phones(before).equals(phones(after))) {
                revoked += invitations.revokeUnusedByStudentId(student.getId(), now);
            }
            String oldPhone = student.getParentPhone();
            String oldName = student.getParentName();
            before.clear();
            before.addAll(after);
            // Old consent pages must not display a newly designated primary contact.
            if ((!digits(oldPhone).equals(digits(student.getParentPhone()))
                    || !Objects.equals(oldName, student.getParentName()))
                    && consents.revokePendingLinks(student.getId()) > 0
                    && student.getStatus() == StudentStatus.PENDING_CONSENT) {
                consentLinks.add(new ReplacementLink(student.getId(), student.getName(), consentIssuer.issue(student, now)));
            }
            student.setGuardianContactVersion(student.getGuardianContactVersion() + 1);
            changes.save(new GuardianContactChange(student.getId(), TenantContext.current().teacherId(),
                    String.join(", ", fields), now));
            updated++;
        }
        return new Result(updated, revoked, consentLinks);
    }

    private static List<GuardianContact> validateContacts(Item item, List<GuardianContact> existing) {
        var remaining = existing.stream().collect(Collectors.toMap(GuardianContact::getId, c -> c));
        for (String id : item.removedIds()) {
            if (remaining.remove(id) == null) throw invalidContact();
        }
        var result = new ArrayList<GuardianContact>();
        var seenPhones = new HashSet<String>();
        for (var input : item.contacts()) {
            var old = input.id() == null ? null : remaining.remove(input.id());
            if (input.id() != null && old == null) throw invalidContact();
            String name = input.name() == null || input.name().isBlank() ? null : input.name().strip();
            // Preserve legacy name-only records, but require a valid number before enabling SMS.
            boolean unchanged = old != null && Objects.equals(old.getPhone(), input.phone());
            String phone = unchanged && !input.smsEnabled() ? input.phone() : normalizePhone(input.phone());
            String number = digits(phone);
            if (!number.isEmpty() && !seenPhones.add(number)) {
                throw new IllegalArgumentException("한 학생에게 같은 번호를 두 번 등록할 수 없습니다.");
            }
            result.add(new GuardianContact(input.id(), name, phone, input.primary(), input.smsEnabled()));
        }
        if (!remaining.isEmpty()) throw invalidContact();
        if (!result.isEmpty() && result.stream().filter(GuardianContact::isPrimary).count() != 1) {
            throw new IllegalArgumentException("대표 보호자를 한 명 지정해 주세요.");
        }
        if (result.stream().anyMatch(c -> c.isPrimary() && digits(c.getPhone()).isEmpty())) {
            throw new IllegalArgumentException("대표 전화번호가 필요합니다.");
        }
        return result;
    }

    private static IllegalArgumentException invalidContact() {
        return new IllegalArgumentException("연락처 ID가 중복되었거나 학생의 연락처 목록과 일치하지 않습니다.");
    }

    private static Set<String> changedFields(List<GuardianContact> before, List<GuardianContact> after) {
        var remaining = before.stream().collect(Collectors.toMap(GuardianContact::getId, c -> c));
        var fields = new LinkedHashSet<String>();
        for (var contact : after) {
            var old = remaining.remove(contact.getId());
            if (old == null) {
                fields.add("보호자 추가");
                if (contact.isPrimary()) fields.add("대표 지정");
                if (contact.isSmsEnabled()) fields.add("문자 수신");
                continue;
            }
            if (!Objects.equals(old.getName(), contact.getName())) fields.add("이름·관계");
            if (!digits(old.getPhone()).equals(digits(contact.getPhone()))) fields.add("전화번호");
            if (old.isPrimary() != contact.isPrimary()) fields.add("대표 지정");
            if (old.isSmsEnabled() != contact.isSmsEnabled()) fields.add("문자 수신");
        }
        if (!remaining.isEmpty()) fields.add("보호자 삭제");
        return fields;
    }

    private static Set<String> phones(List<GuardianContact> contacts) {
        return contacts.stream().map(c -> digits(c.getPhone())).filter(s -> !s.isEmpty()).collect(Collectors.toSet());
    }

    private static String digits(String phone) {
        return phone == null ? "" : phone.replaceAll("[^0-9]", "");
    }

    private static String normalizePhone(String value) {
        value = value == null ? "" : value.strip();
        String number = digits(value);
        if (!value.matches("[0-9 -]+") || !number.matches("010[0-9]{8}|01[16789][0-9]{7,8}")) {
            throw new IllegalArgumentException("보호자 휴대폰 번호를 확인해 주세요.");
        }
        int split = number.length() - 4;
        return number.substring(0, 3) + "-" + number.substring(3, split) + "-" + number.substring(split);
    }
}
