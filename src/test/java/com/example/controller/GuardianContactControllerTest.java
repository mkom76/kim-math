package com.example.controller;

import com.example.entity.*;
import com.example.dto.GuardianContactUpdateRequest;
import com.example.dto.GuardianContactUpdateRequest.Contact;
import com.example.dto.GuardianContactUpdateRequest.Item;
import com.example.repository.GuardianInvitationRepository;
import com.example.repository.StudentRepository;
import com.example.service.PinCredentialService;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

// Keep HTTP requests in independent transactions to test rollback of an entire spreadsheet.
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:guardianContacts;MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;DB_CLOSE_DELAY=-1")
@AutoConfigureMockMvc
@ActiveProfiles("test")
class GuardianContactControllerTest {
    private static final String URL = "/api/students/guardian-contacts";
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired EntityManager em;
    @Autowired TransactionTemplate tx;
    @Autowired StudentRepository students;
    @Autowired GuardianInvitationRepository invitations;
    @Autowired PinCredentialService credentials;

    private MockHttpSession owner, admin, assistant, helper, outsider;
    private Student first, second;
    private GuardianInvitation invite;

    @BeforeEach
    void setup() {
        tx.executeWithoutResult(status -> {
            Academy academy = Academy.builder().name("연락처 관리").build();
            em.persist(academy);
            owner = teacher(academy, "owner", TeacherAcademyRole.TEACHER);
            admin = teacher(academy, "admin", TeacherAcademyRole.ACADEMY_ADMIN);
            assistant = teacher(academy, "assistant", TeacherAcademyRole.ASSISTANT);
            helper = teacher(academy, "helper", TeacherAcademyRole.TEACHER);
            Academy different = Academy.builder().name("다른 학원").build();
            em.persist(different);
            outsider = teacher(different, "other", TeacherAcademyRole.ACADEMY_ADMIN);
            AcademyClass group = AcademyClass.builder().name("연락처 반").academy(academy)
                    .ownerTeacherId((Long) owner.getAttribute("userId")).build();
            em.persist(group);
            for (var session : new MockHttpSession[]{assistant, helper}) {
                em.persist(ClassAssistant.builder().classId(group.getId())
                        .teacherId((Long) session.getAttribute("userId")).build());
            }
            first = Student.builder().name("학생1").grade("중2").school("중학교").academy(academy)
                    .academyClass(group)
                    .contactPhone("010-4444-4444").build();
            first.addInitialGuardian("기존 보호자", "010-1111-1111");
            credentials.setStudentPin(first, "1234");
            first.setFailedLoginCount(2);
            first.setLockedUntil(LocalDateTime.now().plusMinutes(5).withNano(0));
            em.persist(first);
            second = Student.builder().name("학생2").grade("중2").school("중학교").academy(academy)
                    .academyClass(group).pin("3456").build();
            em.persist(second);
            invite = GuardianInvitation.builder().studentId(first.getId()).tokenHash("invite" + first.getId())
                    .expiresAt(LocalDateTime.now().plusDays(7)).build();
            em.persist(invite);
        });
    }

