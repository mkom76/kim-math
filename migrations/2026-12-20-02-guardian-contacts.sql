-- Run once on MySQL 8 before deploying. The primary contact and all PIN fields stay intact.
ALTER TABLE students ADD COLUMN (
    secondary_parent_name VARCHAR(50) NULL,
    secondary_parent_phone VARCHAR(20) NULL,
    guardian_contact_version BIGINT NOT NULL DEFAULT 0
);

CREATE TABLE guardian_contact_changes (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    student_id BIGINT NOT NULL,
    teacher_id BIGINT NOT NULL,
    changed_fields VARCHAR(100) NOT NULL,
    changed_at DATETIME(6) NOT NULL,
    INDEX ix_guardian_contact_student (student_id, id),
    CONSTRAINT fk_guardian_contact_change_student FOREIGN KEY (student_id) REFERENCES students(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

SELECT COUNT(*) AS unexpected_rows FROM students
WHERE secondary_parent_name IS NOT NULL OR secondary_parent_phone IS NOT NULL OR guardian_contact_version <> 0;
