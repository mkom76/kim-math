package com.example.entity;
import jakarta.persistence.*;
import java.time.Instant;
@Entity @Table(name="print_notebook_jobs", uniqueConstraints=@UniqueConstraint(name="uq_print_job_request",columnNames={"testId","requestKey"}), indexes=@Index(name="idx_print_queue",columnList="academyId,classId,status"))
public class PrintNotebookJob {
    @Id @Column(length=36) public String id;
    @Column(nullable=false) public Long academyId;
    @Column(nullable=false) public Long classId;
    @Column(nullable=false) public Long testId;
    public Long lessonId;
    @Column(nullable=false) public Long requestedBy;
    @Column(nullable=false,length=36) public String requestKey;
    @Column(nullable=false,length=24) public String status;
    @Lob @Column(nullable=false,columnDefinition="LONGTEXT") public String payload;
    @Column(nullable=false,length=64) public String payloadHash;
    @Column(length=36) public String workerId;
    @Column(length=36) public String leaseToken;
    public Instant leaseUntil;
    @Column(nullable=false) public int attempts;
    @Column(nullable=false) public Instant createdAt;
    @Column(nullable=false) public Instant expiresAt;
    @Column(length=80) public String artifactKey;
    @Column(length=64) public String artifactHash;
    public Long artifactBytes;
    @Column(length=100) public String errorCode;
}
