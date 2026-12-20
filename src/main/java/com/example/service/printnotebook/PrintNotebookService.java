package com.example.service.printnotebook;
import com.example.config.security.TenantContext;
import com.example.entity.*;
import com.example.repository.*;
import com.example.service.AuthorizationService;
import com.example.service.TestService;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.core.type.TypeReference;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import java.time.*;
import java.util.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.io.IOException;
import static com.example.service.printnotebook.PrintTypes.*;

@Service @RequiredArgsConstructor
public class PrintNotebookService {
    private final PrintNotebookJobRepository jobs;
    private final PrintNotebookWorkerRepository workers;
    private final TestRepository tests;
    private final StudentRepository students;
    private final TeacherAcademyRepository memberships;
    private final StudentSubmissionRepository submissions;
    private final StudentSubmissionDetailRepository details;
    private final TestQuestionRepository questions;
    private final AuthorizationService auth;
    private final TestService testService;
    private final ObjectMapper mapper;
    private final PrintFiles files;
    private final PdfNotebookLink pdfLink;
    @Value("${app.print-notebook.enabled:false}") private boolean enabled;
    private static ResponseStatusException error(HttpStatus status,String message){return new ResponseStatusException(status,message);}
    private void ready(){if(!enabled||!files.configured())throw error(HttpStatus.SERVICE_UNAVAILABLE,"오답노트 제작 기능 준비 중입니다.");}
    private com.example.entity.Test teacherTest(Long id) {
        ready();
        if(TenantContext.current()==null || TenantContext.current().role()==null)throw error(HttpStatus.FORBIDDEN,"교사 권한이 필요합니다.");
        var t=tests.findById(id).orElseThrow(()->error(HttpStatus.NOT_FOUND,"시험 없음"));auth.assertCanAccessTest(t);return t;
    }
    private String json(Object o){try{return mapper.writeValueAsString(o);}catch(Exception e){throw new IllegalStateException(e);}}
    private Snapshot snapshot(PrintNotebookJob j){try{return mapper.readValue(j.payload,Snapshot.class);}catch(Exception e){throw new IllegalStateException(e);}}
    private List<Material> catalog(PrintNotebookWorker w){try{return w.catalog==null?List.of():mapper.readValue(w.catalog,new TypeReference<List<Material>>(){});}catch(Exception e){throw new IllegalStateException(e);}}
    private static boolean expired(PrintNotebookJob j){return !j.expiresAt.isAfter(Instant.now());}
    private JobView view(PrintNotebookJob j){return new JobView(j.id,expired(j)?"EXPIRED":j.status,j.createdAt,j.expiresAt,snapshot(j).students().size(),j.errorCode,!expired(j)&&j.artifactKey!=null&&j.status.equals("NEEDS_REVIEW"));}

    @Transactional(readOnly=true)
    public List<Material> materials(Long testId){
        var t=teacherTest(testId);Map<String,Material> latest=new LinkedHashMap<>();
        workers.findByAcademyIdAndClassId(t.getAcademy().getId(),t.getAcademyClass().getId()).stream()
            .filter(w->!w.revoked).sorted(Comparator.comparing((PrintNotebookWorker w)->w.lastSeen,Comparator.nullsLast(Comparator.reverseOrder())))
            .flatMap(w->catalog(w).stream()).filter(m->testId.equals(m.examId())).forEach(m->latest.putIfAbsent(m.id(),m));
        return List.copyOf(latest.values());
    }
    @Transactional(readOnly=true)
    public List<WorkerView> workerList(Long testId){var t=teacherTest(testId);return workers.findByAcademyIdAndClassId(t.getAcademy().getId(),t.getAcademyClass().getId()).stream().map(w->new WorkerView(w.id,w.name,w.lastSeen,w.revoked)).toList();}
    @Transactional
    public Registration register(Long testId,String name){
        var t=teacherTest(testId);auth.assertNotAssistant();
        if(name==null||name.isBlank()||name.length()>80)throw error(HttpStatus.BAD_REQUEST,"PC 이름을 입력하세요.");
        if(workers.findByAcademyIdAndClassId(t.getAcademy().getId(),t.getAcademyClass().getId()).stream().filter(w->!w.revoked).count()>=20)throw error(HttpStatus.CONFLICT,"반별 PC 등록 한도입니다.");
        byte[] secret=new byte[32];new SecureRandom().nextBytes(secret);String token=Base64.getUrlEncoder().withoutPadding().encodeToString(secret);
        var w=new PrintNotebookWorker();w.id=UUID.randomUUID().toString();w.academyId=t.getAcademy().getId();w.classId=t.getAcademyClass().getId();w.ownerId=TenantContext.current().teacherId();w.name=name;w.createdAt=Instant.now();w.tokenHash=PrintFiles.hash(token.getBytes(StandardCharsets.UTF_8));workers.save(w);
        return new Registration(w.id,w.id+"."+token);
    }
    @Transactional
    public void revoke(Long testId,String id){var t=teacherTest(testId);auth.assertNotAssistant();var w=workers.locked(id).orElseThrow(()->error(HttpStatus.NOT_FOUND,"PC 없음"));if(!w.academyId.equals(t.getAcademy().getId())||!w.classId.equals(t.getAcademyClass().getId()))throw error(HttpStatus.FORBIDDEN,"다른 반 PC입니다.");w.revoked=true;w.tokenHash="revoked";}