    @Test
    void editsFourContactsAndFillsMissingPhoneWithoutChangingCredentials() throws Exception {
        update(owner, item(first, 0,
                primary("01022222222"),
                new Contact(null, "부", "010 3333 3333", false, true),
                new Contact(null, "할머니", "01066666666", false, false),
                new Contact(null, "할아버지", "01077777777", false, true)),
                item(second, 0, new Contact(null, null, "010-5555-5555", true, false)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.updated").value(2))
                .andExpect(jsonPath("$.revokedInvitations").value(1));
        Student saved = students.findById(first.getId()).orElseThrow();
        assertThat(saved.getContactPhone()).isEqualTo(first.getContactPhone());
        assertThat(saved.getPinHash()).isEqualTo(first.getPinHash());
        assertThat(saved.getPin()).isNull();
        assertThat(saved.getFailedLoginCount()).isEqualTo(2);
        assertThat(saved.getLockedUntil()).isEqualTo(first.getLockedUntil());
        assertThat(students.findById(second.getId()).orElseThrow().getPin()).isEqualTo("3456");
        assertThat(invitations.findById(invite.getId()).orElseThrow().getRevokedAt()).isNotNull();
        mvc.perform(get("/api/students/{id}", first.getId()).session(owner))
                .andExpect(status().isOk()).andExpect(jsonPath("$.guardianContactVersion").value(1))
                .andExpect(jsonPath("$.parentPhone").value("010-2222-2222"))
                .andExpect(jsonPath("$.guardianContacts.length()").value(4))
                .andExpect(jsonPath("$.guardianContacts[?(@.primary == true)].name").value("기존 보호자"))
                .andExpect(jsonPath("$.guardianContacts[?(@.smsEnabled == true)].phone")
                        .value(org.hamcrest.Matchers.containsInAnyOrder("010-3333-3333", "010-7777-7777")));
        mvc.perform(get(URL + "/{id}/history", first.getId()).session(admin))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].teacherId").value(owner.getAttribute("userId")))
                .andExpect(jsonPath("$[0].changedFields").value(containsString("보호자 추가")))
                .andExpect(content().string(not(containsString("010-"))));
        var savedContacts = contacts();
        var grandparent = savedContacts.stream().filter(c -> "할머니".equals(c.getName())).findFirst().orElseThrow();
        var kept = savedContacts.stream().filter(c -> !"부".equals(c.getName())).map(c ->
                new Contact(c.getId(), c.getName(), c.getPhone(), c.equals(grandparent), true)).toList();
        var removed = savedContacts.stream().filter(c -> "부".equals(c.getName())).map(GuardianContact::getId).toList();
        update(admin, new Item(first.getId(), first.getName(), 1L, kept, removed)).andExpect(status().isOk());
        assertThat(contacts()).hasSize(3).allMatch(GuardianContact::isSmsEnabled)
                .filteredOn(GuardianContact::isPrimary).containsExactly(
                        new GuardianContact(grandparent.getId(), "할머니", "010-6666-6666", true, true));
    }

    @Test
    void smsPreferenceAloneKeepsInvitesAndDoesNotChangePrimary() throws Exception {
        var old = primary("01011111111");
        var enabled = new Contact(old.id(), old.name(), old.phone(), true, true);
        update(owner, item(first, 0, enabled)).andExpect(status().isOk()).andExpect(jsonPath("$.updated").value(1));
        assertThat(contacts()).singleElement().satisfies(c -> {
            assertThat(c.isSmsEnabled()).isTrue();
            assertThat(c.isPrimary()).isTrue();
        });
        assertThat(invitations.findById(invite.getId()).orElseThrow().getRevokedAt()).isNull();
        update(owner, new Item(first.getId(), first.getName(), 1L, List.of(), List.of(old.id())))
                .andExpect(status().isOk());
        assertThat(contacts()).isEmpty();
        assertThat(invitations.findById(invite.getId()).orElseThrow().getRevokedAt()).isNotNull();
    }

    @Test
    void badSecondRowRollsBackPhoneHistoryAndInvitation() throws Exception {
        update(owner, item(first, 0, primary("010-2222-2222")),
                item(second, 0, new Contact(null, null, "010-123", true, false))).andExpect(status().isBadRequest());
        assertThat(contacts()).singleElement().extracting(GuardianContact::getPhone).isEqualTo(first.getParentPhone());
        assertThat(invitations.findById(invite.getId()).orElseThrow().getRevokedAt()).isNull();
        mvc.perform(get(URL + "/{id}/history", first.getId()).session(owner))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    void replacesPendingConsentLinkSoOldLinkCannotReadNewPhone() throws Exception {
        String oldToken = "old-token" + first.getId();
        tx.executeWithoutResult(status -> {
            students.findById(first.getId()).orElseThrow().setStatus(StudentStatus.PENDING_CONSENT);
            em.persist(StudentConsent.builder().studentId(first.getId()).token(oldToken)
                    .consentVersion("v2").tokenIssuedAt(LocalDateTime.now())
                    .tokenExpiresAt(LocalDateTime.now().plusDays(1)).build());
        });
        var result = update(owner, item(first, 0, primary("010-0000-9999")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.consentLinks.length()").value(1)).andReturn();
        var token = mapper.readTree(result.getResponse().getContentAsByteArray()).at("/consentLinks/0/token").asText();
        mvc.perform(get("/api/consents/{token}", oldToken)).andExpect(status().isForbidden());
        mvc.perform(post("/api/consents/{token}/agree", token).contentType("application/json")
                .content("{\"parentPhoneLast4\":\"9999\"}")).andExpect(status().isOk());
        assertThat(students.findById(first.getId()).orElseThrow().getStatus()).isEqualTo(StudentStatus.ACTIVE);
    }

    @Test
    void refusesDuplicatesStaleTemplatesAndInvalidInput() throws Exception {
        var old = primary("01011111111");
        var row = item(first, 0, primary("01022223333"));
        update(owner, row, row).andExpect(status().isBadRequest());
        update(owner, new Item(first.getId(), "다른학생", 0L, row.contacts(), List.of())).andExpect(status().isConflict());
        update(owner, item(first, 0, old, new Contact(null, "또", "010-1111-1111", false, false)))
                .andExpect(status().isBadRequest());
        update(owner, item(first, 0, old, new Contact(null, "추가", "010-3333-3333", true, false)))
                .andExpect(status().isBadRequest());
        update(owner, item(first, 0, new Contact(old.id(), "기존", old.phone(), false, true)))
                .andExpect(status().isBadRequest());
        update(owner, item(first, 0, old, old)).andExpect(status().isBadRequest());
        update(owner, item(second, 0, old)).andExpect(status().isBadRequest());
        update(owner, item(first, 0)).andExpect(status().isBadRequest());
        update(owner, item(first, 0, primary(""))).andExpect(status().isBadRequest());
        update(owner, item(first, 0, old)).andExpect(status().isOk()).andExpect(jsonPath("$.updated").value(0));
        update(owner, row).andExpect(status().isOk()).andExpect(jsonPath("$.updated").value(1));
        update(owner, row).andExpect(status().isConflict());
    }

    @Test
    void staleSessionCannotReadOrEditGuardianContactsAfterRoleRevocation() throws Exception {
        tx.executeWithoutResult(status -> em.createQuery("delete from TeacherAcademy t where t.teacherId = :id")
                .setParameter("id", owner.getAttribute("userId")).executeUpdate());
        mvc.perform(get("/api/students").session(owner)).andExpect(status().isOk())
                .andExpect(content().string(not(containsString("010-1111-1111"))));
        update(owner, item(first, 0, primary("01088889999"))).andExpect(status().isForbidden());
        mvc.perform(get(URL + "/{id}/history", first.getId()).session(owner)).andExpect(status().isForbidden());
    }

    @Test
    void restrictsContactsToClassOwnerAndAcademyAdmin() throws Exception {
        for (var session : new MockHttpSession[]{assistant, helper, outsider}) {
            update(session, item(first, 0, primary("01088889999"))).andExpect(status().isForbidden());
            mvc.perform(get(URL + "/{id}/history", first.getId()).session(session))
                    .andExpect(status().isForbidden());
        }
        for (var session : new MockHttpSession[]{assistant, helper}) {
            mvc.perform(get("/api/students").session(session)).andExpect(status().isOk())
                    .andExpect(jsonPath("$.content.length()").value(2))
                    .andExpect(content().string(not(containsString("010-1111-1111"))))
                    .andExpect(content().string(not(containsString("기존 보호자"))))
                    .andExpect(jsonPath("$.content[0].guardianContactVersion").isEmpty());
        }
    }

    private MockHttpSession teacher(Academy academy, String username, TeacherAcademyRole role) {
        Teacher teacher = Teacher.builder().username(username + academy.getId()).name(username).pin("000000").build();
        em.persist(teacher);
        em.persist(TeacherAcademy.builder().teacherId(teacher.getId()).academyId(academy.getId()).role(role).build());
        MockHttpSession session = new MockHttpSession();
        session.setAttribute("userId", teacher.getId());
        session.setAttribute("userRole", "TEACHER");
        session.setAttribute("activeAcademyId", academy.getId());
        session.setAttribute("activeRole", role.name());
        return session;
    }

    private List<GuardianContact> contacts() {
        return tx.execute(status -> List.copyOf(students.findById(first.getId()).orElseThrow().getGuardianContacts()));
    }

    private Contact primary(String phone) {
        return new Contact(first.getGuardianContacts().getFirst().getId(), first.getParentName(), phone, true, false);
    }

    private Item item(Student student, long version, Contact... contacts) {
        return new Item(student.getId(), student.getName(), version, List.of(contacts), List.of());
    }

    private ResultActions update(MockHttpSession session, Item... rows) throws Exception {
        return mvc.perform(put(URL).session(session).contentType("application/json")
                .content(mapper.writeValueAsBytes(new GuardianContactUpdateRequest(List.of(rows)))));
    }
}
