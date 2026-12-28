package com.example;
import com.example.entity.*;
import com.example.service.homeworkpdf.ExamPdfTypes.Region;
import com.example.repository.*;
import com.example.config.security.TenantContext;
import com.example.service.printnotebook.*;
import static com.example.service.printnotebook.PrintTypes.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Transactional;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.io.*;
import java.util.zip.*;

@SpringBootTest(properties={"app.print-notebook.enabled=true","app.print-notebook.cleanup-ms=86400000","app.security.csrf.enabled=true"})
@org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc
@ActiveProfiles("test") @Transactional
class PrintNotebookIntegrationTest {
    static Path dir;
    static {try{dir=Files.createTempDirectory("print-notebook-test-");}catch(IOException e){throw new RuntimeException(e);}}
    @DynamicPropertySource static void properties(DynamicPropertyRegistry r){r.add("app.homework-pdf.storage-dir",()->dir.toString());r.add("app.print-notebook.storage-dir",()->dir.toString());}
    @Autowired PrintNotebookService service;
    @Autowired com.fasterxml.jackson.databind.ObjectMapper mapper;
    @Autowired org.springframework.test.web.servlet.MockMvc mvc;
    @Autowired AcademyRepository academies;
    @Autowired AcademyClassRepository classes;
    @Autowired TestRepository tests;
    @Autowired StudentRepository students;
    @Autowired StudentSubmissionRepository submissions;
    @Autowired StudentSubmissionDetailRepository details;
    @Autowired TestQuestionRepository questions;
    @Autowired TeacherAcademyRepository memberships;
    @Autowired PrintNotebookJobRepository jobs;
    @Autowired ClassAssistantRepository assignments;

    @Test void assistantWorkerRequiresCurrentAssignment() {
        var classId = tests.findById(tid).orElseThrow().getAcademyClass().getId();
        memberships.save(TeacherAcademy.builder().teacherId(9002L).academyId(aid).role(TeacherAcademyRole.ASSISTANT).build());
        var assignment = assignments.save(ClassAssistant.builder().classId(classId).teacherId(9002L).build());
        TenantContext.set(9002L, aid, TeacherAcademyRole.ASSISTANT);
        var pc = service.register(tid, "조교 PC");
        TenantContext.clear();
        service.advertise(pc.token(), List.of(new Material("sample", version, tid, "자료", Set.of(1))));
        assignments.delete(assignment);
        assignments.flush();
        assertThrows(com.example.exception.ForbiddenException.class, () -> service.claim(pc.token()));
    }
    Long aid,tid,sid;
    final String version="a".repeat(64);
    void teacher(){TenantContext.set(9001L,aid,TeacherAcademyRole.TEACHER);}
    @BeforeEach void setup(){
        TenantContext.clear();var a=academies.save(Academy.builder().name("가상 학원").build());aid=a.getId();
        var c=classes.save(AcademyClass.builder().name("가상 반").academy(a).ownerTeacherId(9001L).build());
        memberships.save(TeacherAcademy.builder().teacherId(9001L).academyId(aid).role(TeacherAcademyRole.TEACHER).build());
        var t=tests.save(com.example.entity.Test.builder().title("가상 시험").academy(a).academyClass(c).build());tid=t.getId();
        var s=students.save(com.example.entity.Student.builder().name("가상 학생").grade("고1").school("가상고").academy(a).academyClass(c).build());sid=s.getId();
        var sub=submissions.save(StudentSubmission.builder().student(s).test(t).submittedAt(java.time.LocalDateTime.now()).build());
        for(int n=1;n<=3;n++){var q=questions.save(TestQuestion.builder().test(t).number(n).points(4d).questionType(QuestionType.ESSAY).build());details.save(StudentSubmissionDetail.builder().submission(sub).question(q).earnedPoints(n==1?Double.valueOf(2):n==2?Double.valueOf(4):null).build());}
        teacher();
    }
    @Autowired ExamPdfImportRepository pdfImports;
    @Autowired ExamPdfQuestionRepository pdfRows;
    @Autowired TeacherRepository teachers;
    @Autowired com.example.service.homeworkpdf.HomeworkPdfFiles pdfFiles;

