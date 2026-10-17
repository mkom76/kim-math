-- Run once, before deploying the student retention/purge implementation.
-- Never infer a final withdrawal date from class completion or last login.
ALTER TABLE students
    ADD COLUMN withdrawn_at DATETIME(6) NULL,
    ADD INDEX idx_students_academy_withdrawn (academy_id, withdrawn_at, id);

-- Existing students deliberately remain outside time-based purge selection.
SHOW COLUMNS FROM students LIKE 'withdrawn_at';
SHOW INDEX FROM students WHERE Key_name = 'idx_students_academy_withdrawn';
