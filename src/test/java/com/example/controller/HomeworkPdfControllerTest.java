package com.example.controller;

import com.example.entity.*;
import com.example.repository.*;
import com.example.service.homeworkpdf.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.persistence.EntityManager;
import org.apache.pdfbox.pdmodel.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.*;
import org.springframework.test.context.*;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.io.ByteArrayOutputStream;
import java.nio.file.*;
import java.time.LocalDateTime;
import java.util.*;
import static com.example.service.homeworkpdf.PdfTypes.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties={"app.homework-pdf.enabled=true","app.homework-pdf.global-daily-limit=100",
        "spring.datasource.url=jdbc:h2:mem:homework_pdf;MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;DB_CLOSE_DELAY=-1"})
@AutoConfigureMockMvc @ActiveProfiles("test")
class HomeworkPdfControllerTest {
    static final Path directory;
    static {try{directory=Files.createTempDirectory("kim-math-pdf-test-");}catch(Exception e){throw new ExceptionInInitializerError(e);}}
    @DynamicPropertySource static void properties(DynamicPropertyRegistry registry){registry.add("app.homework-pdf.storage-dir",directory::toString);}
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired EntityManager em;
    @Autowired PlatformTransactionManager manager;
    @Autowired HomeworkTypeCatalog catalog;
    @Autowired HomeworkPdfImportRepository imports;
    @Autowired HomeworkPdfQuestionRepository questions;
    @Autowired HomeworkRepository homeworks;
    @Autowired HomeworkProblemRepository problems;
    @Autowired StudentHomeworkRepository progress;
    @Autowired HomeworkPdfService service;
    @MockitoBean HomeworkPdfAi ai;
    TransactionTemplate tx;
    Fixture owner;
    byte[] samplePdf;
    record Fixture(Long teacher,Long academy,Long clazz,MockHttpSession session){}
    @BeforeEach void setup() throws Exception {
        samplePdf=pdf(1);
        tx=new TransactionTemplate(manager);owner=fixture(null,TeacherAcademyRole.TEACHER);
        when(ai.ready()).thenReturn(true);when(ai.model()).thenReturn("mock-test");
        doCallRealMethod().when(ai).prepare(any(),anyList(),anyInt(),anyInt());
        when(ai.analyze(any(),anyList(),anyInt(),anyInt())).thenAnswer(invocation->ai.analyze(invocation.getArgument(0),invocation.getArgument(1)));
        when(ai.analyze(any(),anyList())).thenAnswer(invocation->{
            List<Map<String,Object>> candidates=invocation.getArgument(1);
            return new Analysis(true,List.of(new DetectedQuestion("101","첫 문항의 조건과 수식",List.of(new Region(1,0,0,1,0.4)),(String)candidates.getFirst().get("id"),"문항 조건에 해당",false),
                    new DetectedQuestion("102","둘째 문항의 조건과 수식",List.of(new Region(1,0,0.4,1,0.4)),null,"직접 확인 필요",true)));
        });
    }
    Fixture fixture(Long academyId,TeacherAcademyRole role){return tx.execute(status->{
        var academy=academyId==null?Academy.builder().name("가상 PDF 학원").build():em.find(Academy.class,academyId);
        if(academyId==null)em.persist(academy);
        var teacher=Teacher.builder().name("가상 교사").username("pdf-"+UUID.randomUUID()).pin("123456").build();em.persist(teacher);
        em.persist(TeacherAcademy.builder().teacherId(teacher.getId()).academyId(academy.getId()).role(role).build());
        var clazz=AcademyClass.builder().name("가상 PDF 반").academy(academy).ownerTeacherId(teacher.getId()).build();em.persist(clazz);em.flush();
        var session=new MockHttpSession();session.setAttribute("userId",teacher.getId());session.setAttribute("userRole","TEACHER");session.setAttribute("activeAcademyId",academy.getId());session.setAttribute("activeRole",role.name());
        return new Fixture(teacher.getId(),academy.getId(),clazz.getId(),session);
    });}
    static byte[] pdf(int pages)throws Exception{try(var document=new PDDocument();var out=new ByteArrayOutputStream()){for(int i=0;i<pages;i++)document.addPage(new PDPage());document.save(out);return out.toByteArray();}}
    JsonNode upload(Fixture who,String key)throws Exception{
        return mapper.readTree(mvc.perform(multipart("/api/homeworks/pdf-imports").file(new MockMultipartFile("file","sample.pdf","application/pdf",samplePdf.clone()))
                .param("classId",who.clazz().toString()).param("subjectId","ALG").param("requestKey",key).param("consent","true").session(who.session()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }
    JsonNode ready(String id)throws Exception{
        for(int attempt=0;attempt<100;attempt++){
            JsonNode result=mapper.readTree(mvc.perform(get("/api/homeworks/pdf-imports/{id}",id).session(owner.session())).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
            if(!result.path("state").asText().equals("PROCESSING"))return result;
            Thread.sleep(30);
        }
        throw new AssertionError("Analysis did not finish");
    }
    ObjectNode registration(JsonNode view){
        var request=mapper.createObjectNode().put("expectedVersion",view.path("version").asLong()).put("catalogVersion",catalog.version()).put("title","PDF 테스트 숙제").put("contentsReviewed",true);
        var rows=request.putArray("questions");
        for(var source:view.path("questions")){
            var row=rows.addObject().put("id",source.path("id").asText()).put("sourceNumber",source.path("sourceNumber").asText()).put("text",source.path("text").asText());
            row.set("regions",source.path("regions"));row.set("typeId",source.path("suggestedTypeId"));
        }
        return request;
    }
    JsonNode register(JsonNode view,JsonNode request)throws Exception{return mapper.readTree(mvc.perform(post("/api/homeworks/pdf-imports/{id}/register",view.path("id").asText())
            .session(owner.session()).contentType("application/json").content(mapper.writeValueAsBytes(request))).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());}

    @Test void invalid_recognized_numbers_remain_editable_and_registration_stays_strict()throws Exception {
        var detected=new ArrayList<DetectedQuestion>();
        for(String number:List.of("", "x".repeat(41), "7", "7"))detected.add(new DetectedQuestion(number,"문항 내용",
                List.of(new Region(1,0,0,1,1)),null,"검토",false));
        doReturn(new Analysis(true,detected)).when(ai).analyze(any(),anyList());
        var view=ready(upload(owner,UUID.randomUUID().toString()).path("id").asText());
        assertThat(view.path("state").asText()).isEqualTo("REVIEW");
        assertThat(view.path("reviewRequired").asBoolean()).isTrue();
        assertThat(view.path("questions").get(0).path("sourceNumber").asText()).isEmpty();
        assertThat(view.path("questions").get(1).path("reason").asText()).contains("x".repeat(41));
        assertThat(view.path("questions").get(3).path("sourceNumber").asText()).isEmpty();
        long before=homeworks.count();var request=registration(view);
        mvc.perform(post("/api/homeworks/pdf-imports/{id}/register",view.path("id").asText()).session(owner.session())
                .contentType("application/json").content(request.toString())).andExpect(status().isBadRequest());
        assertThat(homeworks.count()).isEqualTo(before);
        for(int i=0;i<4;i++)((ObjectNode)request.path("questions").get(i)).put("sourceNumber",Integer.toString(i+1));
        assertThat(register(view,request).path("state").asText()).isEqualTo("REGISTERED");
    }
    @Test void hundred_pages_and_three_hundred_questions_merge_into_exactly_one_homework()throws Exception {
        samplePdf=pdf(100);var calls=new java.util.concurrent.atomic.AtomicInteger();
        doAnswer(invocation->{
            int batch=calls.getAndIncrement(),first=invocation.getArgument(2),last=invocation.getArgument(3);
            var rows=new ArrayList<DetectedQuestion>();
            for(int page=first;page<=last;page++)for(int q=0;q<3;q++)rows.add(new DetectedQuestion(
                    Integer.toString(batch*15+(page-first)*3+q+1),"문항 내용",List.of(new Region(page,0,0,1,1)),null,"검토",false));
            // Context-only question must not become a duplicate in the merged homework.
            if(first>1)rows.addFirst(new DetectedQuestion("context","앞 묶음의 문항",List.of(new Region(1,0,0,1,1)),null,"",false));
            return new Analysis(true,rows);
        }).when(ai).analyze(any(),anyList(),anyInt(),anyInt());
        long before=homeworks.count();String key=UUID.randomUUID().toString();
        var started=upload(owner,key);var view=ready(started.path("id").asText());
        assertThat(view.path("state").asText()).isEqualTo("REVIEW");assertThat(calls.get()).isEqualTo(20);
        assertThat(view.path("questions").size()).isEqualTo(300);
        assertThat(view.path("questions").get(299).path("regions").get(0).path("page").asInt()).isEqualTo(100);
        assertThat(homeworks.count()).isEqualTo(before);
        var saved=register(view,registration(view));
        assertThat(homeworks.count()).isEqualTo(before+1);
        assertThat(problems.findByHomeworkIdOrderByPositionAsc(saved.path("homeworkId").asLong())).hasSize(300);
        assertThat(upload(owner,key).path("homeworkId")).isEqualTo(saved.path("homeworkId"));assertThat(calls.get()).isEqualTo(20);
    }
    @Test void cancelling_inflight_batches_prevents_any_registration()throws Exception {
        samplePdf=pdf(11);var entered=new java.util.concurrent.CountDownLatch(1);var release=new java.util.concurrent.CountDownLatch(1);
        var returned=new java.util.concurrent.CountDownLatch(1);
        doAnswer(invocation->{
            entered.countDown();
            try {
                if(!release.await(5,java.util.concurrent.TimeUnit.SECONDS))throw new IllegalStateException("Test timed out");
                return new Analysis(true,List.of(new DetectedQuestion("1","문항",List.of(new Region(1,0,0,1,1)),null,"",false)));
            } finally {returned.countDown();}
        }).when(ai).analyze(any(),anyList(),anyInt(),anyInt());
        long before=homeworks.count();var started=upload(owner,UUID.randomUUID().toString());String id=started.path("id").asText();
        try {
            assertThat(entered.await(5,java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            mvc.perform(delete("/api/homeworks/pdf-imports/{id}",id).session(owner.session())).andExpect(status().isNoContent());
        } finally {release.countDown();}
        assertThat(returned.await(5,java.util.concurrent.TimeUnit.SECONDS)).isTrue();
        // Drain the single worker with a subsequent upload instead of using a timing-based sleep.
        samplePdf=pdf(1);assertThat(ready(upload(owner,UUID.randomUUID().toString()).path("id").asText()).path("state").asText()).isEqualTo("REVIEW");
        // Three calls may already be in flight, plus the subsequent one-page upload.
        verify(ai,atMost(4)).analyze(any(),anyList(),anyInt(),anyInt());
        assertThat(imports.findById(id).orElseThrow().getState()).isEqualTo("CANCELLED");
        assertThat(questions.findByImportIdOrderByPositionAsc(id)).isEmpty();assertThat(homeworks.count()).isEqualTo(before);
    }
    @Test void later_batch_failure_never_exposes_partial_results_or_creates_homework()throws Exception {
        samplePdf=pdf(11);var calls=new java.util.concurrent.atomic.AtomicInteger();
        doAnswer(invocation->{
            if(calls.incrementAndGet()==2)throw new IllegalStateException("mock failure");
            return new Analysis(true,List.of(new DetectedQuestion("1","첫 묶음",List.of(new Region(1,0,0,1,1)),null,"",false)));
        }).when(ai).analyze(any(),anyList(),anyInt(),anyInt());
        long before=homeworks.count();var view=ready(upload(owner,UUID.randomUUID().toString()).path("id").asText());
        assertThat(view.path("state").asText()).isEqualTo("FAILED");assertThat(view.path("questions").isEmpty()).isTrue();
        assertThat(calls.get()).isBetween(2,3);assertThat(homeworks.count()).isEqualTo(before);
    }
    @Test void feedbackUsesPrintedNumbersAndOnlyTheSelectedLesson() throws Exception {
        var view = ready(upload(owner, UUID.randomUUID().toString()).path("id").asText());
        var request = registration(view);
        ((ObjectNode) request.path("questions").get(0)).put("sourceNumber", "0101");
        ((ObjectNode) request.path("questions").get(1)).put("sourceNumber", "0102");
        long id = register(view, request).path("homeworkId").asLong();
        var ids = tx.execute(status -> {
            var clazz = em.find(AcademyClass.class, owner.clazz());
            var student = Student.builder().name("가상 학생").grade("고1").school("가상 학교")
                    .academy(clazz.getAcademy()).academyClass(clazz).build();
            em.persist(student);
            var hw = em.find(Homework.class, id);
            var keys = new java.util.ArrayList<Long>();
            keys.add(student.getId());
            for (int day : List.of(1, 2)) {
                var lesson = Lesson.builder().academy(clazz.getAcademy()).academyClass(clazz)
                        .lessonDate(java.time.LocalDate.of(2026, 12, day)).build();
                lesson.getSharedHomeworks().add(hw);
                em.persist(lesson);
                em.persist(StudentLesson.builder().student(student).lesson(lesson)
                        .assignedHomework(hw).homeworkAssignmentSet(true).build());
                em.persist(StudentHomework.builder().student(student).homework(hw).lesson(lesson)
                        .incorrectCount(1).incorrectQuestions(day == 1 ? "101" : "102").unsolvedCount(0).build());
                keys.add(lesson.getId());
            }
            em.flush();
            return keys;
        });
        mvc.perform(get("/api/student-homeworks/student/{id}", ids.get(0)).param("units", "true")
                        .session(owner.session())).andExpect(status().isOk())
                .andExpect(jsonPath("$[*].unitRound.subject").value(org.hamcrest.Matchers.hasSize(2)))
                .andExpect(jsonPath("$[*].unitRound.parts[*].wrong[*]").value(
                        org.hamcrest.Matchers.containsInAnyOrder("101", "102")));
        String url = "/api/daily-feedback/student/{studentId}/lesson/{lessonId}";
        mvc.perform(get(url,ids.get(0),ids.get(1)).session(owner.session())).andExpect(status().isOk())
                .andExpect(jsonPath("$.todayHomework.analysis.types[0].numbers[0]").value("101"))
                .andExpect(jsonPath("$.todayHomework.analysis.types[0].correct").value(0))
                .andExpect(jsonPath("$.todayHomework.analysis.correct").value(1))
                .andExpect(jsonPath("$.nextHomework.analysis").doesNotExist());
        mvc.perform(get(url,ids.get(0),ids.get(2)).session(owner.session())).andExpect(status().isOk())
                .andExpect(jsonPath("$.todayHomework.analysis.types").isEmpty())
                .andExpect(jsonPath("$.todayHomework.analysis.unclassified[0]").value("102"));
    }

    @Test void archive_preserves_progress_and_excludes_new_assignments() throws Exception {
        var view = ready(upload(owner, UUID.randomUUID().toString()).path("id").asText());
        var saved = register(view, registration(view));
        long id = saved.path("homeworkId").asLong();
        var slots = problems.findByHomeworkIdOrderByPositionAsc(id);
        Long recordId = tx.execute(status -> {
            var clazz = em.find(AcademyClass.class, owner.clazz());
            var student = Student.builder().name("가상 학생").grade("고1").school("가상 학교")
                    .academy(clazz.getAcademy()).academyClass(clazz).build();
            em.persist(student);
            var record = StudentHomework.builder().student(student).homework(em.find(Homework.class, id)).build();
            em.persist(record);
            em.flush();
            return record.getId();
        });
        for (var other : List.of(fixture(null, TeacherAcademyRole.TEACHER),
                fixture(owner.academy(), TeacherAcademyRole.TEACHER), fixture(owner.academy(), TeacherAcademyRole.ASSISTANT))) {
            mvc.perform(put("/api/homeworks/{id}/archive", id).param("archived", "true").session(other.session()))
                    .andExpect(status().isForbidden());
            mvc.perform(delete("/api/homeworks/{id}", id).session(other.session())).andExpect(status().isForbidden());
        }
        mvc.perform(delete("/api/homeworks/{id}", id).session(owner.session())).andExpect(status().isBadRequest());
        for (boolean hidden : List.of(true, true, false)) {
            mvc.perform(put("/api/homeworks/{id}/archive", id).param("archived", String.valueOf(hidden)).session(owner.session()))
                    .andExpect(status().isNoContent());
            for (boolean archived : List.of(true, false)) {
                var page = mapper.readTree(mvc.perform(get("/api/homeworks").session(owner.session())
                        .param("size", "1").param("archived", String.valueOf(archived)))
                        .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray());
                assertThat(page.path("totalElements").asLong()).isEqualTo(hidden == archived ? 1 : 0);
                if (hidden == archived) assertThat(page.path("content").get(0).get("pdfDeletable").asBoolean()).isFalse();
            }
            var available = mapper.readTree(mvc.perform(get("/api/homeworks/unattached").session(owner.session())
                    .param("academyId", owner.academy().toString()).param("classId", owner.clazz().toString()))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray());
            assertThat(available.size()).isEqualTo(hidden ? 0 : 1);
            service.purgeDrafts();
            assertThat(progress.existsById(recordId)).isTrue();
            assertThat(problems.findByHomeworkIdOrderByPositionAsc(id)).extracting(HomeworkProblem::getId)
                    .containsExactlyElementsOf(slots.stream().map(HomeworkProblem::getId).toList());
            assertThat(Files.exists(directory.resolve(view.path("id").asText() + ".pdf"))).isTrue();
        }
    }

    @Test void unused_pdf_is_removed_only_after_commit_and_cannot_be_registered_again() throws Exception {
        String key = upload(owner, UUID.randomUUID().toString()).path("id").asText();
        var view = ready(key);
        var request = registration(view);
        long id = register(view, request).path("homeworkId").asLong();
        var page = mapper.readTree(mvc.perform(get("/api/homeworks").session(owner.session()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray());
        assertThat(page.path("content").get(0).get("pdfManageable").asBoolean()).isTrue();
        assertThat(page.path("content").get(0).get("pdfDeletable").asBoolean()).isTrue();
        mvc.perform(delete("/api/homeworks/{id}", id).session(owner.session())).andExpect(status().isNoContent());
        assertThat(homeworks.existsById(id)).isFalse();
        assertThat(problems.findByHomeworkIdOrderByPositionAsc(id)).isEmpty();
        assertThat(imports.findById(key).orElseThrow().getState()).isEqualTo("CANCELLED");
        assertThat(Files.exists(directory.resolve(key + ".pdf"))).isTrue();
        mvc.perform(post("/api/homeworks/pdf-imports/{id}/register", key).session(owner.session())
                .contentType("application/json").content(request.toString())).andExpect(status().is4xxClientError());
        service.purgeDrafts();
        assertThat(Files.exists(directory.resolve(key + ".pdf"))).isFalse();
    }

    @Test void registers_once_and_keeps_fixed_question_ids_and_original_progress()throws Exception{
        Long oldProgress=tx.execute(status->{
            var clazz=em.find(AcademyClass.class,owner.clazz());
            var old=Homework.builder().title("기존 숙제").questionCount(2).academy(clazz.getAcademy()).academyClass(clazz).build();em.persist(old);
            var student=Student.builder().name("가상 학생").grade("고1").school("가상 학교").academy(clazz.getAcademy()).academyClass(clazz).build();em.persist(student);
            var record=StudentHomework.builder().student(student).homework(old).incorrectCount(1).unsolvedCount(0).incorrectQuestions("2").build();em.persist(record);em.flush();return record.getId();
        });
        long before=homeworks.count();var started=upload(owner,UUID.randomUUID().toString());var view=ready(started.path("id").asText());
        assertThat(view.path("state").asText()).isEqualTo("REVIEW");var request=registration(view);var saved=register(view,request);
        assertThat(saved.path("state").asText()).isEqualTo("REGISTERED");assertThat(homeworks.count()).isEqualTo(before+1);
        assertThat(saved.path("questions").get(0).path("id").asText()).isEqualTo(view.path("questions").get(0).path("id").asText());
        assertThat(saved.path("questions").get(1).path("confirmedTypeId").isNull()).isTrue();
        var slots=problems.findByHomeworkIdOrderByPositionAsc(saved.path("homeworkId").asLong());assertThat(slots).extracting(HomeworkProblem::getPosition).containsExactly(1,2);
        assertThat(register(view,request).path("homeworkId")).isEqualTo(saved.path("homeworkId"));assertThat(homeworks.count()).isEqualTo(before+1);
        assertThat(progress.findById(oldProgress).orElseThrow().getIncorrectQuestions()).isEqualTo("2");
        mvc.perform(put("/api/homeworks/{id}/problems",saved.path("homeworkId").asLong()).session(owner.session()).contentType("application/json").content("[]")).andExpect(status().isBadRequest());
        assertThat(problems.findByHomeworkIdOrderByPositionAsc(saved.path("homeworkId").asLong())).extracting(HomeworkProblem::getId).containsExactlyElementsOf(slots.stream().map(HomeworkProblem::getId).toList());
        Long anotherClass=tx.execute(status->{var clazz=AcademyClass.builder().name("같은 교사의 다른 반").academy(em.find(Academy.class,owner.academy())).ownerTeacherId(owner.teacher()).build();em.persist(clazz);em.flush();return clazz.getId();});
        for(var edit:List.of(Map.of("title","PDF 테스트 숙제","questionCount",3,"classId",owner.clazz()),Map.of("title","PDF 테스트 숙제","questionCount",2,"classId",anotherClass))) {
            mvc.perform(put("/api/homeworks/{id}",saved.path("homeworkId").asLong()).session(owner.session()).contentType("application/json").content(mapper.writeValueAsBytes(edit))).andExpect(status().isBadRequest());
        }
        assertThat(homeworks.findById(saved.path("homeworkId").asLong()).orElseThrow().getQuestionCount()).isEqualTo(2);
    }
    @Test void repeated_upload_key_does_not_repeat_ai_call()throws Exception{
        String key=UUID.randomUUID().toString();var first=upload(owner,key);ready(first.path("id").asText());var again=upload(owner,key);
        assertThat(again.path("id")).isEqualTo(first.path("id"));verify(ai,times(1)).analyze(any(),anyList());
    }
    @Test void unknown_ai_type_is_left_unclassified_not_silently_substituted()throws Exception{
        doReturn(new Analysis(false,List.of(new DetectedQuestion("1","가상 문항",List.of(new Region(1,0,0,1,1)),"invented-id","wrong",false)))).when(ai).analyze(any(),anyList());
        var view=ready(upload(owner,UUID.randomUUID().toString()).path("id").asText());
        assertThat(view.path("reviewRequired").asBoolean()).isTrue();assertThat(view.path("questions").get(0).path("suggestedTypeId").isNull()).isTrue();
        assertThat(view.path("questions").get(0).path("needsReview").asBoolean()).isTrue();
    }
    @Test void stale_versions_and_unknown_confirmed_types_create_no_homework()throws Exception{
        var view=ready(upload(owner,UUID.randomUUID().toString()).path("id").asText());long before=homeworks.count();var request=registration(view);
        request.put("expectedVersion",-1);
        mvc.perform(post("/api/homeworks/pdf-imports/{id}/register",view.path("id").asText()).session(owner.session()).contentType("application/json").content(request.toString())).andExpect(status().isConflict());
        request.put("expectedVersion",view.path("version").asLong());((ObjectNode)request.path("questions").get(1)).put("typeId","made-up");
        mvc.perform(post("/api/homeworks/pdf-imports/{id}/register",view.path("id").asText()).session(owner.session()).contentType("application/json").content(request.toString())).andExpect(status().isBadRequest());
        assertThat(homeworks.count()).isEqualTo(before);
    }
    @Test void assistant_can_register_only_while_assigned() throws Exception {
        var assistant = fixture(owner.academy(), TeacherAcademyRole.ASSISTANT);
        var assignment = new ClassAssistant.PK(owner.clazz(), assistant.teacher());
        tx.executeWithoutResult(status -> em.persist(ClassAssistant.builder()
                .classId(owner.clazz()).teacherId(assistant.teacher()).build()));
        owner = new Fixture(assistant.teacher(), owner.academy(), owner.clazz(), assistant.session());
        var view = ready(upload(owner, UUID.randomUUID().toString()).path("id").asText());
        assertThat(register(view, registration(view)).path("state").asText()).isEqualTo("REGISTERED");
        tx.executeWithoutResult(status -> em.remove(em.find(ClassAssistant.class, assignment)));
        mvc.perform(get("/api/homeworks/pdf-imports/{id}", view.path("id").asText())
                .session(assistant.session())).andExpect(status().isForbidden());
    }

    @Test void rejects_other_teachers_other_academies_and_assistants()throws Exception{
        var view=ready(upload(owner,UUID.randomUUID().toString()).path("id").asText());var other=fixture(owner.academy(),TeacherAcademyRole.TEACHER);var foreign=fixture(null,TeacherAcademyRole.TEACHER);var assistant=fixture(owner.academy(),TeacherAcademyRole.ASSISTANT);
        for(var who:List.of(other,foreign,assistant)){
            mvc.perform(get("/api/homeworks/pdf-imports/{id}",view.path("id").asText()).session(who.session())).andExpect(status().isNotFound());
            mvc.perform(get("/api/homeworks/pdf-imports/{id}/document",view.path("id").asText()).session(who.session())).andExpect(status().isNotFound());
        }
        mvc.perform(get("/api/homeworks/pdf-config").session(assistant.session())).andExpect(status().isOk())
                .andExpect(jsonPath("$.quota.dailyLimit").isNumber())
                .andExpect(jsonPath("$.quota.remaining").isNumber())
                .andExpect(jsonPath("$.quota.limitedBySite").isBoolean());
        mvc.perform(get("/api/homeworks/pdf-config")).andExpect(status().isUnauthorized());
    }
    @Test void cancel_and_expiry_remove_only_drafts_and_never_registered_files()throws Exception{
        var view=ready(upload(owner,UUID.randomUUID().toString()).path("id").asText());
        var saved=register(view,registration(view));
        String savedId=saved.path("id").asText();var draft=ready(upload(owner,UUID.randomUUID().toString()).path("id").asText());String draftId=draft.path("id").asText();
        mvc.perform(delete("/api/homeworks/pdf-imports/{id}",draftId).session(owner.session())).andExpect(status().isNoContent());
        tx.executeWithoutResult(status->{for(String id:List.of(savedId,draftId)){var job=imports.findById(id).orElseThrow();job.setExpiresAt(LocalDateTime.of(2000,1,1,0,0));imports.save(job);}});
        service.purgeDrafts();assertThat(Files.exists(directory.resolve(draftId+".pdf"))).isFalse();assertThat(Files.exists(directory.resolve(savedId+".pdf"))).isTrue();
    }
    @Test void rejects_invalid_pdfs_before_ai_and_does_not_retry_ai_failure()throws Exception{
        mvc.perform(multipart("/api/homeworks/pdf-imports").file(new MockMultipartFile("file","fake.pdf","application/pdf",new byte[]{1,2,3,4,5}))
                .param("classId",owner.clazz().toString()).param("subjectId","ALG").param("requestKey",UUID.randomUUID().toString()).param("consent","true").session(owner.session())).andExpect(status().isBadRequest());
        verify(ai,never()).analyze(any(),anyList());doThrow(new IllegalStateException("mock failure")).when(ai).analyze(any(),anyList());
        var result=ready(upload(owner,UUID.randomUUID().toString()).path("id").asText());assertThat(result.path("state").asText()).isEqualTo("FAILED");verify(ai,times(1)).analyze(any(),anyList());
    }
}
