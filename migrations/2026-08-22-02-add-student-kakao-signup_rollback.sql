ALTER TABLE student_consents DROP FOREIGN KEY fk_student_consents_account;
ALTER TABLE student_consents DROP INDEX idx_student_consents_account;
ALTER TABLE student_consents DROP COLUMN minimum_age_confirmed;
ALTER TABLE student_consents DROP COLUMN consent_method;
ALTER TABLE student_consents DROP COLUMN account_id;

ALTER TABLE students DROP FOREIGN KEY fk_students_account;
ALTER TABLE students DROP INDEX uk_students_account;
ALTER TABLE students DROP COLUMN account_id;
