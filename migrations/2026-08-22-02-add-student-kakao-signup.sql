ALTER TABLE students
    ADD COLUMN account_id BIGINT NULL AFTER id,
    ADD CONSTRAINT uk_students_account UNIQUE (account_id),
    ADD CONSTRAINT fk_students_account FOREIGN KEY (account_id) REFERENCES accounts (id);

ALTER TABLE student_consents
    ADD COLUMN account_id BIGINT NULL AFTER student_id,
    ADD COLUMN consent_method VARCHAR(30) NULL AFTER signer_type,
    ADD COLUMN minimum_age_confirmed INT NULL AFTER consent_method,
    ADD CONSTRAINT fk_student_consents_account FOREIGN KEY (account_id) REFERENCES accounts (id),
    ADD INDEX idx_student_consents_account (account_id);
