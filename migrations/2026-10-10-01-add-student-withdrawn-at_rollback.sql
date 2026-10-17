-- Apply only after rolling back application code and verifying that no recorded
-- withdrawal dates must be retained. This does NOT undo any executed purge.
ALTER TABLE students
    DROP INDEX idx_students_academy_withdrawn,
    DROP COLUMN withdrawn_at;
