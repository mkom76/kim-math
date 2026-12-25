package com.example.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

@Entity
@Table(name = "sms_recipients")
@Getter
@Setter
public class SmsRecipient {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "batch_id", nullable = false)
    private SmsBatch batch;
    // Direct recipients outside the student roster have no student reference.
    private Long studentId;
    @Column(nullable = false) private String studentName;
    @Column(length = 20) private String phone;
    @Column(length = 2000) private String text;
    @Column(length = 36) private String contactId;
    @Column(length = 255) private String skipReason;
    @Column(length = 100) private String deliveryState;
}
