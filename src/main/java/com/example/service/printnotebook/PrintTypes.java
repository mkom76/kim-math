package com.example.service.printnotebook;
import java.util.*;
import java.time.Instant;
public final class PrintTypes {
    private PrintTypes() {}
    public record Material(String id,String version,Long examId,String title,Set<Integer> questions) {}
    public record WorkerRegistration(String name) {}
    public record WorkerView(String id,String name,Instant lastSeen,boolean revoked) {}
    public record Registration(String id,String token) {}
    public record StudentChoice(Long studentId,String packageId,String version) {}
    public record CreateRequest(String requestKey,List<StudentChoice> students, PdfReview pdf) {
        public CreateRequest(String key, List<StudentChoice> students) { this(key, students, null); }
    }
    public record PdfReview(String revision, List<Reviewed> clips) {}
    public record Reviewed(String importId, Long questionId, NotebookPdf.Pair pair) {}
    public record PdfItem(Long questionId, String source, List<com.example.service.homeworkpdf.ExamPdfTypes.Region> regions) {}
    public record PdfForm(String id, String version, String title, int pages, int questionPages, List<PdfItem> items) {}
    public record AreaUpdate(String importId, String version, String revision, List<NotebookPdf.Pair> pairs, boolean multiRegion) {
        public AreaUpdate(String importId, String version, String revision, List<NotebookPdf.Pair> pairs) {
            this(importId,version,revision,pairs,false);
        }
    }
    public record AreaSheet(PdfForm form, String revision, NotebookLayout.Layout layout, NotebookLayout.Layout suggestions) {}
    public record PdfPreview(String revision, List<PdfForm> forms, Map<Long,List<Long>> errors, Map<String,NotebookLayout.Layout> layouts, Map<String,String> confirmed) {}
    public record Question(int number,String state,Double score,Double max_score, Long questionId) {
        public Question(int n,String state,Double score,Double max) { this(n,state,score,max,null); }
    }
    public record Student(String student_id,String name,String status,List<Question> questions,String package_id,String package_version) {}
    public record Snapshot(int schema_version,Long exam_id,List<Student> students, PdfReview pdf) {
        public Snapshot(int version, Long examId, List<Student> students) { this(version, examId, students, null); }
    }
    public record JobView(String id,String status,Instant createdAt,Instant expiresAt,int students,String errorCode,boolean downloadable) {}
    public record Claim(String id,String leaseToken,String payloadHash,Snapshot snapshot) {}
}
