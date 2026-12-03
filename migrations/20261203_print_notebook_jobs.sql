-- Developer-reviewed manual migration. Run BEFORE deploying entities with ddl-auto=validate.
-- New tables only. Do not run against production until explicitly approved.
CREATE TABLE print_notebook_workers (
 id VARCHAR(36) NOT NULL PRIMARY KEY,
 academy_id BIGINT NOT NULL, class_id BIGINT NOT NULL, owner_id BIGINT NOT NULL,
 name VARCHAR(80) NOT NULL, token_hash VARCHAR(64) NOT NULL, revoked BIT NOT NULL,
 created_at DATETIME(6) NOT NULL, last_seen DATETIME(6) NULL, catalog LONGTEXT NULL,
 INDEX idx_print_workers_scope (academy_id,class_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE print_notebook_jobs (
 id VARCHAR(36) NOT NULL PRIMARY KEY,
 academy_id BIGINT NOT NULL, class_id BIGINT NOT NULL, test_id BIGINT NOT NULL,
 lesson_id BIGINT NULL, requested_by BIGINT NOT NULL, request_key VARCHAR(36) NOT NULL,
 status VARCHAR(24) NOT NULL, payload LONGTEXT NOT NULL, payload_hash VARCHAR(64) NOT NULL,
 worker_id VARCHAR(36) NULL, lease_token VARCHAR(36) NULL, lease_until DATETIME(6) NULL,
 attempts INT NOT NULL, created_at DATETIME(6) NOT NULL, expires_at DATETIME(6) NOT NULL,
 artifact_key VARCHAR(80) NULL, artifact_hash VARCHAR(64) NULL, artifact_bytes BIGINT NULL,
 error_code VARCHAR(100) NULL,
 CONSTRAINT uq_print_job_request UNIQUE(test_id,request_key),
 INDEX idx_print_queue (academy_id,class_id,status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
-- Existing grades, submissions, and question IDs are never changed.
-- Code rollback does not remove these tables. Retain records/files for recovery.
