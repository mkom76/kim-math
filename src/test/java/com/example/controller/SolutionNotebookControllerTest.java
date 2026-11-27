package com.example.controller;

import com.example.entity.Academy;
import com.example.entity.AcademyClass;
import com.example.entity.Student;
import com.example.service.ai.OpenAiApiClient;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties={"app.solution-notebook.enabled=true","app.solution-notebook.mock-step-delay-ms=0","app.security.csrf.enabled=true"})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class SolutionNotebookControllerTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @MockitoBean OpenAiApiClient externalAi;
    @PersistenceContext EntityManager em;
    private Student activeStudent;
    private Academy academy;
    private AcademyClass academyClass;

    @BeforeEach
    void setUpStudent() {
        academy = Academy.builder().name("노트북 권한 학원").build();
        em.persist(academy);
        academyClass = AcademyClass.builder().name("노트북 권한 반").academy(academy).build();
        em.persist(academyClass);
        activeStudent = persistStudent("노트북 권한 학생");
        em.flush();
    }

    private Student persistStudent(String name) {
        Student value = Student.builder().name(name).grade("고1").school("노트북 고등학교")
                .academy(academy).academyClass(academyClass).build();
        em.persist(value);
        return value;
    }

    private MockHttpSession student() {
        return student(activeStudent.getId(), academy.getId(), academyClass.getId());
    }

    MockHttpSession student(long id,long academy,long classId) {
        var s=new MockHttpSession();s.setAttribute("userId",id);s.setAttribute("userRole","STUDENT");s.setAttribute("studentAcademyId",academy);s.setAttribute("activeStudentClassId",classId);return s;
    }
    @Test void authenticationAndCsrfAreEnforced() throws Exception {
        mvc.perform(get("/api/solution-notebook/config")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/solution-notebook/read-jobs").session(student()).contentType("application/json").content("{\"fixture\":\"rational-asymptote\"}")).andExpect(status().isForbidden());
        mvc.perform(post("/api/solution-notebook/photo-jobs").session(student()).contentType("image/png").content(new byte[]{1,2})).andExpect(status().isForbidden());
        mvc.perform(post("/api/solution-notebook/photo-jobs").session(student()).with(csrf()).contentType("image/png").content(new byte[]{1,2})).andExpect(status().isServiceUnavailable());
        mvc.perform(get("/api/solution-notebook/trial-config").session(student())).andExpect(status().isOk()).andExpect(jsonPath("$.ready").value(false));
        mvc.perform(get("/api/solution-notebook/trial-config").session(student()).with(r -> {r.setRemoteAddr("203.0.113.1");return r;})).andExpect(status().isForbidden());
        verifyNoInteractions(externalAi);
    }
    @Test void mockContractRejectsPhotosOversizedBodiesAndMalformedRequests() throws Exception {
        var s=student();
        mvc.perform(post("/api/solution-notebook/read-jobs").session(s).with(csrf()).contentType("application/json").content("{\"fixture\":\"rational-asymptote\",\"image\":\"private-photo\"}")).andExpect(status().isBadRequest());
        mvc.perform(post("/api/solution-notebook/read-jobs").session(s).with(csrf()).contentType("application/json").content(" ".repeat(12001))).andExpect(status().isPayloadTooLarge());
        mvc.perform(post("/api/solution-notebook/read-jobs").session(s).with(csrf()).contentType("text/plain").content("abc")).andExpect(status().isUnsupportedMediaType());
        mvc.perform(post("/api/solution-notebook/read-jobs").session(s).with(csrf()).contentType("application/json").content("{")).andExpect(status().isBadRequest());
        verifyNoInteractions(externalAi);
    }
    @Test void jobAccessIsBoundToTheAuthenticatedAccountAcademyClassAndSession() throws Exception {
        Student otherStudent = persistStudent("다른 노트북 학생");
        Academy otherAcademy = Academy.builder().name("다른 노트북 학원").build();
        em.persist(otherAcademy);
        AcademyClass otherClass = AcademyClass.builder().name("다른 노트북 반").academy(academy).build();
        em.persist(otherClass);
        em.flush();
        var session=student();
        var create=mvc.perform(post("/api/solution-notebook/read-jobs").session(session).with(csrf()).contentType("application/json").content("{\"fixture\":\"rational-asymptote\"}"))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store")).andReturn();
        String id=mapper.readTree(create.getResponse().getContentAsString()).get("id").asText();
        mvc.perform(get("/api/solution-notebook/jobs/"+id).session(student(otherStudent.getId(),academy.getId(),academyClass.getId()))).andExpect(status().isNotFound());
        mvc.perform(delete("/api/solution-notebook/jobs/"+id).session(student(activeStudent.getId(),otherAcademy.getId(),academyClass.getId())).with(csrf())).andExpect(status().isNotFound());
        mvc.perform(get("/api/solution-notebook/jobs/"+id+"/image").session(student(activeStudent.getId(),academy.getId(),otherClass.getId()))).andExpect(status().isNotFound());
        mvc.perform(get("/api/solution-notebook/jobs/"+id).session(student())).andExpect(status().isNotFound());
        session.setAttribute("studentAcademyId",otherAcademy.getId());
        mvc.perform(get("/api/solution-notebook/jobs/"+id).session(session)).andExpect(status().isNotFound());
        session.setAttribute("studentAcademyId",academy.getId());
        session.setAttribute("activeStudentClassId",otherClass.getId());
        mvc.perform(get("/api/solution-notebook/jobs/"+id).session(session)).andExpect(status().isNotFound());
        session.setAttribute("activeStudentClassId",academyClass.getId());
        mvc.perform(delete("/api/solution-notebook/jobs/"+id).session(session).with(csrf())).andExpect(status().isNoContent());
        mvc.perform(get("/api/solution-notebook/jobs/"+id).session(session)).andExpect(status().isNotFound());
        verifyNoInteractions(externalAi);
    }
}