    String addPdf(Long testId, String title) throws IOException {
        var test=tests.findById(testId).orElseThrow();
        var owner=teachers.save(Teacher.builder().name("가상").username(UUID.randomUUID().toString().substring(0,10)).pin("0000").build());
        var id=UUID.randomUUID().toString();
        byte[] bytes;
        try(var doc=new org.apache.pdfbox.pdmodel.PDDocument();var out=new ByteArrayOutputStream()){
            doc.addPage(new org.apache.pdfbox.pdmodel.PDPage());
            doc.addPage(new org.apache.pdfbox.pdmodel.PDPage());
            doc.save(out);bytes=out.toByteArray();
        }
        pdfFiles.write(id,bytes);
        var src=new ExamPdfImport();var now=LocalDateTime.now();
        src.setId(id);src.setAcademyId(aid);src.setClassId(test.getAcademyClass().getId());
        src.setTeacherId(owner.getId());src.setTestId(testId);src.setState("REGISTERED");
        src.setStorageKey(id);src.setOriginalFileName(title);src.setFileSha256(pdfFiles.hash(bytes));
        src.setFileSize((long)bytes.length);src.setPageCount(2);src.setQuestionPageCount(1);
        src.setSubjectId("MATH-LOW");src.setCatalogVersion(version);src.setAiModel("mock");
        src.setRequestKey(UUID.randomUUID().toString());src.setExpiresAt(now.plusDays(1));src.setCreatedAt(now);src.setUpdatedAt(now);
        pdfImports.saveAndFlush(src);
        for(var q:questions.findByTestIdOrderByNumber(testId)){
            var row=new ExamPdfQuestion();
            row.setId(UUID.randomUUID().toString());row.setImportId(id);row.setTestQuestionId(q.getId());
            if (q.getNumber()==1 && "S".equals(test.getTitle()))
                row.setConfirmedTypeId("type-a88a3b9d-a771-5091-bb8c-a7a232fc00ca");
            row.setPosition(q.getNumber());row.setSourceNumber(List.of("3","7","15").get(q.getNumber()-1));
            row.setRegionsJson("[{\"page\":1,\"x\":0,\"y\":0,\"width\":1,\"height\":0.2}]");
            row.setExtractedText("test");row.setReviewState("CONFIRMED");row.setClassificationReason("test");
            row.setPoints(q.getPoints());row.setFormat(q.getQuestionType().name());row.setMultipleAnswers(q.getMultipleAnswers());
            pdfRows.saveAndFlush(row);
        }
        return id;
    }

    @Test void pdfUsesOriginalNumbersInApprovedHwpxPackage() throws Exception {
        var worker=worker();teacher();
        var id=addPdf(tid,"A");
        var job=create();TenantContext.clear();
        var claim=service.claim(worker.token());
        assertEquals(job.id(),claim.id());
        assertEquals(List.of(3,7,15),claim.snapshot().students().getFirst().questions().stream()
                .map(PrintTypes.Question::number).toList());
        pdfFiles.delete(id);
    }

