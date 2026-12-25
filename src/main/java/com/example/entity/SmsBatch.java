package com.example.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

@Entity
@Table(name = "sms_batches", uniqueConstraints = @UniqueConstraint(
        name = "uk_sms_teacher_request", columnNames = {"teacher_id", "request_id"}))
@Getter
@Setter
public class SmsBatch {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(nullable = false) private Long teacherId;
    @Column(nullable = false) private Long academyId;
    // teacherId is the initiating staff member. accountId identifies the payer.
    @Column(name = "assistant_class_id") private Long assistantClassId;
    @Column(nullable = false) private Long accountId;
    @Column(nullable = false, length = 36) private String accountRevision;
    @Column(nullable = false, length = 36) private String requestId;
    @Column(nullable = false, length = 64) private String requestHash;
    @Column(nullable = false, length = 20) private String purpose;
    @Column(nullable = false, length = 20) private String status;
    @Column(nullable = false, length = 3) private String messageType;
    @Column(nullable = false, length = 20) private String sender;
    @Column(nullable = false) private boolean testMode;
    @Column(length = 40) private String providerMessageId;
    @Column(length = 255) private String note;
    @Column(nullable = false) private LocalDateTime createdAt;
    private LocalDateTime sentAt;

    @OneToMany(mappedBy = "batch", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("id ASC")
    private List<SmsRecipient> recipients = new ArrayList<>();
}
