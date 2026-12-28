package com.example.controller;

import com.example.entity.Academy;
import com.example.entity.AcademyClass;
import com.example.entity.ClassAssistant;
import com.example.entity.Student;
import com.example.entity.Teacher;
import com.example.entity.TeacherAcademy;
import com.example.entity.TeacherAcademyRole;
import com.example.repository.ClassAssistantRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Integration tests for the class assistant (조교) system:
 * - Admin CRUD endpoints under /api/admin/classes/.../assistants and /api/admin/teachers
 * - Role guard on owner reassignment
 * - Role guard on demoting an owner to ASSISTANT
 * - Hibernate ownerFilter scoping for assistants (can see assigned classes only)
 * - Class creation requires a teacher, update/delete blocked for assistants
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class ClassAssistantTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private ClassAssistantRepository classAssistantRepository;
    @PersistenceContext private EntityManager em;

    private Academy academy;
    private Academy otherAcademy;
    private Teacher admin;
    private Teacher owner;       // owns classA in `academy`
    private Teacher assistant;   // ASSISTANT role in `academy`
    private Teacher outsider;    // not a member of `academy`
    private AcademyClass classA;
    private AcademyClass classB; // owned by `admin`, no assistant
    private Student studentInA;
    private Student studentInB;

    @BeforeEach
    void setUp() {
        academy = Academy.builder().name("학원A").build();
        em.persist(academy);
        otherAcademy = Academy.builder().name("학원B").build();
        em.persist(otherAcademy);

        admin = newTeacher("admin", "관리자");
        owner = newTeacher("owner", "담당쌤");
        assistant = newTeacher("ta", "조교쌤");
        outsider = newTeacher("out", "외부쌤");

        em.persist(membership(admin.getId(), academy.getId(), TeacherAcademyRole.ACADEMY_ADMIN));
        em.persist(membership(owner.getId(), academy.getId(), TeacherAcademyRole.TEACHER));
        em.persist(membership(assistant.getId(), academy.getId(), TeacherAcademyRole.ASSISTANT));
        // outsider is intentionally not a member of `academy`
        em.persist(membership(outsider.getId(), otherAcademy.getId(), TeacherAcademyRole.TEACHER));

        classA = AcademyClass.builder().name("반A").academy(academy).ownerTeacherId(owner.getId()).build();
        em.persist(classA);
        classB = AcademyClass.builder().name("반B").academy(academy).ownerTeacherId(admin.getId()).build();
        em.persist(classB);

        studentInA = Student.builder()
                .name("학생A").grade("중3").school("S")
                .academy(academy).academyClass(classA).build();
        em.persist(studentInA);
        studentInB = Student.builder()
                .name("학생B").grade("중3").school("S")
                .academy(academy).academyClass(classB).build();
        em.persist(studentInB);

        em.flush();
    }

    private Teacher newTeacher(String username, String name) {
        Teacher t = new Teacher();
        t.setUsername(username);
        t.setName(name);
        t.setPin("000000");
        em.persist(t);
        return t;
    }

    private TeacherAcademy membership(Long teacherId, Long academyId, TeacherAcademyRole role) {
        return TeacherAcademy.builder()
                .teacherId(teacherId).academyId(academyId).role(role).build();
    }

    private MockHttpSession session(Teacher t, Long academyId, TeacherAcademyRole role) {
        MockHttpSession s = new MockHttpSession();
        s.setAttribute("userId", t.getId());
        s.setAttribute("userRole", "TEACHER");
        s.setAttribute("activeAcademyId", academyId);
        s.setAttribute("activeRole", role.name());
        return s;
    }

    private MockHttpSession adminSession() { return session(admin, academy.getId(), TeacherAcademyRole.ACADEMY_ADMIN); }
    private MockHttpSession ownerSession() { return session(owner, academy.getId(), TeacherAcademyRole.TEACHER); }
    private MockHttpSession assistantSession() { return session(assistant, academy.getId(), TeacherAcademyRole.ASSISTANT); }

    // ---------------- admin endpoints ----------------

    @Test
    void admin_can_rename_shared_member_without_changing_account_or_memberships() throws Exception {
        em.persist(membership(assistant.getId(), otherAcademy.getId(), TeacherAcademyRole.TEACHER));
        em.flush();
        mockMvc.perform(patch("/api/admin/teachers/{id}/name", assistant.getId())
                        .session(adminSession()).contentType("application/json")
                        .content("{\"name\":\"  새이름  \"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.name").value("새이름"));
        em.flush();
        em.clear();
        Teacher renamed = em.find(Teacher.class, assistant.getId());
        assertThat(renamed.getName()).isEqualTo("새이름");
        assertThat(renamed.getUsername()).isEqualTo("ta");
        assertThat(renamed.getPin()).isEqualTo("000000");
        assertThat(em.createQuery("select m from TeacherAcademy m where m.teacherId = :id", TeacherAcademy.class)
                .setParameter("id", renamed.getId()).getResultList())
                .extracting(TeacherAcademy::getRole)
                .containsExactlyInAnyOrder(TeacherAcademyRole.ASSISTANT, TeacherAcademyRole.TEACHER);
        mockMvc.perform(get("/api/admin/teachers").session(adminSession()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.username == 'ta')].name").value("새이름"));
    }

    @Test
    void rename_rejects_other_academy_and_unknown_members() throws Exception {
        for (Long id : List.of(outsider.getId(), Long.MAX_VALUE)) {
            mockMvc.perform(patch("/api/admin/teachers/{id}/name", id)
                            .session(adminSession()).contentType("application/json")
                            .content("{\"name\":\"변경\"}"))
                    .andExpect(status().isForbidden());
        }
        assertThat(em.find(Teacher.class, outsider.getId()).getName()).isEqualTo("외부쌤");
    }

    @Test
    void rename_rejects_non_admins_and_anonymous_users() throws Exception {
        for (MockHttpSession s : List.of(ownerSession(), assistantSession(), new MockHttpSession())) {
            mockMvc.perform(patch("/api/admin/teachers/{id}/name", assistant.getId())
                            .session(s).contentType("application/json")
                            .content("{\"name\":\"변경\"}"))
                    .andExpect(status().is4xxClientError());
        }
        assertThat(em.find(Teacher.class, assistant.getId()).getName()).isEqualTo("조교쌤");
    }

    @Test
    void rename_rejects_missing_blank_and_too_long_names() throws Exception {
        for (String body : List.of("{}", "{\"name\":null}", "{\"name\":\"   \"}",
                "{\"name\":\"" + "a".repeat(256) + "\"}")) {
            mockMvc.perform(patch("/api/admin/teachers/{id}/name", assistant.getId())
                            .session(adminSession()).contentType("application/json").content(body))
                    .andExpect(status().isBadRequest());
        }
        assertThat(em.find(Teacher.class, assistant.getId()).getName()).isEqualTo("조교쌤");
    }

    @Test
    void admin_can_add_and_list_assistant() throws Exception {
        mockMvc.perform(post("/api/admin/classes/{id}/assistants", classA.getId())
                        .session(adminSession())
                        .contentType("application/json")
                        .content("{\"teacherId\":" + assistant.getId() + "}"))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/admin/classes/assistants").session(adminSession()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$." + classA.getId() + "[0]").value(assistant.getId().intValue()));
    }

    @Test
    void admin_cannot_add_non_member_as_assistant() throws Exception {
        mockMvc.perform(post("/api/admin/classes/{id}/assistants", classA.getId())
                        .session(adminSession())
                        .contentType("application/json")
                        .content("{\"teacherId\":" + outsider.getId() + "}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void admin_cannot_add_owner_as_their_own_assistant() throws Exception {
        // classA is owned by `owner` — assigning `owner` as classA's assistant must be rejected
        mockMvc.perform(post("/api/admin/classes/{id}/assistants", classA.getId())
                        .session(adminSession())
                        .contentType("application/json")
                        .content("{\"teacherId\":" + owner.getId() + "}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void admin_cannot_add_duplicate_assistant() throws Exception {
        classAssistantRepository.save(ClassAssistant.builder()
                .classId(classA.getId()).teacherId(assistant.getId()).build());
        em.flush();

        mockMvc.perform(post("/api/admin/classes/{id}/assistants", classA.getId())
                        .session(adminSession())
                        .contentType("application/json")
                        .content("{\"teacherId\":" + assistant.getId() + "}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void admin_can_remove_assistant() throws Exception {
        classAssistantRepository.save(ClassAssistant.builder()
                .classId(classA.getId()).teacherId(assistant.getId()).build());
        em.flush();

        mockMvc.perform(delete("/api/admin/classes/{cid}/assistants/{tid}",
                        classA.getId(), assistant.getId())
                        .session(adminSession()))
                .andExpect(status().isOk());

        assertThat(classAssistantRepository
                .existsByClassIdAndTeacherId(classA.getId(), assistant.getId()))
                .isFalse();
    }

    @Test
    void admin_cannot_set_assistant_as_class_owner() throws Exception {
        mockMvc.perform(patch("/api/admin/classes/{id}/owner", classA.getId())
                        .session(adminSession())
                        .contentType("application/json")
                        .content("{\"teacherId\":" + assistant.getId() + "}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void admin_cannot_demote_owner_with_classes_to_assistant() throws Exception {
        // `owner` owns classA, so demoting to ASSISTANT must fail
        mockMvc.perform(patch("/api/admin/teachers/{tid}/role", owner.getId())
                        .session(adminSession())
                        .contentType("application/json")
                        .content("{\"role\":\"ASSISTANT\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void admin_can_demote_teacher_without_classes_to_assistant() throws Exception {
        // Give us a teacher with no classes
        Teacher noClassTeacher = newTeacher("nc", "비담당쌤");
        em.persist(membership(noClassTeacher.getId(), academy.getId(), TeacherAcademyRole.TEACHER));
        em.flush();

        mockMvc.perform(patch("/api/admin/teachers/{tid}/role", noClassTeacher.getId())
                        .session(adminSession())
                        .contentType("application/json")
                        .content("{\"role\":\"ASSISTANT\"}"))
                .andExpect(status().isOk());
    }

    @Test
    void last_admin_cannot_self_demote_to_assistant() throws Exception {
        // Transfer admin's class so the "owns classes" guard doesn't fire,
        // isolating the "last admin" guard.
        classB.setOwnerTeacherId(owner.getId());
        em.flush();

        // Only one admin exists in `academy`. Self-demotion to ASSISTANT
        // would leave the academy admin-less.
        mockMvc.perform(patch("/api/admin/teachers/{tid}/role", admin.getId())
                        .session(adminSession())
                        .contentType("application/json")
                        .content("{\"role\":\"ASSISTANT\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void removing_teacher_cleans_up_assistant_assignments_in_that_academy() throws Exception {
        // assistant is assigned to classA in `academy` and also in another academy
        classAssistantRepository.save(ClassAssistant.builder()
                .classId(classA.getId()).teacherId(assistant.getId()).build());

        // Need a class in the *other* academy that assistant is also a TA of
        em.persist(membership(assistant.getId(), otherAcademy.getId(), TeacherAcademyRole.ASSISTANT));
        AcademyClass otherClass = AcademyClass.builder()
                .name("타학원반").academy(otherAcademy).ownerTeacherId(outsider.getId()).build();
        em.persist(otherClass);
        classAssistantRepository.save(ClassAssistant.builder()
                .classId(otherClass.getId()).teacherId(assistant.getId()).build());
        em.flush();

        // Admin removes assistant from `academy` only
        mockMvc.perform(delete("/api/admin/teachers/{tid}", assistant.getId())
                        .session(adminSession()))
                .andExpect(status().isOk());

        // classA assignment is gone, otherClass assignment survives
        assertThat(classAssistantRepository
                .existsByClassIdAndTeacherId(classA.getId(), assistant.getId()))
                .isFalse();
        assertThat(classAssistantRepository
                .existsByClassIdAndTeacherId(otherClass.getId(), assistant.getId()))
                .isTrue();
    }

    // ---------------- assistant data access ----------------

    @Test
    void assistant_can_see_students_of_assigned_class() throws Exception {
        classAssistantRepository.save(ClassAssistant.builder()
                .classId(classA.getId()).teacherId(assistant.getId()).build());
        em.flush();

        mockMvc.perform(get("/api/students").session(assistantSession()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[?(@.id == " + studentInA.getId() + ")]").exists())
                .andExpect(jsonPath("$.content[?(@.id == " + studentInB.getId() + ")]").doesNotExist());
    }

    @Test
    void assistant_without_assignment_sees_no_classes() throws Exception {
        // assistant has no class_assistants row yet
        mockMvc.perform(get("/api/classes").session(assistantSession()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(0));
    }

    @Test
    void assistant_creates_with_owner_and_manages_only_assigned_classes() throws Exception {
        mockMvc.perform(get("/api/classes/owner-options").session(assistantSession()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(2));
        for (var invalid : List.of(assistant, outsider)) {
            mockMvc.perform(post("/api/classes").session(assistantSession()).contentType("application/json")
                    .content("{\"name\":\"새반\",\"ownerTeacherId\":" + invalid.getId() + "}"))
                    .andExpect(status().isForbidden());
        }
        var result = mockMvc.perform(post("/api/classes").session(assistantSession()).contentType("application/json")
                .content("{\"name\":\"새반\",\"ownerTeacherId\":" + owner.getId() + "}"))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.ownerTeacherId").value(owner.getId())).andReturn();
        long createdId = new com.fasterxml.jackson.databind.ObjectMapper()
                .readTree(result.getResponse().getContentAsByteArray()).get("id").asLong();
        em.flush();
        mockMvc.perform(get("/api/classes").session(assistantSession()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.content[0].id").value(createdId));
        assertThat(classAssistantRepository.existsByClassIdAndTeacherId(createdId, assistant.getId())).isTrue();
        for (var action : List.of("end", "reopen")) {
            mockMvc.perform(patch("/api/classes/{id}/" + action, createdId).session(assistantSession()))
                    .andExpect(status().isOk());
            mockMvc.perform(patch("/api/classes/{id}/" + action, classB.getId()).session(assistantSession()))
                    .andExpect(status().isForbidden());
        }
    }

    @Test
    void assistant_cannot_create_class_without_owner() throws Exception {
        mockMvc.perform(post("/api/classes")
                        .session(assistantSession())
                        .contentType("application/json")
                        .content("{\"name\":\"새반\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void owner_still_sees_their_class_even_when_assistant_added() throws Exception {
        // Sanity check: existing owner behavior is unchanged after the UNION
        classAssistantRepository.save(ClassAssistant.builder()
                .classId(classA.getId()).teacherId(assistant.getId()).build());
        em.flush();

        mockMvc.perform(get("/api/classes").session(ownerSession()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[?(@.id == " + classA.getId() + ")]").exists());
    }
}
