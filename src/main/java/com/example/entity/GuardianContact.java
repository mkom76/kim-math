package com.example.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import lombok.AccessLevel;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.util.UUID;

/** Owned by one student. Its stable ID identifies a spreadsheet row, never a Kakao account. */
@Embeddable
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@EqualsAndHashCode
public class GuardianContact {
    @Getter @Column(name = "contact_id", length = 36, nullable = false)
    private String id;

    @Getter @Column(name = "guardian_name", length = 50)
    private String name;

    @Getter @Column(length = 20)
    private String phone;

    // TRUE or NULL: multiple non-primary rows can share the student's unique key.
    @Column(name = "primary_guardian")
    private Boolean primaryGuardian;

    @Getter @Column(name = "sms_enabled", nullable = false)
    private boolean smsEnabled;

    public GuardianContact(String id, String name, String phone, boolean primary, boolean smsEnabled) {
        this.id = id == null ? UUID.randomUUID().toString() : id;
        this.name = name;
        this.phone = phone;
        this.primaryGuardian = primary ? Boolean.TRUE : null;
        this.smsEnabled = smsEnabled;
    }

    public boolean isPrimary() {
        return Boolean.TRUE.equals(primaryGuardian);
    }
}
