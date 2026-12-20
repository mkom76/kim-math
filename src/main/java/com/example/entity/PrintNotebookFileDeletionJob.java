package com.example.entity;

import jakarta.persistence.*;
import java.time.LocalDateTime;

/** Durable file cleanup only: no student identity, snapshot or original filename. */
@Entity
@Table(name = "print_notebook_file_deletions",
        uniqueConstraints = @UniqueConstraint(name = "uk_print_file_deletion_key", columnNames = "artifact_key"),
        indexes = @Index(name = "idx_print_file_deletion_scope", columnList = "academy_id,batch_id"))
public class PrintNotebookFileDeletionJob {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    public Long id;
    @Column(name = "academy_id", nullable = false) public Long academyId;
    @Column(name = "batch_id", nullable = false, length = 36) public String batchId;
    @Column(name = "artifact_key", nullable = false, length = 80) public String artifactKey;
    @Column(name = "created_at", nullable = false) public LocalDateTime createdAt;
    @Column(nullable = false) public int attempts;
    @Column(name = "last_attempt_at") public LocalDateTime lastAttemptAt;
    @Column(name = "last_failure", length = 40) public String lastFailure;
}
