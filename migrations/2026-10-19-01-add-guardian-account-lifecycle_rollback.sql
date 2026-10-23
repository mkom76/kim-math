-- Inspection only. Revert code first and preserve recorded guardian use/unlink times.
-- Never DROP lifetimes that would lose the only retention clock or reuse their generation IDs.
-- Never make academy_id NOT NULL while service-wide unlink jobs remain.
SELECT COUNT(*) AS guardian_lifecycle_count FROM guardian_account_lifecycles;
SELECT COUNT(*) AS service_operator_unlink_count FROM kakao_unlink_jobs WHERE academy_id IS NULL;
-- Removing this schema is a separate operator decision, only after both counts are zero
-- and signup/activity/erasure writes have been stopped. Erased data is not recoverable by DDL rollback.