    @Transactional
    public JobView create(Long testId,CreateRequest request){
        var t=teacherTest(testId);
        if(request==null||request.requestKey()==null||!request.requestKey().matches("[a-f0-9-]{36}")||request.students()==null||request.students().isEmpty()||request.students().size()>100)throw error(HttpStatus.BAD_REQUEST,"제작 대상 오류");
        // Preserve the existing test-first order used by OMR writes (including their student FK locks).
        tests.findByIdForQuestionWrite(testId).orElseThrow();
        Set<Long> active=new HashSet<>();testService.getSubmissionRoster(testId).forEach(r->active.add(r.getStudentId()));
        Set<Long> selectedIds=new TreeSet<>();
        for(var choice:request.students()) {
            if(choice==null||choice.studentId()==null||!selectedIds.add(choice.studentId())||!active.contains(choice.studentId()))throw error(HttpStatus.BAD_REQUEST,"제작 대상 학생이 일치하지 않습니다.");
        }
        // Erasure uses these same student rows: a stale roster must never recreate a purged snapshot.
        for(Long id:selectedIds) {
            var student=students.findLockedById(id).orElseThrow(()->error(HttpStatus.CONFLICT,"학생 정보가 변경되었습니다. 대상을 다시 선택해주세요."));
            if(student.getAcademy()==null||!t.getAcademy().getId().equals(student.getAcademy().getId()))throw error(HttpStatus.FORBIDDEN,"다른 학원의 학생입니다.");
        }
        var old=jobs.findByTestIdAndRequestKey(testId,request.requestKey());if(old.isPresent())return view(old.get());
        if(jobs.findTop50ByTestIdOrderByCreatedAtDesc(testId).stream().filter(j->!expired(j)&&Set.of("QUEUED","RUNNING").contains(j.status)).count()>=5)throw error(HttpStatus.CONFLICT,"진행 중인 제작이 많습니다.");
        if(request.pdf()!=null) return enqueue(t,request,pdfLink.prepare(t,request));
        Map<Long,StudentSubmission> byStudent=new HashMap<>();for(var s:submissions.findByTestId(testId))byStudent.put(s.getStudent().getId(),s);
        List<Material> available=materials(testId);List<PrintTypes.Student> selected=new ArrayList<>();Set<Long> seen=new HashSet<>();
        var qs=questions.findByTestIdOrderByNumber(testId);
        var numbers=pdfLink.packageNumbers(t,qs);
        for(var choice:request.students()) {
            if(!seen.add(choice.studentId())||!active.contains(choice.studentId()))throw error(HttpStatus.BAD_REQUEST,"제작 대상 학생이 일치하지 않습니다.");
            var submission=byStudent.get(choice.studentId());if(submission==null)continue;
            var material=available.stream().filter(m->m.id().equals(choice.packageId())&&m.version().equals(choice.version())).findFirst().orElseThrow(()->error(HttpStatus.CONFLICT,"시험 자료 준비가 필요합니다."));
            Map<Long,StudentSubmissionDetail> ds=new HashMap<>();for(var d:details.findBySubmissionId(submission.getId()))ds.put(d.getQuestion().getId(),d);
            List<Question> result=new ArrayList<>();boolean wrong=false;
            for(var q:qs){
                var d=ds.get(q.getId());Double score=score(q,d);double max=q.getPoints();
                if(!Double.isFinite(max)||max<=0||score!=null&&(!Double.isFinite(score)||score<0||score>max))throw error(HttpStatus.CONFLICT,"채점 점수 확인이 필요합니다.");
                int sourceNumber=numbers.get(q.getId());
                result.add(new Question(sourceNumber,score==null?"ungraded":"graded",score,max));
                if(score!=null&&score<max){wrong=true;if(!material.questions().contains(sourceNumber))throw error(HttpStatus.CONFLICT,sourceNumber+"번 자료 준비가 필요합니다.");}
            }
            if(wrong)selected.add(new PrintTypes.Student(choice.studentId().toString(),submission.getStudent().getName(),"submitted",result,material.id(),material.version()));
        }
        if(selected.isEmpty())throw error(HttpStatus.BAD_REQUEST,"채점된 오답이 없습니다. 미채점은 포함하지 않습니다.");
        return enqueue(t,request,new Snapshot(1,testId,selected));
    }
    private JobView enqueue(com.example.entity.Test t, CreateRequest request, Snapshot data) {
        var testId=t.getId();
        var j=new PrintNotebookJob();j.id=UUID.randomUUID().toString();j.academyId=t.getAcademy().getId();j.classId=t.getAcademyClass().getId();j.testId=testId;j.lessonId=t.getLesson()==null?null:t.getLesson().getId();j.requestedBy=TenantContext.current().teacherId();j.requestKey=request.requestKey();j.status="QUEUED";j.createdAt=Instant.now();j.expiresAt=j.createdAt.plus(Duration.ofDays(30));j.payload=json(data);j.payloadHash=PrintFiles.hash(j.payload.getBytes(StandardCharsets.UTF_8));jobs.save(j);return view(j);
    }
    public static Double score(TestQuestion q,StudentSubmissionDetail d){if(d==null)return null;if(q.getQuestionType()==QuestionType.ESSAY)return d.getEarnedPoints();return d.getIsCorrect()==null?null:(d.getIsCorrect()?q.getPoints():0d);}
    @Transactional(readOnly=true)
    public List<JobView> list(Long testId){teacherTest(testId);return jobs.findTop50ByTestIdOrderByCreatedAtDesc(testId).stream().map(this::view).toList();}
    @Transactional
    public byte[] download(Long testId,String id)throws IOException{teacherTest(testId);var j=jobs.locked(id).orElseThrow(()->error(HttpStatus.NOT_FOUND,"제작 없음"));if(!j.testId.equals(testId)||!view(j).downloadable())throw error(HttpStatus.NOT_FOUND,"다운로드할 파일이 없습니다.");var current=snapshot(j);if(current.schema_version()==2)pdfLink.verify(teacherTest(testId),current);byte[] data=files.read(j.artifactKey);if(!PrintFiles.hash(data).equals(j.artifactHash))throw new IOException("Artifact hash mismatch");return data;}

