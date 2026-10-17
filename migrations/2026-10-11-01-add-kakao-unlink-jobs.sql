-- Run once before deploying the durable Kakao unlink queue.
-- Independent of Student/Account FKs: the job must survive local account erasure.
CREATE TABLE kakao_unlink_jobs (
    id BIGINT NOT NULL AUTO_INCREMENT,
    academy_id BIGINT NOT NULL,
    provider_subject VARCHAR(191) NOT NULL,
    created_at DATETIME(6) NOT NULL,
    attempts INT NOT NULL DEFAULT 0,
    last_failure VARCHAR(40) NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_kakao_unlink_subject UNIQUE (provider_subject),
    INDEX idx_kakao_unlink_academy_created (academy_id, created_at, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

SHOW CREATE TABLE kakao_unlink_jobs;
SHOW INDEX FROM kakao_unlink_jobs;
