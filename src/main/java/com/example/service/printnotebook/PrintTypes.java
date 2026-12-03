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
    public record CreateRequest(String requestKey,List<StudentChoice> students) {}
    public record Question(int number,String state,Double score,Double max_score) {}
    public record Student(String student_id,String name,String status,List<Question> questions,String package_id,String package_version) {}
    public record Snapshot(int schema_version,Long exam_id,List<Student> students) {}
    public record JobView(String id,String status,Instant createdAt,Instant expiresAt,int students,String errorCode,boolean downloadable) {}
    public record Claim(String id,String leaseToken,String payloadHash,Snapshot snapshot) {}
}
