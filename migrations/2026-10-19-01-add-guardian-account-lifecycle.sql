-- Run once, after the Account/guardian and Kakao unlink queue migrations, before deploying this code.
-- Do not infer guardian use from accounts.last_login_at: that login may belong to another role.
CREATE TABLE guardian_account_lifecycles (
    id BIGINT NOT NULL AUTO_INCREMENT,
    account_id BIGINT NOT NULL,
    last_used_at DATETIME(6) NULL,
    last_unlinked_at DATETIME(6) NULL,
    created_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_guardian_lifecycle_account UNIQUE (account_id),
    CONSTRAINT fk_guardian_lifecycle_account FOREIGN KEY (account_id) REFERENCES accounts (id),
    INDEX idx_guardian_lifecycle_last_used (last_used_at, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- NULL means a service-wide guardian job, not an academy-admin job.
-- Never guess an academy for guardians whose last student link has gone away.
ALTER TABLE kakao_unlink_jobs MODIFY COLUMN academy_id BIGINT NULL;

SHOW CREATE TABLE guardian_account_lifecycles;
SHOW COLUMNS FROM kakao_unlink_jobs LIKE 'academy_id';
-- Expected zero before opening guardian signup; unexpected legacy roles require investigation.
-- A real guardian signup/login creates the lifecycle. Unknown history is NOT eligible for expiry.
SELECT COUNT(*) AS guardian_roles_without_lifecycle
FROM account_personas p
LEFT JOIN guardian_account_lifecycles g ON g.account_id = p.account_id
WHERE p.persona = 'GUARDIAN' AND g.id IS NULL;