    @Test void pdfPairIsScopedAndFencedByRegrading() throws Exception {
        var worker=worker();teacher();
        String id=addPdf(tid,"A");
        var test=tests.findById(tid).orElseThrow();
        var other=tests.save(com.example.entity.Test.builder().title("S").academy(test.getAcademy()).academyClass(test.getAcademyClass()).build());
        for(int n=1;n<=3;n++) questions.save(TestQuestion.builder().test(other).number(n).points(4d).questionType(QuestionType.ESSAY).build());
        String alt=addPdf(other.getId(),"S");
        var mismatch=pdfRows.findByImportIdOrderByPositionAsc(alt).getFirst();
        mismatch.setPoints(2d);pdfRows.saveAndFlush(mismatch);
        assertEquals(1,service.preview(tid).forms().size());
        mismatch.setPoints(4d);pdfRows.saveAndFlush(mismatch);
        var preview=service.preview(tid);
        assertEquals("3",preview.forms().getFirst().items().getFirst().source());
        assertEquals(2,preview.forms().size());
        var form=preview.forms().getLast();
        assertEquals(alt,form.id());
        var qid=questions.findByTestIdOrderByNumber(tid).getFirst().getId();
        assertEquals(List.of(qid),preview.errors().get(sid));
        var question=new NotebookPdf.Clip("3",new Region(1,0,0,1,.2),new Region(1,.02,.01,.06,.04),true);
        var solution=new NotebookPdf.Clip("3",new Region(2,0,0,1,.2),new Region(2,.02,.01,.06,.04),true);
        var review=new PdfReview(preview.revision(),List.of(new Reviewed(alt,qid,new NotebookPdf.Pair("3",question,solution))));
        var request=new CreateRequest(UUID.randomUUID().toString(),List.of(new StudentChoice(sid,alt,form.version())),review);
        var job=service.create(tid,request);
        assertEquals(job.id(),service.create(tid,request).id());
        TenantContext.clear();
        assertNull(service.claim(worker.token()));
        var claim=service.claim(worker.token(),true);
        assertNotNull(claim);
        assertNull(claim.snapshot().pdf());
        var images=service.images(worker.token(),job.id(),claim.leaseToken(),0,1);
        assertEquals("S",images.title());
        assertTrue(images.questionMargin()>0 && images.solutionMargin()>0);
        assertEquals("조건의 부정과 진리집합",images.typePath().getLast());
        assertEquals("3",images.source());assertEquals(1,images.number());
        assertNotNull(javax.imageio.ImageIO.read(new ByteArrayInputStream(images.solution())));
        assertThrows(org.springframework.web.server.ResponseStatusException.class,()->service.images(worker.token(),job.id(),claim.leaseToken(),1,1));
        assertThrows(org.springframework.web.server.ResponseStatusException.class,()->service.images(worker.token(),job.id(),"expired",0,1));
        teacher();
        var sub=submissions.findByTestId(tid).getFirst();
        var d=details.findBySubmissionId(sub.getId()).stream().filter(x->qid.equals(x.getQuestion().getId())).findFirst().orElseThrow();
        d.setEarnedPoints(4d);details.saveAndFlush(d);TenantContext.clear();
        assertThrows(org.springframework.web.server.ResponseStatusException.class,()->service.images(worker.token(),job.id(),claim.leaseToken(),0,1));
        var bytes=archive();
        assertThrows(org.springframework.web.server.ResponseStatusException.class,()->service.upload(worker.token(),job.id(),claim.leaseToken(),bytes,PrintFiles.hash(bytes)));
        TenantContext.set(9001L,aid,TeacherAcademyRole.ASSISTANT);
        assertThrows(com.example.exception.ForbiddenException.class,()->service.preview(tid));
        pdfFiles.delete(id);pdfFiles.delete(alt);
    }
    private NotebookPdf.Pair sheetPair(String n, double y) {
        var q=new NotebookPdf.Clip(n,new Region(1,.02,y,.45,.2),new Region(1,.03,y+.01,.03,.02),true);
        var s=new NotebookPdf.Clip(n,new Region(2,.02,y,.45,.2),new Region(2,.03,y+.01,.03,.02),true);
        return new NotebookPdf.Pair(n,q,s);
    }

    @Test void extendsLegacySheetWithoutDroppingOtherRegions() throws Exception {
        teacher();
        var id=addPdf(tid,"A");
        var version=service.areas(tid).form().version();
        var original=List.of(sheetPair("3",.05),sheetPair("7",.35),sheetPair("15",.65));
        var saved=service.saveAreas(tid,new AreaUpdate(id,version,null,original));
        var pair=original.getFirst();
        var q=pair.question();
        var a=pair.solution();
        var extended=new NotebookPdf.Pair("3",
                new NotebookPdf.Clip("3",q.bounds(),q.printedNumber(),true,List.of(new Region(1,.55,.1,.4,.2))),
                new NotebookPdf.Clip("3",a.bounds(),a.printedNumber(),true,List.of(new Region(2,.55,.1,.4,.2))));
        var updated=service.saveAreas(tid,new AreaUpdate(id,version,saved.revision(),
                List.of(extended,original.get(1),original.get(2)),true));
        var loaded=service.areas(tid);
        assertEquals(updated,loaded);
        assertEquals(saved.layout().solution().get("7"),loaded.layout().solution().get("7"));
        assertEquals(extended.question().continuations(),loaded.layout().question().get("3").continuations());
        assertEquals(extended.solution().continuations(),loaded.layout().solution().get("3").continuations());
        assertThrows(org.springframework.web.server.ResponseStatusException.class,
                ()->service.saveAreas(tid,new AreaUpdate(id,version,loaded.revision(),original)));
        assertEquals(loaded,service.areas(tid));
    }

