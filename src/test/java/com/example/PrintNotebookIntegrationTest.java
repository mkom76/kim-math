package com.example;
import com.example.entity.*;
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
    @DynamicPropertySource static void properties(DynamicPropertyRegistry r){r.add("app.print-notebook.storage-dir",()->dir.toString());}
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
