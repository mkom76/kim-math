package com.example.entity;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "teacher_sms_accounts")
@Getter
@Setter
@NoArgsConstructor
public class TeacherSmsAccount {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "teacher_id", nullable = false, unique = true)
    private Long teacherId;

    @Column(name = "user_id", length = 100, unique = true)
    private String userId;

    @JsonIgnore
    @Column(name = "encrypted_api_key", length = 1024)
    private String encryptedApiKey;

    @Column(length = 20)
    private String sender;

    @Column(nullable = false, length = 36)
    private String revision;

    @Column(nullable = false)
    private boolean connected;

    @Version
    private Long version;
}
