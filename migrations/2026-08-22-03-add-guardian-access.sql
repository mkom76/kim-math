CREATE TABLE guardian_invitations (
    id BIGINT NOT NULL AUTO_INCREMENT,
    student_id BIGINT NOT NULL,
    token_hash VARCHAR(64) NOT NULL,
    expires_at DATETIME(6) NOT NULL,
    used_at DATETIME(6) NULL,
    revoked_at DATETIME(6) NULL,
    created_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_guardian_invitation_token UNIQUE (token_hash),
    CONSTRAINT fk_guardian_invitation_student FOREIGN KEY (student_id) REFERENCES students (id),
    INDEX idx_guardian_invitation_student (student_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE student_guardian_links (
    id BIGINT NOT NULL AUTO_INCREMENT,
    guardian_account_id BIGINT NOT NULL,
    student_id BIGINT NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE',
    verification_method VARCHAR(40) NOT NULL,
    verified_at DATETIME(6) NOT NULL,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_guardian_student UNIQUE (guardian_account_id, student_id),
    CONSTRAINT fk_guardian_link_account FOREIGN KEY (guardian_account_id) REFERENCES accounts (id),
    CONSTRAINT fk_guardian_link_student FOREIGN KEY (student_id) REFERENCES students (id),
    INDEX idx_guardian_link_student (student_id),
    INDEX idx_guardian_link_account_status (guardian_account_id, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE account_consents (
    id BIGINT NOT NULL AUTO_INCREMENT,
    account_id BIGINT NOT NULL,
    persona VARCHAR(20) NOT NULL,
    consent_version VARCHAR(30) NOT NULL,
    consented_at DATETIME(6) NOT NULL,
    consent_method VARCHAR(40) NOT NULL,
    signer_ip VARCHAR(45) NULL,
    signer_user_agent VARCHAR(255) NULL,
    created_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT fk_account_consent_account FOREIGN KEY (account_id) REFERENCES accounts (id),
    INDEX idx_account_consent_account (account_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
