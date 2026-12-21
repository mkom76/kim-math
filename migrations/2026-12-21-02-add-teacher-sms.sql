-- MySQL 8 · 보호자 연락처 이관이 끝난 DB에서 문자 기능 배포 전 한 번만 실행합니다.
-- 기존 학생, PIN, 연락처, 문자 수신 설정은 변경하지 않습니다.
-- DDL은 자동 커밋됩니다. 오류가 나면 중단하고 기존 테이블 생성 상태부터 확인하세요.
CREATE TABLE teacher_sms_accounts (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    teacher_id BIGINT NOT NULL,
    user_id VARCHAR(100) NULL,
    encrypted_api_key VARCHAR(1024) NULL,
    sender VARCHAR(20) NULL,
    revision VARCHAR(36) NOT NULL,
    connected BIT(1) NOT NULL,
    version BIGINT NULL,
    UNIQUE KEY uk_sms_account_teacher (teacher_id),
    UNIQUE KEY uk_sms_account_user (user_id),
    CONSTRAINT fk_sms_account_teacher FOREIGN KEY (teacher_id) REFERENCES teachers(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE sms_batches (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    teacher_id BIGINT NOT NULL,
    academy_id BIGINT NOT NULL,
    account_id BIGINT NOT NULL,
    account_revision VARCHAR(36) NOT NULL,
    request_id VARCHAR(36) NOT NULL,
    request_hash VARCHAR(64) NOT NULL,
    purpose VARCHAR(20) NOT NULL,
    status VARCHAR(20) NOT NULL,
    message_type VARCHAR(3) NOT NULL,
    sender VARCHAR(20) NOT NULL,
    test_mode BIT(1) NOT NULL,
    provider_message_id VARCHAR(40) NULL,
    note VARCHAR(255) NULL,
    created_at DATETIME(6) NOT NULL,
    sent_at DATETIME(6) NULL,
    UNIQUE KEY uk_sms_teacher_request (teacher_id, request_id),
    KEY idx_sms_teacher_academy (teacher_id, academy_id, id),
    CONSTRAINT fk_sms_batch_teacher FOREIGN KEY (teacher_id) REFERENCES teachers(id),
    CONSTRAINT fk_sms_batch_academy FOREIGN KEY (academy_id) REFERENCES academies(id),
    CONSTRAINT fk_sms_batch_account FOREIGN KEY (account_id) REFERENCES teacher_sms_accounts(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE sms_recipients (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    batch_id BIGINT NOT NULL,
    student_id BIGINT NOT NULL,
    student_name VARCHAR(255) NOT NULL,
    phone VARCHAR(20) NULL,
    text VARCHAR(2000) NULL,
    contact_id VARCHAR(36) NULL,
    skip_reason VARCHAR(255) NULL,
    delivery_state VARCHAR(100) NULL,
    KEY idx_sms_recipient_batch (batch_id),
    KEY idx_sms_recipient_student (student_id),
    CONSTRAINT fk_sms_recipient_student FOREIGN KEY (student_id) REFERENCES students(id),
    CONSTRAINT fk_sms_recipient_batch FOREIGN KEY (batch_id) REFERENCES sms_batches(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 새 테이블의 초기 건수는 모두 0입니다.
SELECT (SELECT COUNT(*) FROM teacher_sms_accounts) AS sms_accounts,
       (SELECT COUNT(*) FROM sms_batches) AS sms_batches,
       (SELECT COUNT(*) FROM sms_recipients) AS sms_recipients;
