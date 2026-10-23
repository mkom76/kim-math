package com.example.entity;

import jakarta.persistence.*;
import lombok.*;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.jpa.domain.support.AuditingEntityListener;

import java.time.LocalDateTime;

/** A guardian-role lifetime, separate from the shared Account's login or student data. */
@Entity
@Table(name = "guardian_account_lifecycles", uniqueConstraints = @UniqueConstraint(
        name = "uk_guardian_lifecycle_account", columnNames = "account_id"))
@EntityListeners(AuditingEntityListener.class)
@Getter @Setter @NoArgsConstructor @AllArgsConstructor @Builder
public class GuardianAccountLifecycle {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "account_id", nullable = false)
    private Long accountId;

    // Unknown legacy use times stay NULL: never infer them from a different role's activity.
    @Column(name = "last_used_at")
    private LocalDateTime lastUsedAt;

    @Column(name = "last_unlinked_at")
    private LocalDateTime lastUnlinkedAt;

    @CreatedDate
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;
}