    private PrintNotebookWorker worker(String token){
        ready();if(token==null||token.length()>150)throw error(HttpStatus.UNAUTHORIZED,"PC 인증 필요");String[] s=token.split("\\.",2);if(s.length!=2)throw error(HttpStatus.UNAUTHORIZED,"PC 인증 필요");
        var w=workers.locked(s[0]).orElseThrow(()->error(HttpStatus.UNAUTHORIZED,"PC 인증 필요"));
        if(w.revoked||!MessageDigest.isEqual(w.tokenHash.getBytes(StandardCharsets.UTF_8),PrintFiles.hash(s[1].getBytes(StandardCharsets.UTF_8)).getBytes(StandardCharsets.UTF_8)))throw error(HttpStatus.UNAUTHORIZED,"PC 인증 실패");
        // Re-check the registering teacher's current scope on every request, not only at registration.
        var membership=memberships.findByTeacherIdAndAcademyId(w.ownerId,w.academyId).orElseThrow(()->error(HttpStatus.UNAUTHORIZED,"PC 등록자의 학원 권한이 만료되었습니다."));
        if(membership.getRole()==TeacherAcademyRole.ASSISTANT)throw error(HttpStatus.FORBIDDEN,"PC 등록 권한 만료");
        TenantContext.set(w.ownerId,w.academyId,membership.getRole());
        try{auth.assertCanAccess(w.academyId,w.classId);}finally{TenantContext.clear();}
        w.lastSeen=Instant.now();return w;
    }
    @Transactional
    public void advertise(String token,List<Material> catalog){
        var w=worker(token);if(catalog==null||catalog.size()>200)throw error(HttpStatus.BAD_REQUEST,"자료 목록 오류");Set<String> seen=new HashSet<>();
        for(var m:catalog)if(m.id()==null||!m.id().matches("[a-z0-9-]{1,80}")||m.version()==null||!m.version().matches("[a-f0-9]{64}")||m.examId()==null||m.title()==null||m.title().length()>150||m.questions()==null||m.questions().size()>300||m.questions().stream().anyMatch(n->n==null||n<1)||!seen.add(m.id()))throw error(HttpStatus.BAD_REQUEST,"자료 목록 오류");
        for(var m:catalog){var t=tests.findById(m.examId()).orElseThrow(()->error(HttpStatus.BAD_REQUEST,"시험 없음"));if(!t.getAcademy().getId().equals(w.academyId)||!t.getAcademyClass().getId().equals(w.classId))throw error(HttpStatus.FORBIDDEN,"등록 반의 자료만 허용됩니다.");}
        w.catalog=json(catalog);
    }
    @Transactional(readOnly=true)
    public AreaSheet areas(Long testId) { return pdfLink.areas(teacherTest(testId)); }

