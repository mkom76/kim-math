-- Only run after reverting the application AND verifying the queue is empty.
-- Never discard a pending unlink job: local Student/Account erasure is not reversible here.
-- This deliberately contains only the inspection query; DROP requires an operator's separate decision.
SELECT COUNT(*) AS pending_unlink_count FROM kakao_unlink_jobs;
