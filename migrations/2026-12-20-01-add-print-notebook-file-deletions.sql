-- Apply once BEFORE deploying the HWPX student-erasure integration (ddl-auto=validate).
-- New durable deletion queue only. No student rows, existing jobs or files are changed.
-- Never drop this table or the print-notebooks volume while cleanup remains pending.
CREATE TABLE print_notebook_file_deletions (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    academy_id BIGINT NOT NULL,
    batch_id VARCHAR(36) NOT NULL,
    artifact_key VARCHAR(80) NOT NULL,
    created_at DATETIME(6) NOT NULL,
    attempts INT NOT NULL DEFAULT 0,
    last_attempt_at DATETIME(6) NULL,
    last_failure VARCHAR(40) NULL,
    CONSTRAINT uk_print_file_deletion_key UNIQUE (artifact_key),
    INDEX idx_print_file_deletion_scope (academy_id, batch_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- Read-only verification after applying:
SHOW CREATE TABLE print_notebook_file_deletions;
