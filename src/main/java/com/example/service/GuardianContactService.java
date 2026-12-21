package com.example.service;

import com.example.config.security.TenantContext;
import com.example.dto.GuardianContactUpdateRequest.Item;
import com.example.dto.StudentEnrollmentDto;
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
import java.util.List;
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
            String name = patch(item.parentName(), student.getParentName());
            String phone = patchPhone(item.parentPhone(), student.getParentPhone());
            String otherName = patch(item.secondaryParentName(), student.getSecondaryParentName());
            String otherPhone = patchPhone(item.secondaryParentPhone(), student.getSecondaryParentPhone());
            if (phone == null || phone.isBlank()) {
                throw new IllegalArgumentException("대표 전화번호가 필요합니다.");
            }
            if (otherName != null && otherPhone == null) {
                throw new IllegalArgumentException("추가 보호자의 전화번호를 입력해 주세요.");
            }
            if (otherPhone != null && digits(phone).equals(digits(otherPhone))) {
                throw new IllegalArgumentException("같은 학생의 대표·추가 번호가 중복됩니다.");
            }

            var fields = new ArrayList<String>();
            boolean primaryNameChanged = !Objects.equals(name, student.getParentName());
            if (primaryNameChanged) fields.add("대표 이름");
            if (!Objects.equals(otherName, student.getSecondaryParentName())) fields.add("추가 이름");
            boolean primaryChanged = !digits(phone).equals(digits(student.getParentPhone()));
            boolean secondaryChanged = !digits(otherPhone).equals(digits(student.getSecondaryParentPhone()));
            if (primaryChanged) fields.add("대표 번호");
            if (secondaryChanged) fields.add("추가 번호");
            if (fields.isEmpty()) continue;

            if (primaryChanged || secondaryChanged) {
                revoked += invitations.revokeUnusedByStudentId(student.getId(), now);
            }
            // Old parent-consent pages would otherwise show the new contact's name and last four digits.
            if ((primaryChanged || primaryNameChanged) && consents.revokePendingLinks(student.getId()) > 0
                    && student.getStatus() == StudentStatus.PENDING_CONSENT) {
                consentLinks.add(new ReplacementLink(student.getId(), student.getName(), consentIssuer.issue(student, now)));
            }
            student.setParentName(name);
            student.setParentPhone(phone);
            student.setSecondaryParentName(otherName);
            student.setSecondaryParentPhone(otherPhone);
            student.setGuardianContactVersion(student.getGuardianContactVersion() + 1);
            changes.save(new GuardianContactChange(student.getId(), TenantContext.current().teacherId(),
                    String.join(", ", fields), now));
            updated++;
        }
        return new Result(updated, revoked, consentLinks);
    }

    private static String patch(String incoming, String existing) {
        if (incoming == null) return existing;
        return incoming.isBlank() ? null : incoming.strip();
    }

    private static String digits(String phone) {
        return phone == null ? "" : phone.replaceAll("[^0-9]", "");
    }

    private static String patchPhone(String incoming, String existing) {
        String value = patch(incoming, existing);
        if (value == null || incoming == null) return value;
        String number = digits(value);
        if (!value.matches("[0-9 -]+") || !number.matches("010[0-9]{8}|01[16789][0-9]{7,8}")) {
            throw new IllegalArgumentException("보호자 휴대폰 번호를 확인해 주세요.");
        }
        int split = number.length() - 4;
        return number.substring(0, 3) + "-" + number.substring(3, split) + "-" + number.substring(split);
    }
}