    @Transactional
    public AreaSheet saveAreas(Long testId, AreaUpdate update) {
        var test = teacherTest(testId);
        tests.findByIdForQuestionWrite(testId).orElseThrow();
        return pdfLink.saveAreas(test,update);
    }

    @Transactional(readOnly=true)
    public PdfPreview preview(Long testId) { return pdfLink.preview(teacherTest(testId)); }

    @Transactional(readOnly=true)
    public byte[] page(Long testId,String source,int page) throws IOException {
        return pdfLink.page(teacherTest(testId),source,page);
    }

    private void requester(PrintNotebookJob j) {
        var membership = memberships.findByTeacherIdAndAcademyId(j.requestedBy,j.academyId)
                .orElseThrow(()->error(HttpStatus.FORBIDDEN,"제작 권한이 만료됐습니다."));
        TenantContext.set(j.requestedBy,j.academyId,membership.getRole());
    }

    private void verifyPdf(PrintNotebookJob j, Snapshot data) {
        if (data.schema_version()!=2) return;
        try {
            requester(j);
            pdfLink.verify(teacherTest(j.testId),data);
        } finally { TenantContext.clear(); }
    }

    @Transactional
    public NotebookPdf.Images images(String token,String id,String lease,int student,int number) throws IOException {
        var j=leased(worker(token),id,lease);
        running(j);
        var data=snapshot(j);
        if(data.schema_version()!=2) throw error(HttpStatus.CONFLICT,"PDF 작업이 아닙니다.");
        try {
            requester(j);
            var test=teacherTest(j.testId);
            pdfLink.verify(test,data);
            var images=pdfLink.images(test,data,student,number);
            running(j);
            return images;
        } finally { TenantContext.clear(); }
    }

