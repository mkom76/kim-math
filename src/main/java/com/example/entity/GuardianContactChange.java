package com.example.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/** Audit the editor and changed fields without retaining old contact information. */
@Entity
@Table(name = "guardian_contact_changes")
@Getter
@NoArgsConstructor
public class GuardianContactChange {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "student_id", nullable = false)
    private Long studentId;
    @Column(name = "teacher_id", nullable = false)
    private Long teacherId;
    @Column(name = "changed_fields", length = 100, nullable = false)
    private String changedFields;
    @Column(name = "changed_at", nullable = false)
    private LocalDateTime changedAt;

    public GuardianContactChange(Long studentId, Long teacherId, String changedFields, LocalDateTime changedAt) {
        this.studentId = studentId;
        this.teacherId = teacherId;
        this.changedFields = changedFields;
        this.changedAt = changedAt;
    }
}
