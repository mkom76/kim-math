package com.example.entity;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Filter;
import org.hibernate.annotations.DynamicUpdate;
import org.hibernate.annotations.SqlFragmentAlias;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.LastModifiedDate;
import org.springframework.data.jpa.domain.support.AuditingEntityListener;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

@Entity
@DynamicUpdate
@Table(name = "students")
@EntityListeners(AuditingEntityListener.class)
@Filter(name = "academyFilter", condition = "academy_id = :academyId")
@Filter(name = "ownerFilter", deduceAliasInjectionPoints = false,
        aliases = @SqlFragmentAlias(alias = "student", table = "students"),
        condition = """
                (EXISTS (SELECT 1 FROM student_class_enrollments sce
                    JOIN academy_classes ac ON ac.id = sce.class_id
                    WHERE sce.student_id = {student}.id
                    AND ac.academy_id = {student}.academy_id
                    AND sce.status IN ('ACTIVE', 'COMPLETED')
                    AND (ac.owner_teacher_id = :teacherId OR ac.id IN
                        (SELECT ca.class_id FROM class_assistants ca WHERE ca.teacher_id = :teacherId)))
                OR (NOT EXISTS (SELECT 1 FROM student_class_enrollments sce WHERE sce.student_id = {student}.id)
                    AND {student}.class_id IN (SELECT ac.id FROM academy_classes ac
                        WHERE ac.academy_id = {student}.academy_id
                        AND (ac.owner_teacher_id = :teacherId OR ac.id IN
                            (SELECT ca.class_id FROM class_assistants ca WHERE ca.teacher_id = :teacherId)))))
                """)
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Student {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "account_id", unique = true)
    private Long accountId;

    @Column(nullable = false)
    private String name;

    @Column(nullable = false)
    private String grade;

    @Column(nullable = false)
    private String school;

    @Column(length = 4)
    private String pin;

    @Column(name = "pin_hash", length = 100)
    private String pinHash;

    @Column(name = "failed_login_count", nullable = false)
    @Builder.Default
    private Integer failedLoginCount = 0;

    @Column(name = "locked_until")
    private LocalDateTime lockedUntil;

    @Column(name = "last_login_at")
    private LocalDateTime lastLoginAt;

    @Column(name = "parent_name", length = 50)
    private String parentName;

    @Column(name = "parent_phone", length = 20)
    private String parentPhone;

    @Column(name = "secondary_parent_name", length = 50)
    private String secondaryParentName;

    @Column(name = "secondary_parent_phone", length = 20)
    private String secondaryParentPhone;

    // Only contact edits advance this version. Logins and grade changes do not.
    @Column(name = "guardian_contact_version", nullable = false)
    private long guardianContactVersion;

    @Column(name = "contact_phone", length = 20)
    private String contactPhone;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", length = 20, nullable = false)
    @Builder.Default
    private StudentStatus status = StudentStatus.ACTIVE;

    @Column(name = "hide_scores_from_student", nullable = false)
    @Builder.Default
    private Boolean hideScoresFromStudent = false;

    @Column(name = "withdrawn_at")
    private LocalDateTime withdrawnAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "academy_id", nullable = false)
    private Academy academy;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "class_id", nullable = false)
    private AcademyClass academyClass;

    @CreatedDate
    @Column(name = "created_at", updatable = false)
    private LocalDateTime createdAt;

    @LastModifiedDate
    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    @OneToMany(mappedBy = "student", cascade = CascadeType.ALL, orphanRemoval = true)
    @Builder.Default
    private List<StudentSubmission> submissions = new ArrayList<>();

    @OneToMany(mappedBy = "student", cascade = CascadeType.ALL, orphanRemoval = true)
    @Builder.Default
    private List<StudentHomework> studentHomeworks = new ArrayList<>();

    @OneToMany(mappedBy = "student", cascade = CascadeType.ALL, orphanRemoval = true)
    @Builder.Default
    private List<StudentLesson> studentLessons = new ArrayList<>();

    @OneToMany(mappedBy = "student", cascade = CascadeType.ALL, orphanRemoval = true)
    @Builder.Default
    private List<StudentVideoProgress> videoProgresses = new ArrayList<>();

    @OneToMany(mappedBy = "student", cascade = CascadeType.ALL, orphanRemoval = true)
    @Builder.Default
    private List<StudentClassEnrollment> classEnrollments = new ArrayList<>();
}