    private boolean capable(PrintNotebookWorker w,PrintNotebookJob j){return snapshot(j).students().stream().allMatch(s->catalog(w).stream().anyMatch(m->m.examId().equals(j.testId)&&m.id().equals(s.package_id())&&m.version().equals(s.package_version())));}
    @Transactional
    public Claim claim(String token){return claim(token,false);}
    @Transactional
    public Claim claim(String token,boolean supportsPdf){
        var w=worker(token);
        for(String id:jobs.candidates(w.academyId,w.classId,org.springframework.data.domain.PageRequest.of(0,100))){
            var found=jobs.locked(id);if(found.isEmpty())continue;var j=found.get();
            if(expired(j)||!Set.of("QUEUED","RUNNING").contains(j.status)||j.status.equals("RUNNING")&&j.leaseUntil.isAfter(Instant.now()))continue;
            var data=snapshot(j);
            if(data.schema_version()==2) {
                if(!supportsPdf)continue;
                try { verifyPdf(j,data); }
                catch(ResponseStatusException | com.example.exception.ForbiddenException e) {
                    j.status="FAILED";j.errorCode="PDF_CHANGED";continue;
                }
            } else if(!capable(w,j)) continue;
            if(j.attempts>=3){j.status="FAILED";j.errorCode="LEASE_RETRY_LIMIT";continue;}
            j.status="RUNNING";j.workerId=w.id;j.leaseToken=UUID.randomUUID().toString();j.leaseUntil=Instant.now().plusSeconds(180);j.attempts++;
            return new Claim(j.id,j.leaseToken,j.payloadHash,data.schema_version()==2 ? new Snapshot(2,j.testId,data.students()) : data);
        }return null;
    }
    private PrintNotebookJob leased(PrintNotebookWorker w,String id,String lease){var j=jobs.locked(id).orElseThrow(()->error(HttpStatus.NOT_FOUND,"작업 없음"));if(!j.academyId.equals(w.academyId)||!j.classId.equals(w.classId)||!w.id.equals(j.workerId)||!Objects.equals(j.leaseToken,lease)||expired(j))throw error(HttpStatus.CONFLICT,"작업 소유권 만료");return j;}
    private void running(PrintNotebookJob j){if(!j.status.equals("RUNNING")||!j.leaseUntil.isAfter(Instant.now()))throw error(HttpStatus.CONFLICT,"작업 점유 만료");}
    @Transactional
    public void heartbeat(String token,String id,String lease){var j=leased(worker(token),id,lease);running(j);j.leaseUntil=Instant.now().plusSeconds(180);}
    @Transactional
    public void fail(String token,String id,String lease,String code){var j=leased(worker(token),id,lease);running(j);j.status="FAILED";j.errorCode=Set.of("MATERIAL_MISSING","BUILD_FAILED","VALIDATION_FAILED").contains(code)?code:"BUILD_FAILED";}
    @Transactional(rollbackFor=Exception.class)
    public void upload(String token,String id,String lease,byte[] data,String hash)throws IOException{
        var j=leased(worker(token),id,lease);String actual=PrintFiles.hash(data);
        if(!actual.equals(hash))throw error(HttpStatus.BAD_REQUEST,"파일 해시 불일치");
        if(j.status.equals("NEEDS_REVIEW")&&actual.equals(j.artifactHash))return;
        running(j);verifyPdf(j,snapshot(j));PrintFiles.validate(data,snapshot(j).students().size());String key=files.write(data);
        org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(new org.springframework.transaction.support.TransactionSynchronization(){@Override public void afterCompletion(int status){if(status!=STATUS_COMMITTED)try{files.delete(key);}catch(IOException ignored){}}});
        j.artifactKey=key;j.artifactHash=actual;j.artifactBytes=(long)data.length;j.status="NEEDS_REVIEW";
    }
    @Transactional(rollbackFor=Exception.class)
    public void expire()throws IOException{
        if(!enabled)return;
        // IDs only: preloading managed entities before waiting for upload's lock can retain a stale artifact key.
        for(String id:jobs.findExpiredIds(Instant.now(),org.springframework.data.domain.PageRequest.of(0,100))){
            var found=jobs.locked(id);if(found.isEmpty())continue;var j=found.get();if(!expired(j)||j.status.equals("EXPIRED"))continue;files.delete(j.artifactKey);j.artifactKey=null;j.payload=json(new Snapshot(1,j.testId,List.of()));j.status="EXPIRED";
        }
    }
}