    @Test void savesWholeSheetAcrossSessionsAndFencesStaleChanges() throws Exception {
        var pc=worker();teacher();
        String id=addPdf(tid,"A");
        var initial=service.areas(tid);
        assertNull(initial.revision());
        var form=initial.form();
        var pairs=List.of(sheetPair("3",.05),sheetPair("7",.35),sheetPair("15",.65));
        var save=new AreaUpdate(id,form.version(),null,pairs);
        assertThrows(org.springframework.web.server.ResponseStatusException.class,()->service.saveAreas(tid,
                new AreaUpdate(id,form.version(),null,pairs.subList(0,2))));
        var saved=service.saveAreas(tid,save);
        assertNotNull(saved.revision());
        TenantContext.clear();teacher();
        assertEquals(saved,service.areas(tid));
        assertThrows(org.springframework.web.server.ResponseStatusException.class,()->service.saveAreas(tid,save));
        var preview=service.preview(tid);
        assertEquals(saved.revision(),preview.confirmed().get(id));
        assertEquals(3,preview.layouts().get(id).solution().size());
        var qid=preview.errors().get(sid).getFirst();
        var student=List.of(new StudentChoice(sid,id,form.version()));
        var review=new PdfReview(preview.revision(),List.of(new Reviewed(id,qid,pairs.getFirst())));
        var job=service.create(tid,new CreateRequest(UUID.randomUUID().toString(),student,review));
        service.saveAreas(tid,new AreaUpdate(id,form.version(),saved.revision(),
                List.of(sheetPair("3",.08),pairs.get(1),pairs.get(2))));
        assertThrows(org.springframework.web.server.ResponseStatusException.class,()->service.create(tid,
                new CreateRequest(UUID.randomUUID().toString(),student,review)));
        TenantContext.clear();
        assertEquals(job.id(),service.claim(pc.token(),true).id());
        pdfFiles.delete(id);
        assertNull(pdfFiles.readAreas(id));
    }

    @Test void reviewWithoutSubmissionsUsesExistingTeacherPermissions() throws Exception {
        var t=tests.findById(tid).orElseThrow();
        var empty=tests.save(com.example.entity.Test.builder().title("B").academy(t.getAcademy()).academyClass(t.getAcademyClass()).build());
        for(int i=1;i<=3;i++) questions.save(TestQuestion.builder().test(empty).number(i).points(4d).questionType(QuestionType.ESSAY).build());
        var id=addPdf(empty.getId(),"B");
        var sheet=service.areas(empty.getId());
        assertEquals(3,sheet.form().items().size());
        var update=new AreaUpdate(id,sheet.form().version(),null,
                List.of(sheetPair("3",.05),sheetPair("7",.35),sheetPair("15",.65)));
        assertThrows(org.springframework.web.server.ResponseStatusException.class,()->service.saveAreas(tid,update));
        TenantContext.set(9001L,aid,TeacherAcademyRole.ASSISTANT);
        assertThrows(com.example.exception.ForbiddenException.class,()->service.saveAreas(empty.getId(),update));
        TenantContext.set(9001L,aid+1,TeacherAcademyRole.TEACHER);
        assertThrows(com.example.exception.ForbiddenException.class,()->service.areas(empty.getId()));
        teacher();
        assertNotNull(service.saveAreas(empty.getId(),update).revision());
        pdfFiles.delete(id);
    }

