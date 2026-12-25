-- MySQL 8, once after 2026-12-20-02-guardian-contacts.sql, with application writes stopped.
CREATE TABLE student_guardian_contacts (
    student_id BIGINT NOT NULL,
    contact_id VARCHAR(36) NOT NULL,
    guardian_name VARCHAR(50) NULL,
    phone VARCHAR(20) NULL,
    primary_guardian BOOLEAN NULL,
    sms_enabled BOOLEAN NOT NULL DEFAULT FALSE,
    PRIMARY KEY (student_id, contact_id),
    CONSTRAINT uq_guardian_contact_phone UNIQUE (student_id, phone),
    CONSTRAINT uq_guardian_contact_primary UNIQUE (student_id, primary_guardian),
    CONSTRAINT chk_guardian_primary CHECK (primary_guardian IS NULL OR primary_guardian = TRUE),
    CONSTRAINT fk_guardian_contact_student FOREIGN KEY (student_id) REFERENCES students(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

START TRANSACTION;

-- Keep name-only legacy contacts as well. A real second phone takes precedence over a missing first one.
INSERT INTO student_guardian_contacts (student_id, contact_id, guardian_name, phone, primary_guardian)
SELECT id, CONCAT('legacy-', id, '-1'), parent_name, NULLIF(TRIM(parent_phone), ''),
       CASE WHEN NULLIF(TRIM(parent_phone), '') IS NULL AND NULLIF(TRIM(secondary_parent_phone), '') IS NOT NULL
            THEN NULL ELSE TRUE END
FROM students
WHERE NULLIF(TRIM(parent_name), '') IS NOT NULL OR NULLIF(TRIM(parent_phone), '') IS NOT NULL;

INSERT INTO student_guardian_contacts (student_id, contact_id, guardian_name, phone, primary_guardian)
SELECT id, CONCAT('legacy-', id, '-2'), secondary_parent_name, NULLIF(TRIM(secondary_parent_phone), ''),
       CASE WHEN NULLIF(TRIM(parent_phone), '') IS NULL
            AND (NULLIF(TRIM(secondary_parent_phone), '') IS NOT NULL OR NULLIF(TRIM(parent_name), '') IS NULL)
            THEN TRUE ELSE NULL END
FROM students
WHERE NULLIF(TRIM(secondary_parent_name), '') IS NOT NULL OR NULLIF(TRIM(secondary_parent_phone), '') IS NOT NULL;

-- Compare the exact copied values across different MySQL collations before clearing the old slots.
UPDATE students SET parent_name = NULL, parent_phone = NULL
WHERE id > 0 AND EXISTS (
    SELECT 1 FROM student_guardian_contacts c WHERE c.student_id = students.id
      AND CAST(c.contact_id AS BINARY(36)) = CAST(CONCAT('legacy-', students.id, '-1') AS BINARY(36))
      AND CAST(COALESCE(c.guardian_name, '') AS BINARY(200)) = CAST(COALESCE(students.parent_name, '') AS BINARY(200))
      AND CAST(COALESCE(c.phone, '') AS BINARY(80)) = CAST(COALESCE(TRIM(students.parent_phone), '') AS BINARY(80))
);
UPDATE students SET secondary_parent_name = NULL, secondary_parent_phone = NULL
WHERE id > 0 AND EXISTS (
    SELECT 1 FROM student_guardian_contacts c WHERE c.student_id = students.id
      AND CAST(c.contact_id AS BINARY(36)) = CAST(CONCAT('legacy-', students.id, '-2') AS BINARY(36))
      AND CAST(COALESCE(c.guardian_name, '') AS BINARY(200)) = CAST(COALESCE(students.secondary_parent_name, '') AS BINARY(200))
      AND CAST(COALESCE(c.phone, '') AS BINARY(80)) = CAST(COALESCE(TRIM(students.secondary_parent_phone), '') AS BINARY(80))
);

COMMIT;

-- Both checks should return zero before reopening the application.
SELECT COUNT(*) AS missing_primary FROM (
    SELECT student_id FROM student_guardian_contacts GROUP BY student_id HAVING COUNT(primary_guardian) <> 1
) invalid_students;
SELECT COUNT(*) AS unexpected_sms_enabled FROM student_guardian_contacts WHERE sms_enabled = TRUE;