    @Test void fullReviewHttpRequiresCsrfAndIsVisibleFromAnotherSession() throws Exception {
        String id=addPdf(tid,"S");
        TenantContext.clear();
        var url="/api/tests/"+tid+"/print-notebooks/pdf/areas";
        var first=new org.springframework.mock.web.MockHttpSession();
        var second=new org.springframework.mock.web.MockHttpSession();
        for(var session:List.of(first,second)) {
            session.setAttribute("userId",9001L);
            session.setAttribute("userRole","TEACHER");
            session.setAttribute("activeAcademyId",aid);
            session.setAttribute("activeRole","TEACHER");
        }
        var status=org.springframework.test.web.servlet.result.MockMvcResultMatchers.status();
        var read=mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(url)
                .session(first)).andExpect(status.isOk()).andReturn();
        var sheet=mapper.readValue(read.getResponse().getContentAsByteArray(),AreaSheet.class);
        var update=new AreaUpdate(id,sheet.form().version(),null,List.of(
                sheetPair("3",.05),sheetPair("7",.35),sheetPair("15",.65)));
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(url)
                .session(first).contentType("application/json").content(mapper.writeValueAsBytes(update)))
                .andExpect(status.isForbidden());
        var saved=mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(url)
                .session(first).with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf())
                .contentType("application/json").content(mapper.writeValueAsBytes(update))).andExpect(status.isOk()).andReturn();
        var other=mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(url)
                .session(second)).andExpect(status.isOk()).andReturn();
        assertEquals(mapper.readTree(saved.getResponse().getContentAsByteArray()),mapper.readTree(other.getResponse().getContentAsByteArray()));
        assertNotNull(mapper.readValue(other.getResponse().getContentAsByteArray(),AreaSheet.class).revision());
        pdfFiles.delete(id);
    }

    @AfterEach void clear(){TenantContext.clear();}
    Registration worker(){teacher();var r=service.register(tid,"가상 PC");TenantContext.clear();service.advertise(r.token(),List.of(new Material("sample",version,tid,"가상 자료",Set.of(1,2,3))));return r;}
    JobView create(){teacher();return service.create(tid,new CreateRequest(UUID.randomUUID().toString(),List.of(new StudentChoice(sid,"sample",version))));}
    @Test void completeSnapshotClaimUploadDownload()throws Exception{
        var w=worker();var j=create();TenantContext.clear();var claim=service.claim(w.token());assertEquals(j.id(),claim.id());
        assertEquals(2d,claim.snapshot().students().getFirst().questions().getFirst().score());
        assertEquals("ungraded",claim.snapshot().students().getFirst().questions().get(2).state());
        assertNull(service.claim(w.token()));byte[] data=archive();service.upload(w.token(),j.id(),claim.leaseToken(),data,PrintFiles.hash(data));
        service.upload(w.token(),j.id(),claim.leaseToken(),data,PrintFiles.hash(data));teacher();assertArrayEquals(data,service.download(tid,j.id()));assertEquals("NEEDS_REVIEW",service.list(tid).getFirst().status());
    }
    @Test void idempotency(){worker();teacher();var request=new CreateRequest(UUID.randomUUID().toString(),List.of(new StudentChoice(sid,"sample",version)));assertEquals(service.create(tid,request).id(),service.create(tid,request).id());}
    @Test void revokedTokenAndOtherAcademyDenied(){var w=worker();teacher();service.revoke(tid,w.id());TenantContext.clear();assertThrows(Exception.class,()->service.claim(w.token()));TenantContext.set(9001L,aid+100,TeacherAcademyRole.TEACHER);assertThrows(Exception.class,()->service.list(tid));}
    @Test void oldLeaseCannotOverwrite()throws Exception{
        var a=worker();var b=worker();var j=create();TenantContext.clear();var old=service.claim(a.token());jobs.findById(j.id()).orElseThrow().leaseUntil=Instant.now().minusSeconds(1);var next=service.claim(b.token());assertNotEquals(old.leaseToken(),next.leaseToken());assertThrows(Exception.class,()->service.upload(a.token(),j.id(),old.leaseToken(),archive(),PrintFiles.hash(archive())));
    }
    @Test void missingMaterialAndRemovedMembershipDenied(){var w=worker();teacher();assertThrows(Exception.class,()->service.create(tid,new CreateRequest(UUID.randomUUID().toString(),List.of(new StudentChoice(sid,"missing",version)))));memberships.deleteByTeacherIdAndAcademyId(9001L,aid);TenantContext.clear();assertThrows(Exception.class,()->service.claim(w.token()));}
    @Test void archiveTraversalRejected()throws Exception{var out=new ByteArrayOutputStream();try(var z=new ZipOutputStream(out)){z.putNextEntry(new ZipEntry("../x.hwpx"));z.write(new byte[]{1});z.closeEntry();}assertThrows(IOException.class,()->PrintFiles.validate(out.toByteArray(),1));}
    @Test void httpCsrfAndStudentAndWorkerIsolation()throws Exception{
        var w=worker();TenantContext.clear();
        var teacherSession=new org.springframework.mock.web.MockHttpSession();teacherSession.setAttribute("userId",9001L);teacherSession.setAttribute("userRole","TEACHER");teacherSession.setAttribute("activeAcademyId",aid);teacherSession.setAttribute("activeRole","TEACHER");
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/tests/"+tid+"/print-notebooks").session(teacherSession)).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/tests/"+tid+"/print-notebooks").session(teacherSession).contentType("application/json").content("{}")) .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isForbidden());
        var studentSession=new org.springframework.mock.web.MockHttpSession();studentSession.setAttribute("userId",sid);studentSession.setAttribute("userRole","STUDENT");studentSession.setAttribute("studentAcademyId",aid);
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/tests/"+tid+"/print-notebooks").session(studentSession)).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isForbidden());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/print-worker/claim").header("Authorization","Bearer "+w.token())).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isNoContent());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/print-worker/claim").header("Authorization","Bearer invalid")).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isUnauthorized());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/tests/"+tid+"/print-notebooks").header("Authorization","Bearer "+w.token())).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isUnauthorized());
    }
    @Test void browserSessionsCannotAuthenticateAsPrintWorkers() throws Exception {
        TenantContext.clear();
        for (String role : List.of("TEACHER", "STUDENT", "GUARDIAN")) {
            var session = new org.springframework.mock.web.MockHttpSession();
            session.setAttribute("userId", "STUDENT".equals(role) ? sid : 9001L);
            session.setAttribute("userRole", role);
            mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                            .post("/api/print-worker/claim").session(session)
                            .header("Authorization", "Basic browser-session"))
                    .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isUnauthorized());
            mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                            .post("/api/print-worker/claim").session(session)
                            .header("Authorization", "Bearer invalid"))
                    .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isUnauthorized());
        }
    }
    @Test void httpRequestThroughWorkerUploadToTeacherDownload()throws Exception{
        var w=worker();TenantContext.clear();
        var session=new org.springframework.mock.web.MockHttpSession();session.setAttribute("userId",9001L);session.setAttribute("userRole","TEACHER");session.setAttribute("activeAcademyId",aid);session.setAttribute("activeRole","TEACHER");
        var request=new CreateRequest(UUID.randomUUID().toString(),List.of(new StudentChoice(sid,"sample",version)));
        var result=mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/tests/"+tid+"/print-notebooks").session(session).with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf()).contentType("application/json").content(mapper.writeValueAsBytes(request))).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk()).andReturn();
        String id=mapper.readTree(result.getResponse().getContentAsByteArray()).get("id").asText();
        var claimed=mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/print-worker/claim").header("Authorization","Bearer "+w.token())).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk()).andReturn();
        String lease=mapper.readTree(claimed.getResponse().getContentAsByteArray()).get("leaseToken").asText();byte[] data=archive();
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put("/api/print-worker/"+id+"/artifact").header("Authorization","Bearer "+w.token()).header("X-Lease-Token",lease).header("X-Content-SHA256",PrintFiles.hash(data)).contentType("application/zip").content(data)).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/tests/"+tid+"/print-notebooks/"+id+"/download").session(session)).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk()).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content().bytes(data));
    }
    static byte[] archive()throws IOException{
        var h=new ByteArrayOutputStream();try(var z=new ZipOutputStream(h)){for(String name:List.of("mimetype","Contents/header.xml","Contents/section0.xml")){z.putNextEntry(new ZipEntry(name));z.write("test".getBytes());z.closeEntry();}}
        var out=new ByteArrayOutputStream();try(var z=new ZipOutputStream(out)){z.putNextEntry(new ZipEntry("sample.hwpx"));z.write(h.toByteArray());z.closeEntry();}return out.toByteArray();
    }
}
